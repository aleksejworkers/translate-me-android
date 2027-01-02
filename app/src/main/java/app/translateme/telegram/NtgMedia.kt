package app.translateme.telegram

import android.util.Base64
import app.translateme.engine.Pcm
import io.github.pytgcalls.ConnectionState
import io.github.pytgcalls.NTgCalls
import io.github.pytgcalls.VideoRotation
import io.github.pytgcalls.media.AudioDescription
import io.github.pytgcalls.media.Format
import io.github.pytgcalls.media.MediaDescription
import io.github.pytgcalls.media.MediaSource
import io.github.pytgcalls.media.StreamDevice
import io.github.pytgcalls.media.StreamMode
import io.github.pytgcalls.models.Codec
import io.github.pytgcalls.models.FrameData
import io.github.pytgcalls.p2p.RTCServer
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlin.math.abs

/** The sound of a Telegram call through NTgCalls: raw frames of 10 ms both ways. */
class NtgMedia(private val log: (String, Throwable?) -> Unit) : CallMedia {
    private val calls = NTgCalls()
    private val ownVoice = OwnVoice()
    // What is said while the phone speaks waits here. Half a minute is more than any single translation takes.
    private val heard = Channel<Pair<Int, FloatArray>>(300, BufferOverflow.DROP_OLDEST)
    // Not receiveAsFlow(): cancelling one turn would close the channel. No extra buffer: it would be lost with the turn.
    override val incoming: Flow<FloatArray> = flow { for ((number, chunk) in heard) if (!ownVoice.isEcho(number)) emit(chunk) }.buffer(Channel.RENDEZVOUS)

    private val outgoing = OutgoingSound(SEND_RATE / 100)
    private val chunks = Chunks(OwnVoice.CHUNK) { chunk ->
        heardChunks++
        peak = maxOf(peak, chunk.maxOf { abs(it) })
        heard.trySend(ownVoice.heard(chunk) to chunk)
    }
    @Volatile private var heardChunks = 0
    @Volatile private var peak = 0f
    @Volatile private var open = false

    override fun connect(ready: JSONObject, onSignal: (ByteArray) -> Unit, onConnected: (Boolean) -> Unit) {
        calls.onSignalingData { _, data -> onSignal(data) }
        calls.onConnectionChange { _, info ->
            when (info.state) {
                ConnectionState.CONNECTED -> onConnected(true)
                ConnectionState.FAILED, ConnectionState.TIMEOUT -> onConnected(false)
                else -> Unit
            }
        }
        calls.onFrames { _, mode, _, frames -> if (mode == StreamMode.PLAYBACK) frames.firstOrNull()?.let { chunks.add(it.data) } }
        calls.createP2pCall(CALL)
        open = true
        calls.setStreamSources(CALL, StreamMode.CAPTURE, MediaDescription(raw(SEND_RATE), null, null, null))
        calls.setStreamSources(CALL, StreamMode.PLAYBACK, MediaDescription(raw(HEAR_RATE), null, null, null))
        calls.skipExchange(CALL, bytes(ready.getString("encryption_key")), true)
        calls.connectP2p(
            CALL, servers(ready.getJSONArray("servers")), ready.getJSONObject("protocol").getJSONArray("library_versions").strings(),
            ready.getBoolean("allow_p2p"), ready.optString("custom_parameters"),
        )
        thread(name = "call-sound", isDaemon = true, block = ::send)
    }

    override fun signal(data: ByteArray) {
        if (open) runCatching { calls.sendSignalingData(CALL, data) }.onFailure { log("signal rejected", it) }
    }

    override suspend fun say(pcm: Pcm) = ownVoice.playing(OwnVoice.Kind.INTO_CALL, pcm) { outgoing.say(pcm.resampled(SEND_RATE)) }

    override suspend fun aloud(pcm: Pcm, play: suspend (Pcm) -> Unit) = ownVoice.playing(OwnVoice.Kind.ALOUD, pcm) { play(pcm) }

    override fun close() {
        heard.close()
        outgoing.close()
        if (!open) return
        open = false
        log("heard %.1fs, peak %.2f, own voice left out %.1fs".format(heardChunks / 10f, peak, ownVoice.droppedChunks / 10f), null)
        runCatching { calls.stop(CALL) }.onFailure { log("stop failed", it) }
    }

    /** Silence is sent as well: a call without packets looks broken to the other side. */
    private fun send() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
        val info = FrameData(0, VideoRotation.VIDEO_ROTATION_0, 0, 0, Codec.PCM, false)
        var next = System.nanoTime()
        try {
            while (open) {
                calls.sendExternalFrame(CALL, StreamDevice.MICROPHONE, outgoing.frame(), info)
                next += FRAME_NS
                val wait = next - System.nanoTime()
                if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt()) else if (wait < -MAX_LAG_NS) next = System.nanoTime()
            }
        } catch (e: Exception) {
            // Ending a call and sending a frame may race.
            if (open) log("sending sound failed", e)
        }
    }

    companion object {
        private const val CALL = 1L
        private const val SEND_RATE = 48_000
        private const val HEAR_RATE = 16_000
        private const val FRAME_NS = 10_000_000L
        private const val MAX_LAG_NS = 200_000_000L

        // Without the explicit PCM format NTgCalls exchanges compressed Opus packets.
        private fun raw(rate: Int) = AudioDescription(MediaSource.EXTERNAL, rate, 1, "", true, null, Format.PCM, null)

        fun bytes(base64: String): ByteArray = Base64.decode(base64, Base64.DEFAULT)
        fun base64(data: ByteArray): String = Base64.encodeToString(data, Base64.NO_WRAP)

        fun protocol(): JSONObject = NTgCalls.getProtocol().let {
            td(
                "callProtocol", "udp_p2p" to it.udp_p2p, "udp_reflector" to it.udp_reflector, "min_layer" to it.min_layer,
                "max_layer" to it.max_layer, "library_versions" to JSONArray(it.library_versions),
            )
        }

        private fun JSONArray.strings() = (0 until length()).map(::getString)

        internal fun servers(array: JSONArray, decode: (String) -> ByteArray = ::bytes): List<RTCServer> = (0 until array.length()).map { i ->
            val server = array.getJSONObject(i)
            val type = server.getJSONObject("type")
            val (id, port) = server.getString("id").toLong() to server.getInt("port")
            val (v4, v6) = server.optString("ip_address") to server.optString("ipv6_address")
            if (type.type == "callServerTypeTelegramReflector") {
                RTCServer(id, v4, v6, port, null, null, true, false, type.getBoolean("is_tcp"), decode(type.getString("peer_tag")))
            } else {
                RTCServer(id, v4, v6, port, type.getString("username"), type.getString("password"), type.getBoolean("supports_turn"), type.getBoolean("supports_stun"), false)
            }
        }
    }
}
