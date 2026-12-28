package app.translateme.pipeline

import app.translateme.engine.AsrEvent
import app.translateme.engine.Detection
import app.translateme.engine.Language
import app.translateme.engine.LanguageDetector
import app.translateme.engine.Pcm
import app.translateme.engine.SpeechRecognizer
import app.translateme.engine.SpeechSynthesizer
import app.translateme.engine.Translator

data class ChainResult(
    val recognized: String,
    val detection: Detection?,
    val translated: String,
    val speech: Pcm,
    val inputSeconds: Float,
    val timings: List<Pair<String, Long>>,
)

/** Stage 1 check: speaks a phrase to itself and runs it through the whole chain, timing every step. */
class ChainTest(
    private val recognizer: SpeechRecognizer,
    private val detector: LanguageDetector,
    private val translators: Map<Language, Translator>,
    private val voices: Map<Language, SpeechSynthesizer>,
    private val clock: () -> Long = System::nanoTime,
) {
    fun run(phrase: String, from: Language): ChainResult {
        val timings = mutableListOf<Pair<String, Long>>()
        fun <T> timed(name: String, block: () -> T): T {
            val start = clock()
            return block().also { timings += name to (clock() - start) / 1_000_000 }
        }

        val spoken = timed("tts-in") { voices.getValue(from).synthesize(phrase) }
        val input = padded(spoken.resampled(SAMPLE_RATE).samples)
        val detection = timed("lid") { detector.detect(input, Language.entries) }
        val recognized = timed("asr") { recognize(input, from) }
        val translated = timed("mt") { if (recognized.isEmpty()) "" else translators.getValue(from).translate(recognized) }
        val speech = timed("tts-out") {
            if (translated.isEmpty()) Pcm(FloatArray(0), SAMPLE_RATE) else voices.getValue(from.other).synthesize(translated)
        }
        return ChainResult(recognized, detection, translated, speech, input.size.toFloat() / SAMPLE_RATE, timings)
    }

    private fun recognize(pcm: FloatArray, language: Language): String {
        val text = mutableListOf<String>()
        fun collect(events: List<AsrEvent>) = events.forEach { if (it is AsrEvent.Commit) text += it.text }
        recognizer.open(language).use { session ->
            // The same 100 ms portions the microphone will deliver.
            for (start in pcm.indices step CHUNK) collect(session.push(pcm.copyOfRange(start, minOf(start + CHUNK, pcm.size))))
            collect(session.finish())
        }
        return text.joinToString(" ").trim()
    }

    private fun padded(pcm: FloatArray) = FloatArray(LEAD) + pcm + FloatArray(TAIL)

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK = 1_600
        const val LEAD = 4_800
        const val TAIL = 8_000
    }
}
