package app.translateme.engine

/** [code] is ISO 639-1; [label] is what people see: "UK" would look like the United Kingdom. */
enum class Language(val code: String, val label: String = code.uppercase()) {
    RU("ru"),
    EN("en"),
    DE("de"),
    PL("pl"),
    UK("uk", "UA"),
    ;

    companion object {
        /** The owner always speaks Russian; these are for the other person. */
        val peers = entries - RU
    }
}

/** Mono audio, samples in [-1, 1]. */
class Pcm(val samples: FloatArray, val sampleRate: Int) {
    val seconds: Float get() = samples.size.toFloat() / sampleRate

    /** Linear interpolation: good enough for speech that the recognizer reads at 16 kHz. */
    fun resampled(rate: Int): Pcm {
        if (rate == sampleRate || samples.isEmpty()) return this
        val out = FloatArray((samples.size.toLong() * rate / sampleRate).toInt())
        for (i in out.indices) {
            val pos = i.toDouble() * sampleRate / rate
            val left = pos.toInt()
            val right = minOf(left + 1, samples.lastIndex)
            val t = (pos - left).toFloat()
            out[i] = samples[left] * (1 - t) + samples[right] * t
        }
        return Pcm(out, rate)
    }
}

sealed interface AsrEvent {
    /** Final words, to be appended. */
    data class Commit(val text: String) : AsrEvent

    /** Words that may still change; replaces the previous partial. */
    data class Partial(val text: String) : AsrEvent

    data class EndOfUtterance(val probability: Float) : AsrEvent
}

data class Detection(val language: Language, val probability: Float)

/** Engines are not thread-safe: one caller at a time. */
interface SpeechRecognizer : AutoCloseable {
    /** Exactly one language per session. */
    fun open(language: Language): RecognitionSession
}

interface RecognitionSession : AutoCloseable {
    /** [pcm] is 16 kHz mono. */
    fun push(pcm: FloatArray): List<AsrEvent>

    fun finish(): List<AsrEvent>
}

interface LanguageDetector : AutoCloseable {
    /** Null when there is no speech. */
    fun detect(pcm: FloatArray, candidates: List<Language>): Detection?
}

interface Translator : AutoCloseable {
    fun translate(text: String): String
}

interface SpeechSynthesizer : AutoCloseable {
    fun synthesize(text: String): Pcm
}
