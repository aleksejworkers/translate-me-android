package app.translateme.pipeline

/** "Halb vier" is 3:30, half an hour BEFORE four; the English model makes 4:30 of it. */
internal object GermanNumbers {
    private val units = "ein zwei drei vier fünf sechs sieben acht neun".split(" ").withIndex().associate { it.value to it.index + 1 }
    private val teens = "zehn elf zwölf dreizehn vierzehn fünfzehn sechzehn siebzehn achtzehn neunzehn".split(" ")
        .withIndex().associate { it.value to it.index + 10 }
    private val tens = "zwanzig dreißig vierzig fünfzig".split(" ").withIndex().associate { it.value to (it.index + 2) * 10 }
    private val small = units + ("eins" to 1) + teens + tens + tens.flatMap { (t, a) -> units.map { (u, b) -> "${u}und$t" to a + b } }
    private val hours = small.filterValues { it <= 12 }
    private val digits = units + mapOf("null" to 0, "eins" to 1, "zwo" to 2)

    private val hour = "(${words(hours)}|1[0-2]|[1-9])"
    private val dayHour = "(${words(small.filterValues { it <= 24 })}|1\\d|2[0-4]|\\d)"
    private val minute = "(${words(small)}|[1-5]?\\d)"
    private const val AT = "(um|bis|seit|ab|gegen|vor|nach|es ist|kurz)\\s+"

    private val nearHalf = rule("$minute (?:Minuten )?(vor|nach) halb $hour")
    private val half = rule("halb $hour")
    private val threeQuarters = rule("dreiviertel $hour")
    private val quarter = rule("Viertel (vor|nach) $hour")
    // Said in the east and the south: "viertel vier" is 3:15.
    private val quarterOf = rule("${AT}viertel $hour")
    private val offset = rule("$minute Minuten (vor|nach) $hour(?: Uhr)?")
    private val offsetAt = rule("${AT}$minute (vor|nach) $hour(?: Uhr)?")
    private val clock = rule("$dayHour Uhr(?: $minute(?! (?:Minuten|Euro|Personen)))?")
    private val period = rule(
        "(?:(1[0-2]|[1-9]):([0-5]\\d)(?: Uhr)?|(?<=um )$hour) (morgens|vormittags|nachmittags|abends|nachts|am Nachmittag|am Abend|in der Nacht)",
    )
    private val digitByDigit = rule("(?:(?:${words(digits)})[\\s,-]+){2,}(?:${words(digits)})")

    fun toDigits(text: String): String = text
        .replace(nearHalf) { time(before(hours.value(it.groupValues[3])), 30 + minutes(it.groupValues[1], it.groupValues[2])) }
        .replace(half) { time(before(hours.value(it.groupValues[1])), 30) }
        .replace(threeQuarters) { time(before(hours.value(it.groupValues[1])), 45) }
        .replace(quarter) { offset(15, it.groupValues[1], it.groupValues[2]) }
        .replace(quarterOf) { "${it.groupValues[1]} ${time(before(hours.value(it.groupValues[2])), 15)}" }
        .replace(offset) { offset(small.value(it.groupValues[1]), it.groupValues[2], it.groupValues[3]) }
        .replace(offsetAt) { "${it.groupValues[1]} ${offset(small.value(it.groupValues[2]), it.groupValues[3], it.groupValues[4])}" }
        .replace(clock) { time(small.value(it.groupValues[1]), it.groupValues[2].let { m -> if (m.isEmpty()) 0 else small.value(m) }) }
        .replace(period) {
            val (clockHour, minutes, hourWord, part) = it.destructured
            time(dayHour(if (clockHour.isEmpty()) hours.value(hourWord) else clockHour.toInt(), dayPart(part)), minutes.toIntOrNull() ?: 0)
        }
        .replace(digitByDigit) { spelled(it.value, digits) }

    private fun minutes(word: String, side: String) = small.value(word) * if (side.lowercase() == "nach") 1 else -1

    private fun offset(minutes: Int, side: String, hourWord: String) = offset(minutes, side.lowercase() == "nach", hours.value(hourWord))

    private fun dayPart(word: String) = when (word.lowercase()) {
        "morgens", "vormittags" -> DayPart.MORNING
        "nachts", "in der nacht" -> DayPart.NIGHT
        else -> DayPart.AFTERNOON
    }
}
