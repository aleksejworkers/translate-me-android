package app.translateme.pipeline

import app.translateme.engine.Language
import app.translateme.engine.Pcm
import app.translateme.engine.SpeechRecognizer
import app.translateme.engine.SpeechSynthesizer
import app.translateme.engine.Translator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.math.log10
import kotlin.math.sqrt

enum class Phase { IDLE, LISTENING, TRANSLATING, SPEAKING }

enum class Problem { NO_SPEECH, MICROPHONE, ENGINE }

/** What the person should check before relying on a turn. */
enum class Doubt {
    /** The recognizer writes "a quarter to five" with digits and often picks a wrong hour. */
    SPOKEN_TIME,
    NUMBER,
}

/** [back] is the translation translated back: it shows what the other person will really understand. */
data class Turn(
    val id: Long,
    val from: Language,
    val to: Language,
    val original: String,
    val translated: String,
    val back: String? = null,
    val doubt: Doubt? = null,
)

data class ConversationState(
    /** The language of the owner of the phone. */
    val me: Language,
    /** The language of the other person. */
    val peer: Language,
    val phase: Phase = Phase.IDLE,
    val speaker: Language? = null,
    val draft: String = "",
    val turns: List<Turn> = emptyList(),
    val voice: Boolean = true,
    val problem: Problem? = null,
)

/** Engines are created on first use, so translating text does not load the recognizer. */
interface EngineSet {
    fun recognizer(language: Language): SpeechRecognizer
    fun translator(from: Language, to: Language): Translator
    fun voice(language: Language): SpeechSynthesizer

    /** Frees everything that a talk between [me] and [peer] does not need. */
    fun keepOnly(me: Language, peer: Language) = Unit
}

class MicrophoneException(message: String) : Exception(message)

/**
 * One phone for two people, or a call. Only one thing happens at a time: the microphone is off while the phone speaks, so the app
 * never translates its own voice. Turns live in memory only.
 */
