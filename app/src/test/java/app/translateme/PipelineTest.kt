package app.translateme

import app.translateme.engine.AsrEvent
import app.translateme.engine.Detection
import app.translateme.engine.Language
import app.translateme.engine.LanguageDetector
import app.translateme.engine.Pcm
import app.translateme.engine.RecognitionSession
import app.translateme.engine.SpeechRecognizer
import app.translateme.engine.SpeechSynthesizer
import app.translateme.engine.Translator
import app.translateme.engine.parseAsrEvents
import app.translateme.log.AppLog
import app.translateme.pipeline.ChainTest
import app.translateme.pipeline.EngineSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PipelineTest {
    @get:Rule val temp = TemporaryFolder()

    private var closed = false

    private fun recognizer(text: String) = object : SpeechRecognizer {
        override fun open(language: Language) = object : RecognitionSession {
            override fun push(pcm: FloatArray) = listOf(AsrEvent.Partial("noise"))
            override fun finish() = if (text.isEmpty()) emptyList() else listOf(AsrEvent.Commit(text))
            override fun close() { closed = true }
        }
        override fun close() = Unit
    }

    private fun chain(recognized: String) = ChainTest(
        object : EngineSet {
            override fun recognizer(language: Language) = recognizer(recognized)
            override fun translator(from: Language, to: Language) = object : Translator {
                override fun translate(text: String) = "$from-$to>$text"
                override fun close() = Unit
            }
            override fun voice(language: Language) = object : SpeechSynthesizer {
                override fun synthesize(text: String) = Pcm(FloatArray(22_050), 22_050)
                override fun close() = Unit
            }
        },
        object : LanguageDetector {
            override fun detect(pcm: FloatArray, candidates: List<Language>) = Detection(Language.RU, 0.9f)
            override fun close() = Unit
        },
    )

    @Test fun runsEveryStep() {
        val result = chain("привет").run("привет", Language.RU, Language.DE)
        assertEquals("привет", result.recognized)
        assertEquals("RU-DE>привет", result.translated)
        assertEquals(listOf("tts-in", "lid", "asr", "mt", "tts-out"), result.timings.map { it.first })
        assertTrue(closed)
    }

    @Test fun silenceIsNotTranslated() {
        val result = chain("").run("привет", Language.RU, Language.DE)
        assertEquals("", result.translated)
        assertEquals(0, result.speech.samples.size)
    }

    @Test fun resamplingKeepsDurationAndShape() {
        val out = Pcm(FloatArray(22_050) { it / 22_050f }, 22_050).resampled(16_000)
        assertEquals(16_000, out.samples.size)
        assertEquals(0.5f, out.samples[8_000], 0.001f)
    }

    @Test fun parsesTinyAsrEvents() {
        val json = """[{"type":"commit","words":[{"text":"Hello,","start":0.5,"end":0.9},{"text":"world.","start":1,"end":2}]},
            {"type":"partial","open":[{"text":"How"}],"tail":[]},{"type":"eou","at":3.1,"p":0.93},{"type":"new-kind"}]"""
        assertEquals(
            listOf(AsrEvent.Commit("Hello, world."), AsrEvent.Partial("How"), AsrEvent.EndOfUtterance(0.93f)),
            parseAsrEvents(json),
        )
    }

    @Test fun logRotatesAndKeepsTheNewestLines() {
        val log = AppLog(temp.root, maxBytes = 200, maxFiles = 3)
        repeat(50) { log.write("t", "line-$it") }
        assertTrue(temp.root.listFiles()!!.size <= 3)
        val text = log.readAll()
        assertTrue(text.trimEnd().endsWith("line-49"))
        assertFalse(text.contains("line-0\n"))
        assertTrue(text.indexOf("line-48") < text.indexOf("line-49"))
    }
}
