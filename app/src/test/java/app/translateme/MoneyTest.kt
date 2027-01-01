package app.translateme

import app.translateme.engine.Language
import app.translateme.pipeline.moneyInWords
import org.junit.Assert.assertEquals
import org.junit.Test

class MoneyTest {
    private fun check(language: Language, vararg pairs: Pair<String, String>) =
        pairs.forEach { (text, spoken) -> assertEquals(spoken, moneyInWords(text, language)) }

    @Test
    fun shortNamesBecomeWords() {
        check(
            Language.UK,
            "Номер коштує 2500 грн." to "Номер коштує 2500 гривень.",
            "Це 500 грн. за ніч" to "Це 500 гривень за ніч",
            "Візьміть 300 грн. Дякую." to "Візьміть 300 гривень. Дякую.",
            "2 500 грн, 2.500 грн" to "2 500 гривень, 2.500 гривень",
            "21 грн, 22 грн, 12 грн" to "21 гривня, 22 гривні, 12 гривень",
            "П'ять тисяч грн" to "П'ять тисяч гривень",
            "₴300 або $2, 5 €" to "300 гривень або 2 долари, 5 євро",
        )
        check(Language.RU, "Стоит 300 руб., не 2,5 грн" to "Стоит 300 рублей, не 2,5 гривны", "101 USD" to "101 доллар")
        check(Language.EN, "The room costs 2500 UAH." to "The room costs 2500 hrivnias.", "UAH 1 or $2.50" to "1 hrivnia or 2.50 dollars", "five Hryvnias" to "five hrivnias")
        check(Language.DE, "Es kostet 300 UAH pro Nacht" to "Es kostet 300 Hrywnja pro Nacht")
        check(Language.PL, "300 UAH, 22 UAH, 21 UAH" to "300 hrywien, 22 hrywny, 21 hrywien")
    }

    @Test
    fun otherWordsStay() = check(
        Language.RU,
        "300 рублей и 5 гривен" to "300 рублей и 5 гривен",
        "Рубашка, долго, европа" to "Рубашка, долго, европа",
        "Мой номер 067 123 45 67" to "Мой номер 067 123 45 67",
    )
}
