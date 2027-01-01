package app.translateme

import app.translateme.engine.Language
import app.translateme.engine.Translator
import app.translateme.pipeline.RussianUkrainian
import app.translateme.pipeline.sentencesOf
import org.junit.Assert.assertEquals
import org.junit.Test

class RussianUkrainianTest {
    private val asked = mutableListOf<String>()
    private val model = object : Translator {
        override fun translate(text: String) = "<${text.substringAfter("<< ")}>".also { asked += text }
        override fun close() = Unit
    }

    @Test
    fun everySentenceNamesItsLanguage() {
        assertEquals("<Это Иван.> <Вы дома?>", RussianUkrainian(model, Language.UK).translate("Это Иван. Вы дома?"))
        assertEquals("<Хто це?>", RussianUkrainian(model, Language.RU).translate("Хто це?"))
        assertEquals(listOf(">>ukr<< Это Иван.", ">>ukr<< Вы дома?", ">>rus<< Хто це?"), asked)
    }

    @Test
    fun shortRepliesAreReady() {
        val toUkrainian = RussianUkrainian(model, Language.UK)
        assertEquals("Так.", toUkrainian.translate("Да."))
        assertEquals("ні", toUkrainian.translate("нет"))
        assertEquals("<Вы поможете?> Так!", toUkrainian.translate("Вы поможете? Да!"))
        assertEquals("Котра година?", toUkrainian.translate("Который час?"))
        assertEquals("<Да, конечно.>", toUkrainian.translate("Да, конечно."))
        val toRussian = RussianUkrainian(model, Language.RU)
        assertEquals("Да.", toRussian.translate("Так."))
        assertEquals("Не за что!", toRussian.translate("Нема за що!"))
        assertEquals("<...>", toRussian.translate("..."))
    }

    @Test
    fun greetingIsPolite() {
        assertEquals("<Добрый день, это Иван.>", RussianUkrainian(model, Language.UK).translate("Здравствуйте, это Иван."))
        assertEquals("<Здоровенькі були!>", RussianUkrainian(model, Language.RU).translate("Здоровенькі були!"))
    }

    @Test
    fun hryvniasDoNotBecomeDollars() {
        val echo = object : Translator {
            override fun translate(text: String) = text.substringAfter("<< ").replace("З вас", "Из них").also { asked += text }
            override fun close() = Unit
        }
        val toRussian = RussianUkrainian(echo, Language.RU)
        assertEquals("2100 гривен. 21 гривна.", toRussian.translate("2100 гривень. 21 гривень."))
        assertEquals("С вас 300 гривен.", toRussian.translate("З вас 300 гривень."))
        assertEquals("С вас 22 гривны", toRussian.translate("З вас 22₴"))
        assertEquals("Из них двое", toRussian.translate("З вас двое"))
        assertEquals(">>rus<< 2100 грн.", asked.first())
    }

    @Test
    fun abbreviationsDoNotEndSentences() {
        assertEquals(listOf("Живу на ул. Шевченко, д. 12.", "Цена 500 грн. за ночь!", "Жду…"), sentencesOf("Живу на ул. Шевченко, д. 12. Цена 500 грн. за ночь!  Жду…"))
        assertEquals(listOf("Приходите в 15.30"), sentencesOf("Приходите в 15.30"))
        assertEquals(emptyList<String>(), sentencesOf("  "))
    }
}
