package app.translateme.pipeline

import app.translateme.engine.Language

/** The translation shortens "гривен" to "грн" or "UAH", and a voice would spell that out. For the voice only: the screen keeps the text. */
fun moneyInWords(text: String, language: Language): String {
    val names = NAMES.getValue(language)
    // The English voice stumbles over the "hry".
    val readable = if (language == Language.EN) text.replace(Regex("(?i)hryvn"), "hrivn") else text
    val tidy = BEFORE.replace(readable) { "${it.groupValues[2]} ${it.groupValues[1]}" }
    return AFTER.replace(tidy) { match ->
        val (number, space, code) = match.destructured
        number + space.ifEmpty { if (number.isEmpty()) "" else " " } + names[currency(code)].split("/").form(number, language)
    }
}

/** Hryvnia, rouble, dollar, euro: one, two to four, many. */
private val NAMES = mapOf(
    Language.RU to listOf("гривна/гривны/гривен", "рубль/рубля/рублей", "доллар/доллара/долларов", "евро/евро/евро"),
    Language.UK to listOf("гривня/гривні/гривень", "рубль/рублі/рублів", "долар/долари/доларів", "євро/євро/євро"),
    Language.PL to listOf("hrywna/hrywny/hrywien", "rubel/ruble/rubli", "dolar/dolary/dolarów", "euro/euro/euro"),
    Language.EN to listOf("hrivnia/hrivnias/hrivnias", "ruble/rubles/rubles", "dollar/dollars/dollars", "euro/euros/euros"),
    Language.DE to listOf("Hrywnja/Hrywnja/Hrywnja", "Rubel/Rubel/Rubel", "Dollar/Dollar/Dollar", "Euro/Euro/Euro"),
)

private val CODES = listOf(setOf("грн", "uah", "₴"), setOf("руб", "rub", "₽"), setOf("дол", "usd", "$"), setOf("eur", "€"))
private const val CODE = "(?i:грн|uah|₴|руб|rub|₽|дол|usd|\\$|eur|€)"
private const val NUMBER = "\\d+(?:[ \\u00A0\\u202F.,]\\d+)*"

/** "$200", "UAH 300". */
private val BEFORE = Regex("(?<!\\p{L}|\\d|\\d )($CODE)\\s?($NUMBER)")

/** The full stop of "грн." goes, unless it also ends the sentence. */
private val AFTER = Regex("(?:($NUMBER)(\\s?)|(?<![\\p{L}\\d]))($CODE)(?!\\p{L})(?:\\.(?=\\s*[\\p{Ll},;:?!)]))?")

private fun currency(code: String) = CODES.indexOfFirst { code.lowercase() in it }

private fun List<String>.form(number: String, language: Language): String {
    val parts = number.split(Regex("[ \\u00A0\\u202F.,]"))
    val whole = parts.size == 1 || parts.drop(1).all { it.length == 3 }
    val slavic = language != Language.EN && language != Language.DE
    // "2,5 гривны", "2.5 dollars".
    if (!whole) return this[1]
    val value = parts.joinToString("").takeLast(9).toIntOrNull() ?: return this[2]
    return when {
        value == 1 -> this[0]
        !slavic || value % 100 in 11..14 -> this[2]
        value % 10 == 1 && language != Language.PL -> this[0]
        value % 10 in 2..4 -> this[1]
        else -> this[2]
    }
}