class Conversation(
    private val scope: CoroutineScope,
    private val engineContext: CoroutineContext,
    private val engines: EngineSet,
    /** Where a language is heard: on a call the other person has their own source. */
    private val microphone: (Language) -> Flow<FloatArray>,
    /** The language is that of the voice. */
    private val play: suspend (Pcm, Language) -> Unit,
    private val log: (String, Throwable?) -> Unit,
    me: Language,
    peer: Language,
) {
    private val mutable = MutableStateFlow(ConversationState(me, peer))
    val state: StateFlow<ConversationState> = mutable

    private val loudnessNow = MutableStateFlow(0f)

    /** How loud the one being listened to is, 0 to 1, ten times a second. Lets people see that they are heard. */
    val loudness: StateFlow<Float> = loudnessNow

    private var job: Job? = null
    private var nextId = 0L
    @Volatile private var stopRequested = false

    /** On a call this side is listened to whenever nothing else is going on. */
    @Volatile var listenWhenIdle: Language? = null

    fun listen(from: Language) = start { if (!hearTurn(from)) mutable.update { it.copy(problem = Problem.NO_SPEECH) } }

    /** False if nothing was said. */
    private suspend fun hearTurn(from: Language): Boolean {
        mutable.update { it.copy(phase = Phase.LISTENING, speaker = from) }
        val text = hear(from)
        if (text.none(Char::isLetterOrDigit)) return false
        translateTurn(text, from, spoken = true)
        return true
    }

    /** A ready phrase in both languages. */
    fun say(original: String, translated: String, from: Language) = start {
        val turn = Turn(nextId++, from, otherThan(from), original, translated)
        mutable.update { it.copy(turns = it.turns + turn) }
        speak(turn)
    }

    /** One button on a call: the first press starts the owner's turn, the second one ends it. */
    fun ownerButton() = state.value.let { if (it.phase == Phase.LISTENING && it.speaker == it.me) stopListening() else listen(it.me) }

    /** Ends the turn now; what was said is still translated. */
    fun stopListening() {
        stopRequested = true
    }

    fun translate(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        start {
            val (me, peer) = state.value
            translateTurn(clean, languageOf(clean, me, peer, state.value.turns.lastOrNull()?.from?.takeIf { it == peer } ?: me), spoken = false)
        }
    }

    fun repeat(turn: Turn) = start { speak(turn) }

    fun checkBack(turn: Turn) = start {
        mutable.update { it.copy(phase = Phase.TRANSLATING) }
        val back = withContext(engineContext) { translated(turn.translated, turn.to, turn.from).second }
        mutable.update { s -> s.copy(turns = s.turns.map { if (it.id == turn.id) it.copy(back = back) else it }) }
    }

    /** Loads everything a talk needs. Engine by engine, so that a phrase in between does not wait for all of them. */
    suspend fun warmUp() {
        val (me, peer) = state.value
        val steps = listOf<() -> Unit>(
            { engines.voice(peer) },
            { engines.recognizer(peer) },
            { engines.recognizer(me) },
            // The first translation is slower than the next ones.
            { engines.translator(me, peer).translate("1") },
            { engines.translator(peer, me).translate("1") },
            { engines.voice(me) },
        )
        try {
            for (step in steps) withContext(engineContext) { step() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The same error is shown when the engine is really needed.
            log("warm-up failed", e)
        }
    }

    /** Engines are swapped only after the running turn has let go of them. */
    fun setLanguages(me: Language, peer: Language) = start {
        mutable.update { it.copy(me = me, peer = peer) }
        withContext(engineContext) { engines.keepOnly(me, peer) }
    }

    private fun otherThan(language: Language) = state.value.let { if (language == it.me) it.peer else it.me }

    fun setVoice(on: Boolean) {
        mutable.update { it.copy(voice = on) }
        if (!on && state.value.phase == Phase.SPEAKING) cancel()
    }

    /** Stops what is going on; on a call listening goes on. */
    fun cancelTurn() = start {}

    fun cancel() {
        job?.cancel()
    }

    fun clear() {
        cancel()
        mutable.update { it.copy(turns = emptyList(), problem = null) }
    }

    private fun start(block: suspend () -> Unit) {
        val previous = job
        job = scope.launch {
            // Two audio streams or two engine calls must never overlap.
            previous?.cancelAndJoin()
            stopRequested = false
            mutable.update { it.copy(problem = null) }
            attempt(block)
            while (true) {
                val from = listenWhenIdle ?: break
                stopRequested = false
                if (!attempt { hearTurn(from) }) delay(RETRY_MS)
            }
        }
    }

    /** False after an error, which is already shown and logged. */
    private suspend fun attempt(block: suspend () -> Unit): Boolean {
        try {
            block()
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: MicrophoneException) {
            log("microphone failed", e)
            mutable.update { it.copy(problem = Problem.MICROPHONE) }
        } catch (e: Exception) {
            log("failed", e)
            mutable.update { it.copy(problem = Problem.ENGINE) }
        } finally {
            mutable.update { it.copy(phase = Phase.IDLE, speaker = null, draft = "") }
        }
        return false
    }

    private suspend fun hear(from: Language): String = coroutineScope {
        // Recording starts before the engine is loaded, so the first words are not lost.
        val audio = microphone(from).onEach { loudnessNow.value = loudnessOf(it) }.produceIn(this)
        try {
            withContext(engineContext) {
                engines.recognizer(from).open(from).use { session ->
                    val listening = Listening(session)
                    for (pcm in audio) {
                        val over = listening.push(pcm)
                        mutable.update { it.copy(draft = listening.text) }
                        if (over || stopRequested) break
                    }
                    audio.cancel()
                    listening.finish()
                }
            }
        } finally {
            audio.cancel()
            loudnessNow.value = 0f
        }
    }

    /** The text that was really translated and its translation. */
    private fun translated(text: String, from: Language, to: Language): Pair<String, String> {
        val source = digitsFirst(clearQuestion(text, from), from)
        return source to engines.translator(from, to).translateLines(source)
    }

    private suspend fun translateTurn(text: String, from: Language, spoken: Boolean) {
        mutable.update { it.copy(phase = Phase.TRANSLATING, speaker = from, draft = text, problem = null) }
        val question = state.value.turns.lastOrNull { it.from != from }?.original
        val to = otherThan(from)
        val start = System.nanoTime()
        val (source, translated) = withContext(engineContext) { translated(clockAnswer(text, question), from, to) }
        // Sizes only: what people say must not get into the log.
        log("$from-$to ${text.length} chars translated in ${(System.nanoTime() - start) / 1_000_000}ms", null)
        val doubt = when {
            lostNumber(source, translated) -> Doubt.NUMBER
            spoken && hasClockTime(source) -> Doubt.SPOKEN_TIME
            else -> null
        }
        val turn = Turn(nextId++, from, to, text, if (to == Language.EN) amPm(translated) else translated, doubt = doubt)
        mutable.update { it.copy(turns = it.turns + turn, draft = "") }
        if (state.value.voice) speak(turn) { log("$from-$to voice ready ${(System.nanoTime() - start) / 1_000_000}ms after the phrase", null) }
    }

    private suspend fun speak(turn: Turn, onReady: () -> Unit = {}) {
        mutable.update { it.copy(phase = Phase.SPEAKING, speaker = turn.from) }
        sentences(moneyInWords(turn.translated, turn.to)).forEachIndexed { index, sentence ->
            val pcm = withContext(engineContext) { engines.voice(turn.to).synthesize(sentence) }
            if (index == 0) onReady()
            play(pcm, turn.to)
        }
    }

    private companion object {
        const val RETRY_MS = 1_000L
    }
}

/** Quiet rooms are about -55 dB, loud speech close to the phone about -15 dB. */
internal fun loudnessOf(pcm: FloatArray): Float {
    if (pcm.isEmpty()) return 0f
    val mean = sqrt(pcm.fold(0f) { sum, x -> sum + x * x } / pcm.size)
    return ((20 * log10(mean + 1e-6f) + 55) / 40).coerceIn(0f, 1f)
}
