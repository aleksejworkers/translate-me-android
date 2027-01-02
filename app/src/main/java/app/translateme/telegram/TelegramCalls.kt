package app.translateme.telegram

import android.content.Context
import android.os.Build
import app.translateme.BuildConfig
import app.translateme.audio.Speaker
import app.translateme.audio.microphone
import app.translateme.engine.Language
import app.translateme.log.memoryUse
import app.translateme.pipeline.Conversation
import app.translateme.pipeline.EngineSet
import app.translateme.pipeline.greetingIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import kotlin.coroutines.CoroutineContext

/** [conversation] listens to the call when nobody else is talking. */
class ActiveCall(val call: TelegramCall, val conversation: Conversation)

/** Signing in, contacts and one call at a time. Created only when the user opens the screen. */
class TelegramCalls(
    private val context: Context,
    private val ui: CoroutineScope,
    private val engineContext: CoroutineContext,
    private val engines: EngineSet,
    private val speaker: Speaker,
    private val log: (String, Throwable?) -> Unit,
) {
    // The native libraries may block, so nothing here runs on the main thread.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val td = TdClient(TdLibrary, scope, Dispatchers.IO, log)
    private val mutable = MutableStateFlow<ActiveCall?>(null)
    val active: StateFlow<ActiveCall?> = mutable

    val account = TelegramAccount(
        scope, td, StoredKey(context), File(context.filesDir, "telegram").path, "${Build.MANUFACTURER} ${Build.MODEL}", BuildConfig.VERSION_NAME,
        builtIn = ApiKey(BuildConfig.TELEGRAM_API_ID, BuildConfig.TELEGRAM_API_HASH).takeIf { it.hash.isNotEmpty() },
        onCallUpdate = { mutable.value?.call?.onUpdate(it) }, log = log,
    )

    init {
        account.start()
    }

    val busy get() = mutable.value?.call?.state?.value?.phase.let { it != null && it != CallPhase.ENDED }

    /** The owner speaks [me], the other person speaks [peer]. */
    fun call(contact: Contact, me: Language, peer: Language) {
        scope.launch {
            if (busy) return@launch
            val media = NtgMedia(log)
            val call = TelegramCall(scope, td, contact.id, contact.name, NtgMedia.protocol(), media, NtgMedia::base64, NtgMedia::bytes, log)
            val conversation = Conversation(
                ui, engineContext, engines,
                microphone = { from -> if (from == peer) media.incoming else microphone() },
                play = { pcm, voice -> if (voice == peer) media.say(pcm) else media.aloud(pcm, speaker::play) },
                log,
                me,
                peer,
            )
            mutable.value = ActiveCall(call, conversation)
            ui.launch {
                val notices = combine(call.state, conversation.state) { state, talk -> noticeOf(state.phase, talk) }.distinctUntilChanged()
                val controls = CallControls(notices, { if (call.state.value.phase == CallPhase.TALKING) conversation.ownerButton() }, ::hangUp, log)
                try {
                    CallService.start(context, controls)
                    call.state.first { it.phase == CallPhase.ENDED }
                } finally {
                    CallService.stop(context, controls)
                }
            }
            // While the phone rings there is time to load the engines; doing it during the talk made the pauses long.
            val warmUp = ui.launch { conversation.warmUp() }
            ui.launch {
                val answered = call.state.first { it.phase == CallPhase.TALKING || it.phase == CallPhase.ENDED }
                if (answered.phase == CallPhase.ENDED) return@launch warmUp.cancel()
                conversation.listenWhenIdle = peer
                conversation.say(greetingIn(me), greetingIn(peer), me)
                call.state.first { it.phase == CallPhase.ENDED }
                conversation.listenWhenIdle = null
                warmUp.cancel()
                log(memoryUse(), null)
            }
        }
    }

    fun hangUp() {
        scope.launch { mutable.value?.call?.hangUp() }
    }

    /** Hides a finished call; its subtitles are gone after that. */
    fun dismiss() {
        mutable.value?.conversation?.cancel()
        mutable.value = null
    }

    fun close() {
        mutable.value?.call?.let { call -> scope.launch { call.hangUp() } }
        scope.launch {
            runCatching { td.request(td("close")) }
            scope.cancel()
        }
    }
}

private class StoredKey(context: Context) : KeyStore {
    private val store = context.getSharedPreferences("telegram", Context.MODE_PRIVATE)

    override var key: ApiKey?
        get() = store.getString("hash", null)?.let { ApiKey(store.getInt("id", 0), it) }
        set(value) = store.edit().run { if (value == null) clear() else putInt("id", value.id).putString("hash", value.hash) }.apply()
}
