package app.translateme

import app.translateme.engine.AsrEvent
import app.translateme.engine.Language
import app.translateme.engine.Pcm
import app.translateme.engine.RecognitionSession
import app.translateme.engine.SpeechRecognizer
import app.translateme.engine.SpeechSynthesizer
import app.translateme.engine.Translator
import app.translateme.log.memoryUse
import app.translateme.pipeline.Conversation
import app.translateme.pipeline.Doubt
import app.translateme.pipeline.EngineSet
import app.translateme.pipeline.Listening
import app.translateme.pipeline.MicrophoneException
import app.translateme.pipeline.Phase
import app.translateme.pipeline.Problem
import app.translateme.pipeline.clearQuestion
import app.translateme.pipeline.clockAnswer
import app.translateme.pipeline.languageOf
import app.translateme.pipeline.loudnessOf
import app.translateme.pipeline.sentences
import app.translateme.pipeline.translateLines
import app.translateme.telegram.CallNotice
import app.translateme.telegram.CallPhase
import app.translateme.telegram.noticeOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationTest {
    private val chunk = FloatArray(1_600)
    private var recording = false
    private var overlapped = false
    private val spoken = mutableListOf<String>()
    private val logged = StringBuilder()
    private var script: Map<Int, List<AsrEvent>> = emptyMap()
    private var brokenTranslator = false
    private val used = mutableListOf<String>()

    /** Replays events by chunk number, 100 ms each. */
    private inner class Session : RecognitionSession {
        private var n = 0
        override fun push(pcm: FloatArray) = script[++n].orEmpty()
        override fun finish() = script[-1].orEmpty()
        override fun close() = Unit
    }

    private val engines = object : EngineSet {
        override fun recognizer(language: Language) = object : SpeechRecognizer {
            init { used += "asr $language" }
            override fun open(language: Language) = Session()
            override fun close() = Unit
        }
        override fun translator(from: Language, to: Language) = object : Translator {
            init { used += "mt $from-$to" }
            override fun translate(text: String): String = if (brokenTranslator) error("broken") else (if (to == Language.EN || from == Language.EN) "$from[$text]" else "$from-$to[$text]")
            override fun close() = Unit
        }
        override fun voice(language: Language) = object : SpeechSynthesizer {
            init { used += "tts $language" }
            override fun synthesize(text: String): Pcm { spoken += "$language:$text"; return Pcm(FloatArray(10), 10) }
            override fun close() = Unit
        }
    }

    private val endlessMicrophone: () -> Flow<FloatArray> = {
        flow {
            recording = true
            try {
                while (true) { delay(100); emit(chunk) }
            } finally {
                recording = false
            }
        }
    }

    private fun TestScope.conversation(microphone: () -> Flow<FloatArray> = endlessMicrophone, play: suspend (Pcm) -> Unit = { delay(1_000) }) =
        Conversation(this, StandardTestDispatcher(testScheduler), engines, { microphone() }, { pcm, _ -> overlapped = overlapped || recording; play(pcm) }, { m, e -> logged.append(m).append(e) }, Language.RU, Language.EN)

    @Test fun `speech is translated and spoken with the microphone off`() = runTest {
        script = mapOf(5 to listOf(AsrEvent.Partial("Добрый")), 9 to listOf(AsrEvent.Commit("Добрый день."), AsrEvent.EndOfUtterance(0.9f)))
        val talk = conversation()
        talk.listen(Language.RU)
        advanceTimeBy(700)
        assertEquals(Phase.LISTENING, talk.state.value.phase)
        assertEquals("Добрый", talk.state.value.draft)
        advanceUntilIdle()
        val turn = talk.state.value.turns.single()
        assertEquals("Добрый день." to "RU[Добрый день.]", turn.original to turn.translated)
        assertEquals(listOf("EN:RU[Добрый день.]"), spoken)
        assertFalse(recording || overlapped)
        assertEquals(Phase.IDLE, talk.state.value.phase)
        assertFalse("speech leaked into the log", logged.contains("обрый"))
    }

    @Test fun `loudness follows the voice and falls to zero afterwards`() = runTest {
        script = mapOf(5 to listOf(AsrEvent.Commit("Добрый день."), AsrEvent.EndOfUtterance(0.9f)))
        val talk = conversation({ flow { while (true) { delay(100); emit(FloatArray(1_600) { 0.1f }) } } })
        talk.listen(Language.RU)
        advanceTimeBy(250)
        assertEquals(0.875f, talk.loudness.value, 0.01f)
        advanceUntilIdle()
        assertEquals(0f, talk.loudness.value)
        assertEquals(0f, loudnessOf(FloatArray(10)))
    }

    @Test fun `people ask for the time in two ways`() {
        assertEquals("Котра година?", clearQuestion("Яка година?", Language.UK))
        assertEquals("Скажіть, котра зараз година?", clearQuestion("Скажіть, яка зараз година?", Language.UK))
        assertEquals("Который час?", clearQuestion("Какой час?", Language.RU))
        assertEquals("Какой часовой пояс?", clearQuestion("Какой часовой пояс?", Language.RU))
    }

    @Test fun `four digits are a time only after a question about it`() {
        assertEquals("0:20.", clockAnswer("0020.", "Яка година?"))
        assertEquals("14:30", clockAnswer("14 30", "What time is it?"))
        assertEquals("0020.", clockAnswer("0020.", "Який код?"))
        assertEquals("0020.", clockAnswer("0020.", null))
        assertEquals("2500 гривень", clockAnswer("2500 гривень", "О котрій годині?"))
        assertEquals("Это 7799.", clockAnswer("Это 7799.", "Который час?"))
    }

    @Test fun `done button ends the turn and keeps the words`() = runTest {
        script = mapOf(2 to listOf(AsrEvent.Partial("Hello")), -1 to listOf(AsrEvent.Commit("Hello there.")))
        val talk = conversation()
        talk.listen(Language.EN)
        advanceTimeBy(350)
        talk.stopListening()
        advanceUntilIdle()
        assertEquals("Hello there.", talk.state.value.turns.single().original)
    }

    @Test fun `another language changes the translation, the voice and typed text`() = runTest {
        val talk = conversation()
        talk.setLanguages(Language.RU, Language.PL)
        advanceUntilIdle()
        talk.translate("Добрый день")
        advanceUntilIdle()
        talk.translate("Źdźbło")
        advanceUntilIdle()
        talk.checkBack(talk.state.value.turns.first())
        advanceUntilIdle()
        assertEquals(listOf("RU-PL[Добрый день]", "PL-RU[Źdźbło]"), talk.state.value.turns.map { it.translated })
        assertEquals("PL-RU[RU-PL[Добрый день]]", talk.state.value.turns.first().back)
        assertEquals(listOf("PL:RU-PL[Добрый день]", "RU:PL-RU[Źdźbło]"), spoken)
    }

    @Test fun `silence is reported and not translated`() = runTest {
        val talk = conversation()
        talk.listen(Language.RU)
        advanceUntilIdle()
        assertEquals(Problem.NO_SPEECH, talk.state.value.problem)
        assertTrue(talk.state.value.turns.isEmpty())
        assertFalse(recording)
    }

    @Test fun `failures are shown and do not block the next try`() = runTest {
        val talk = conversation(microphone = { flow { throw MicrophoneException("busy") } })
        talk.listen(Language.RU)
        advanceUntilIdle()
        assertEquals(Problem.MICROPHONE, talk.state.value.problem)
        brokenTranslator = true
        talk.translate("привет")
        advanceUntilIdle()
        assertEquals(Problem.ENGINE, talk.state.value.problem)
        brokenTranslator = false
        talk.translate("привет")
        advanceUntilIdle()
        assertEquals(null, talk.state.value.problem)
        assertEquals("RU[привет]", talk.state.value.turns.single().translated)
    }

    @Test fun `pressing a talk button interrupts the voice`() = runTest {
        val talk = conversation(play = { awaitCancellation() })
        talk.translate("Hello")
        advanceTimeBy(100)
        assertEquals(Phase.SPEAKING, talk.state.value.phase)
        talk.listen(Language.RU)
        advanceTimeBy(100)
        assertEquals(Phase.LISTENING, talk.state.value.phase)
        talk.cancel()
        advanceUntilIdle()
        assertEquals(Phase.IDLE, talk.state.value.phase)
        assertFalse(recording || overlapped)
    }

    @Test fun `voice can be off and the meaning checked back`() = runTest {
        val talk = conversation()
        talk.setVoice(false)
        talk.translate("Привет")
        advanceUntilIdle()
        assertTrue(spoken.isEmpty())
        talk.checkBack(talk.state.value.turns.single())
        advanceUntilIdle()
        assertEquals("EN[RU[Привет]]", talk.state.value.turns.single().back)
    }

    /** Number of 100 ms chunks until the turn ends. */
    private fun turnLength(events: Map<Int, List<AsrEvent>>): Int {
        script = events
        val listening = Listening(Session())
        return generateSequence(1) { it + 1 }.first { listening.push(chunk) }
    }

    @Test fun `pauses end the turn even without a sure end of sentence`() {
        assertEquals(10 + 12, turnLength(mapOf(10 to listOf(AsrEvent.Partial("да"), AsrEvent.EndOfUtterance(0.8f)))))
        assertEquals(10 + 25, turnLength(mapOf(10 to listOf(AsrEvent.Partial("да"), AsrEvent.EndOfUtterance(0.3f)))))
        // Only punctuation changes: still a pause.
        assertEquals(10 + 25, turnLength(mapOf(10 to listOf(AsrEvent.Partial("Да")), 20 to listOf(AsrEvent.Partial("Да...")))))
        // The person goes on after a finished sentence.
        assertEquals(20 + 25, turnLength(mapOf(10 to listOf(AsrEvent.Partial("Да."), AsrEvent.EndOfUtterance(0.8f)), 20 to listOf(AsrEvent.Partial("Да. Но")))))
        assertEquals(100, turnLength(emptyMap()))
    }

    @Test fun `extra dash is dropped but own dashes and minus stay`() {
        val answers = object : Translator {
            override fun translate(text: String) = "- $text"
            override fun close() = Unit
        }
        assertEquals("Мне нужен врач", answers.translateLines("Мне нужен врач"))
        assertEquals("- -5", answers.translateLines("-5"))
    }

    @Test fun `time heard by ear is marked, typed time is not`() = runTest {
        script = mapOf(1 to listOf(AsrEvent.Partial("Come at 8:45 PM")))
        val talk = conversation()
        talk.listen(Language.EN)
        advanceUntilIdle()
        talk.translate("Приходите в половине третьего дня")
        advanceUntilIdle()
        val (heard, typed) = talk.state.value.turns
        assertEquals("EN[Come at 20:45]" to Doubt.SPOKEN_TIME, heard.translated to heard.doubt)
        assertEquals("RU[Приходите в 2:30 PM]" to null, typed.translated to typed.doubt)
    }

    @Test fun `on a call the other side is heard whenever nobody else talks`() = runTest {
        script = mapOf(1 to listOf(AsrEvent.Partial("Hello")))
        val talk = conversation()
        talk.listenWhenIdle = Language.EN
        talk.say("Здравствуйте", "Good day", Language.RU)
        advanceTimeBy(900)
        assertEquals(Phase.SPEAKING, talk.state.value.phase)
        advanceTimeBy(2_000)
        assertEquals(Phase.LISTENING to Language.EN, talk.state.value.phase to talk.state.value.speaker)

        // The owner interrupts, then the app goes back to the call by itself.
        talk.translate("Да")
        advanceTimeBy(500)
        assertEquals(Phase.SPEAKING, talk.state.value.phase)
        advanceTimeBy(5_000)
        talk.listenWhenIdle = null
        advanceUntilIdle()
        assertEquals(listOf("Good day", "RU[Да]", "EN[Hello]"), talk.state.value.turns.map { it.translated }.distinct())
        assertEquals(Phase.IDLE, talk.state.value.phase)
        assertFalse(overlapped)
    }

    @Test fun `warming up loads all engines, says nothing and survives an error`() = runTest {
        val talk = conversation()
        talk.warmUp()
        assertEquals(listOf("tts EN", "asr EN", "asr RU", "mt RU-EN", "mt EN-RU", "tts RU"), used)
        assertTrue(spoken.isEmpty() && talk.state.value.turns.isEmpty())

        brokenTranslator = true
        talk.warmUp()
        assertTrue("warm-up failed" in logged)
        assertEquals(null, talk.state.value.problem)
    }

    @Test fun `memory is read from the process status`() {
        assertEquals("memory 429 MB, peak 466 MB", memoryUse("Name:\tapp\nVmHWM:\t  466480 kB\nVmRSS:\t  429208 kB\n"))
        assertEquals("memory ? MB, peak ? MB", memoryUse(""))
    }

    @Test fun `asking the time is not asking how long`() {
        mapOf(
            "Добрый день, сколько времени?" to "Добрый день, который час?",
            "Сколько сейчас времени" to "Который час",
            "Сколько время?" to "Который час?",
            "Сколько времени это займёт?" to "Сколько времени это займёт?",
            "Сколько времени осталось?" to "Сколько времени осталось?",
        ).forEach { (said, clear) -> assertEquals(clear, clearQuestion(said, Language.RU)) }
        assertEquals("How long?", clearQuestion("How long?", Language.EN))
    }

    @Test fun `one button starts and ends the owner's turn and the notification follows`() = runTest {
        script = mapOf(1 to listOf(AsrEvent.Partial("Добрый день")))
        val talk = conversation()
        fun notice() = noticeOf(CallPhase.TALKING, talk.state.value)
        talk.listenWhenIdle = Language.EN
        talk.say("Здравствуйте", "Good day", Language.RU)
        advanceTimeBy(500)
        assertEquals(CallNotice.SPEAKING, notice())
        advanceTimeBy(1_000)
        assertEquals(CallNotice.HEARING, notice())

        talk.ownerButton()
        advanceTimeBy(500)
        assertEquals(CallNotice.YOUR_TURN, notice())
        talk.ownerButton()
        advanceTimeBy(200)
        assertEquals("RU[Добрый день]", talk.state.value.turns.last().translated)
        assertEquals(CallNotice.SPEAKING, notice())
        assertEquals(CallNotice.WAITING, noticeOf(CallPhase.RINGING, talk.state.value))
        assertEquals(null, noticeOf(CallPhase.ENDED, talk.state.value))
        talk.listenWhenIdle = null
        talk.cancel()
    }

    @Test fun `text helpers`() {
        assertEquals(Language.RU, languageOf("Оплата через PayPal", Language.RU, Language.EN, Language.EN))
        assertEquals(Language.EN, languageOf("Hello, Иван and all", Language.RU, Language.EN, Language.RU))
        assertEquals(Language.EN, languageOf("10:30", Language.RU, Language.DE, Language.EN))
        assertEquals(Language.UK, languageOf("Де тут аптека? Мені потрібні ліки.", Language.RU, Language.UK, Language.RU))
        assertEquals(Language.UK, languageOf("Добрий день", Language.RU, Language.UK, Language.RU))
        assertEquals(Language.RU, languageOf("Добрый день", Language.RU, Language.UK, Language.UK))
        assertEquals(Language.RU, languageOf("Где тут аптека?", Language.RU, Language.UK, Language.UK))
        assertEquals(Language.RU, languageOf("Паспорт", Language.RU, Language.UK, Language.UK))
        assertEquals(Language.RU, languageOf("Добрий день", Language.RU, Language.EN, Language.EN))
        assertEquals("Котра година?", clearQuestion("Скільки зараз часу?", Language.UK))
        assertEquals("Скільки часу це займе?", clearQuestion("Скільки часу це займе?", Language.UK))
        assertEquals(listOf("Привет!", "Как дела?", "Хорошо"), sentences("Привет! Как дела?\n\n—\nХорошо"))
        assertEquals("RU[а]\n\nRU[б]", engines.translator(Language.RU, Language.EN).translateLines("а\n\n б "))
    }
}
