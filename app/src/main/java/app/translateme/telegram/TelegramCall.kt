package app.translateme.telegram

import app.translateme.engine.Pcm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class CallPhase { DIALING, RINGING, CONNECTING, TALKING, ENDED }

enum class CallEnd { FINISHED, DECLINED, MISSED, LOST, FAILED }

/** [emojis] are the same on both phones unless somebody listens in. [reason] is technical text. */
data class CallState(
    val name: String,
    val phase: CallPhase = CallPhase.DIALING,
    val emojis: String = "",
    val end: CallEnd? = null,
    val reason: String = "",
)

/** The sound of a call. [connect] gets TDLib's callStateReady. */
interface CallMedia {
    /** What the other person says: 16 kHz mono. */
    val incoming: Flow<FloatArray>

    fun connect(ready: JSONObject, onSignal: (ByteArray) -> Unit, onConnected: (Boolean) -> Unit)
    fun signal(data: ByteArray)

    /** Speaks into the call and returns when everything has been sent. */
    suspend fun say(pcm: Pcm)

    /** Plays on this phone; the other one may hear it and send it back. */
    suspend fun aloud(pcm: Pcm, play: suspend (Pcm) -> Unit) = play(pcm)
    fun close()
}

/** One outgoing call. Everything runs in [scope], which must be single-threaded. */
class TelegramCall(
    private val scope: CoroutineScope,
    private val td: TdClient,
    private val userId: Long,
    name: String,
    protocol: JSONObject,
    val media: CallMedia,
    private val encode: (ByteArray) -> String,
    private val decode: (String) -> ByteArray,
    private val log: (String, Throwable?) -> Unit,
) {
    private val mutable = MutableStateFlow(CallState(name))
    val state: StateFlow<CallState> = mutable

    private var id = 0
    private var hangUpRequested = false
    private var connected = false
    private var talkingSince = 0L
    private val early = mutableListOf<ByteArray>()
    private val outbox = Channel<ByteArray>(Channel.UNLIMITED)

    init {
        scope.launch {
            try {
                val answer = td.request(td("createCall", "user_id" to userId, "protocol" to protocol, "is_video" to false))
                id = answer.getInt("id")
                if (hangUpRequested) discard()
            } catch (e: TdException) {
                log("call refused", e)
                finish(CallEnd.FAILED, e.message.orEmpty())
            }
        }
        // One sender keeps the order of the packets.
        scope.launch {
            for (data in outbox) runCatching { td.request(td("sendCallSignalingData", "call_id" to id, "data" to encode(data))) }
        }
    }

    fun onUpdate(update: JSONObject) {
        if (state.value.phase == CallPhase.ENDED) return
        when (update.type) {
            "updateCall" -> {
                val call = update.getJSONObject("call")
                // The first update may overtake the answer to createCall.
                if (id == 0 && call.getBoolean("is_outgoing") && call.getLong("user_id") == userId) id = call.getInt("id")
                if (call.getInt("id") == id) onState(call.getJSONObject("state"))
            }
            "updateNewCallSignalingData" -> if (update.getInt("call_id") == id) {
                val data = decode(update.getString("data"))
                if (connected) media.signal(data) else early += data
            }
        }
    }

    fun hangUp() {
        if (state.value.phase == CallPhase.ENDED) return
        hangUpRequested = true
        if (id != 0) discard()
        finish(CallEnd.FINISHED)
    }

    private fun onState(call: JSONObject) {
        log("call ${call.type}", null)
        when (call.type) {
            "callStatePending" -> if (call.getBoolean("is_received")) phase(CallPhase.RINGING)
            "callStateExchangingKeys" -> phase(CallPhase.CONNECTING)
            "callStateReady" -> connect(call)
            "callStateDiscarded" -> finish(
                when (call.getJSONObject("reason").type) {
                    "callDiscardReasonDeclined" -> CallEnd.DECLINED
                    "callDiscardReasonMissed" -> CallEnd.MISSED
                    "callDiscardReasonDisconnected" -> CallEnd.LOST
                    else -> CallEnd.FINISHED
                },
            )
            "callStateError" -> finish(CallEnd.FAILED, call.getJSONObject("error").getString("message"))
        }
    }

    private fun connect(ready: JSONObject) {
        if (connected) return
        phase(CallPhase.CONNECTING)
        val emojis = ready.getJSONArray("emojis")
        mutable.value = state.value.copy(emojis = (0 until emojis.length()).joinToString(" ") { emojis.getString(it) })
        try {
            media.connect(ready, { outbox.trySend(it) }) { good -> scope.launch { onConnection(good) } }
            connected = true
            early.forEach(media::signal)
            early.clear()
        } catch (e: Exception) {
            log("sound failed", e)
            discard(lost = true)
            finish(CallEnd.FAILED, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun onConnection(good: Boolean) {
        if (state.value.phase == CallPhase.ENDED) return
        log("sound ${if (good) "connected" else "lost"}", null)
        if (good) {
            if (talkingSince == 0L) talkingSince = System.nanoTime()
            phase(CallPhase.TALKING)
        } else {
            discard(lost = true)
            finish(CallEnd.LOST)
        }
    }

    private fun discard(lost: Boolean = false) {
        val seconds = if (talkingSince == 0L) 0 else ((System.nanoTime() - talkingSince) / 1_000_000_000).toInt()
        val request = td("discardCall", "call_id" to id, "is_disconnected" to lost, "duration" to seconds, "is_video" to false, "connection_id" to "0")
        scope.launch { runCatching { td.request(request) } }
    }

    private fun phase(phase: CallPhase) {
        mutable.value = state.value.copy(phase = phase)
    }

    private fun finish(end: CallEnd, reason: String = "") {
        if (state.value.phase == CallPhase.ENDED) return
        log("call ended: $end", null)
        mutable.value = state.value.copy(phase = CallPhase.ENDED, end = end, reason = reason)
        outbox.close()
        media.close()
    }
}
