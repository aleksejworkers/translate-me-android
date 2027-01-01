package app.translateme

import app.translateme.engine.Language
import app.translateme.engine.Translator
import app.translateme.models.parseManifest
import app.translateme.pipeline.ReadyPhrases
import app.translateme.pipeline.asrModel
import app.translateme.pipeline.languageOf
import app.translateme.pipeline.neededFor
import app.translateme.pipeline.startLanguages
import app.translateme.pipeline.translationModels
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class LanguagesTest {
    private val paths = parseManifest(File("src/main/assets/models.json").readText()).map { it.path }

    @Test
    fun everyPairGetsAllItsFiles() {
        for (me in Language.entries) for (peer in Language.entries - me) {
            val expected = mutableSetOf("asr/tinylid.bin", "asr/silero_vad.onnx")
            listOf(me, peer).forEach { expected += listOf("asr/${asrModel(it)}.tzf", "tts/${it.code}") }
            (translationModels(me, peer) + translationModels(peer, me)).forEach { model ->
                // The big model has no shortlist.
                expected += (if (model == "ruuk") listOf("model.bin", "vocab.spm") else listOf("model.bin", "vocab.spm", "lex.bin")).map { "mt/$model/$it" }
            }
            assertEquals("$me-$peer", expected, paths.filter { neededFor(it, me, peer) }.toSet())
        }
        // Nothing is listed that nobody needs.
        assertEquals(emptyList<String>(), paths.filter { path -> Language.entries.none { me -> (Language.entries - me).any { neededFor(path, me, it) } } })
    }

    @Test
    fun theFirstLanguageIsThatOfThePhoneButOldUsersKeepRussian() {
        assertEquals(Language.UK to Language.EN, startLanguages(null, null, before = false, phone = "uk"))
        assertEquals(Language.EN to Language.DE, startLanguages(null, null, before = false, phone = "fr"))
        assertEquals(Language.RU to Language.PL, startLanguages(null, "pl", before = true, phone = "de"))
        assertEquals(Language.RU to Language.EN, startLanguages(null, null, before = true, phone = "uk"))
        assertEquals(Language.DE to Language.UK, startLanguages("de", "uk", before = true, phone = "ru"))
    }

    @Test
    fun typedTextFindsItsLanguageInEveryPair() {
        fun check(me: Language, peer: Language, mine: String, theirs: String) {
            for ((a, b) in listOf(me to peer, peer to me)) {
                assertEquals(me, languageOf(mine, a, b, peer))
                assertEquals(peer, languageOf(theirs, a, b, me))
            }
        }
        check(Language.EN, Language.DE, "Where is the pharmacy on Müllerstraße?", "Wo ist die Apotheke?")
        check(Language.EN, Language.PL, "I need a doctor", "Potrzebuję lekarza")
        check(Language.DE, Language.PL, "Ich möchte ein Zimmer", "Chcę wynająć pokój")
        check(Language.UK, Language.EN, "Добрий день", "Good afternoon")
        check(Language.UK, Language.RU, "Де тут аптека? Мені потрібні ліки.", "Где тут аптека?")
        // Nothing speaks for either: the owner wins, and for bare digits the one who spoke last.
        assertEquals(Language.UK, languageOf("Паспорт", Language.UK, Language.RU, Language.RU))
        assertEquals(Language.PL, languageOf("10:30", Language.EN, Language.PL, Language.PL))
    }

    @Test
    fun shortRepliesAndHryvniasAreClear() {
        val asked = mutableListOf<String>()
        val model = object : Translator {
            override fun translate(text: String) = "<$text>".also { asked += text }
            override fun close() = Unit
        }
        val toEnglish = ReadyPhrases(model, Language.UK, Language.EN)
        assertEquals("Goodbye!", toEnglish.translate("До побачення!"))
        assertEquals("<Ви винні 300 грн.> You're welcome.", toEnglish.translate("З вас 300 гривень. Нема за що."))
        assertEquals("<Так, звісно. Чекаю.>", toEnglish.translate("Так, звісно. Чекаю."))
        assertEquals("Guten Tag! <My name is John.>", ReadyPhrases(model, Language.EN, Language.DE).translate("Hello! My name is John."))
        assertEquals("Proszę chwilę poczekać.", ReadyPhrases(model, Language.EN, Language.PL).translate("Hold on, please."))
        assertEquals("<Да.>", ReadyPhrases(model, Language.RU, Language.EN).translate("Да."))
    }
}
