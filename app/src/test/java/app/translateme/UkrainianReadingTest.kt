package app.translateme

import app.translateme.engine.StressDictionary
import app.translateme.pipeline.UkrainianReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.LongBuffer
import java.text.Normalizer

class UkrainianReadingTest {
    private val reading = UkrainianReading(mapOf("вода" to 2, "м'ята" to 1, "їхати" to 1, "мене" to 2)::get)

    private fun assertRead(expected: String, text: String) = assertEquals(expected, reading.speakable(text).replace("\u0301", ""))

    @Test
    fun timesAreRead() {
        assertRead("приходьте о п'ятнадцятій тридцять.", "Приходьте о 15:30.")
        assertRead("з дев'ятої години до третьої нуль п'ять", "з 9:00 до 3:05")
        assertRead("о двадцять першій годині", "о 21:00 годині")
        assertRead("зараз восьма година", "Зараз 8:00")
    }

    @Test
    fun numbersAreRead() {
        assertRead("дві ночі, два дні, двадцять одна гривня", "2 ночі, 2 дні, 21 гривня")
        assertRead("це коштує п'ять тисяч двісті гривень", "Це коштує 5200 гривень")
        assertRead("п'ять тисяч гривень", "5 000 гривень")
        assertRead("тисяча п'ятсот", "1500")
        assertRead("п'ятого травня дві тисячі двадцять шостого року", "5 травня 2026 року")
        assertRead("три кома п'ять відсотків", "3,5%")
        assertRead("двадцять євро", "€20")
    }

    @Test
    fun phoneNumbersAreReadDigitByDigit() {
        assertRead("плюс три вісім нуль шість сім один два три чотири п'ять шість сім", "+380671234567")
        assertRead("нуль шість сім сто двадцять три сорок п'ять", "067 123 45")
    }

    @Test
    fun namesInLatinAreNotSkipped() = assertRead("я в телеграм", "Я в Telegram")

    @Test
    fun nothingButWhatTheVoiceKnowsIsLeft() {
        val known = ("_^$ !',-.:;?абвгґдежзиіклмнопрстуфхцчшщьюяє—\u0301\u0306\u0308").toSet()
        val text = reading.prepare("Їхати «далі»: ґанок, й’ого; 7 №3 (100%) — Müller @ 12:45… ~ 😀 ы")
        assertEquals("", text.filter { it !in known })
    }

    @Test
    fun stressIsPutAfterTheVowel() {
        assertEquals(Normalizer.normalize("вода\u0301, м'я\u0301та ї\u0301хати дім невідоме", Normalizer.Form.NFD), reading.prepare("Вода, м’ята їхати дім невідоме"))
    }

    @Test
    fun stressMovesAfterAPreposition() = assertEquals("у ме\u0301не. мене\u0301", reading.prepare("У мене. Мене"))

    @Test
    fun dictionaryFindsItsWords() {
        val words = mapOf("вода" to 2, "молоко" to 3, "лікар" to 1, "документи" to 3)
        val records = words.map { (word, vowel) -> (StressDictionary.hash(word) and 0xFFL.inv()) or vowel.toLong() }
            .sortedWith(java.lang.Long::compareUnsigned)
        val dictionary = StressDictionary(LongBuffer.wrap(records.toLongArray()))
        words.forEach { (word, vowel) -> assertEquals(vowel, dictionary.vowel(word)) }
        assertNull(dictionary.vowel("паспорт"))
        // The same numbers as in scripts/build-stress.py.
        assertEquals(-0x340d631b7bdddcdbL, StressDictionary.hash(""))
        assertEquals("af63dc4c8601ec8c", java.lang.Long.toHexString(StressDictionary.hash("a")))
    }
}
