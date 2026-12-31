package app.translateme.pipeline

import app.translateme.engine.Language

/**
 * The translation models get spoken forms of time wrong ("half past ten" became 9:30) but keep digits, so times and
 * risky numbers are written as digits before the translation. Numbers that survive as words are left alone.
 */
fun digitsFirst(text: String, language: Language): String =
    when (language) {
        Language.RU -> RussianNumbers.toDigits(text)
        Language.EN -> EnglishNumbers.toDigits(text)
        Language.DE -> GermanNumbers.toDigits(text)
        Language.PL -> PolishNumbers.toDigits(text)
        Language.UK -> UkrainianNumbers.toDigits(text)
    }

private val clock = Regex("(?<![\\d:])([01]?\\d|2[0-3]):([0-5]\\d)(?![\\d:])")

fun hasClockTime(text: String) = clock.containsMatchIn(text)

/** English speakers expect 3:30 PM, and the voice reads it better than 15:30. Morning hours are left as they are. */
fun amPm(text: String): String = clock.replace(text) { match ->
    val hour = match.groupValues[1].toInt()
    val minutes = match.groupValues[2]
    when {
        hour > 12 -> "${hour - 12}:$minutes PM"
        hour == 0 -> "12:$minutes AM"
        else -> match.value
    }
}

private val number = Regex("\\d+(?:[.,:\\s]\\d+)*")

/** True when a number of two or more digits did not make it into the translation. */
fun lostNumber(source: String, translated: String): Boolean {
    fun digits(text: String) = number.findAll(text).map { match -> match.value.filter(Char::isDigit) }.toList()
    val kept = digits(translated).toMutableList()
    return digits(source).filter { it.length > 1 }.any { !kept.remove(it) }
}

internal fun time(hour: Int, minute: Int) = "%d:%02d".format(java.util.Locale.ROOT, hour, minute)

/** The hour before [hour] on a 12-hour dial: "a quarter to one" is 12:45. */
internal fun before(hour: Int) = if (hour == 1) 12 else hour - 1

internal fun words(map: Map<String, Int>) = map.keys.sortedByDescending(String::length).joinToString("|") { it.replace(" ", "[\\s-]+") }

internal fun Map<String, Int>.value(word: String): Int = word.toIntOrNull() ?: getValue(word.lowercase().replace(Regex("[\\s-]+"), " "))

/** [minutes] after or before [hour] on a 12-hour dial. */
internal fun offset(minutes: Int, after: Boolean, hour: Int) = if (after) time(hour, minutes) else time(before(hour), 60 - minutes)

internal enum class DayPart { MORNING, AFTERNOON, NIGHT }

/** An hour of a 12-hour dial on the 24-hour one. */
internal fun dayHour(hour: Int, part: DayPart) = when (part) {
    DayPart.MORNING -> hour % 12
    DayPart.AFTERNOON -> hour % 12 + 12
    DayPart.NIGHT -> if (hour in 9..11) hour + 12 else hour % 12
}

/** "Five five one" as "551". */
internal fun spelled(text: String, digits: Map<String, Int>) =
    text.lowercase().split(Regex("[\\s,-]+")).joinToString("") { "${digits.getValue(it)}" }

internal fun rule(pattern: String) = Regex("(?<![\\p{L}\\d:])$pattern(?![\\p{L}\\d]|:\\d)", RegexOption.IGNORE_CASE)

private object EnglishNumbers {
    private val units = "one two three four five six seven eight nine".split(" ").withIndex().associate { it.value to it.index + 1 }
    private val teens = "ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(" ")
        .withIndex().associate { it.value to it.index + 10 }
    private val tens = "twenty thirty forty fifty sixty seventy eighty ninety".split(" ").withIndex().associate { it.value to (it.index + 2) * 10 }
    private val small = units + teens + tens + tens.flatMap { (t, a) -> units.map { (u, b) -> "$t $u" to a + b } }
    private val hours = (units + teens).filterValues { it <= 12 }
    private val minutes = small.filterValues { it < 60 }

    private val hour = "(${words(hours)}|1[0-2]|[1-9])"
    private val minute = "(${words(minutes)}|[1-5]?\\d)"
    private const val AT = "(at|by|around|about|until|till|before|after|since|from|it's|it is)\\s+"

    private val half = rule("half past $hour")
    private val quarter = rule("(?:a )?quarter (past|after|to|till) $hour")
    private val offset = rule("$minute minutes? (past|after|to|till) $hour")
    // Without "minutes" these words may be a range: "ten to five people".
    private val offsetAt = rule("${AT}$minute (past|to|till) $hour")
    private val pair = rule("${AT}(${words(hours)})[\\s-]+(${words(minutes.filterValues { it >= 10 })})")
    private val oClock = rule("$hour o'?\\s?clock")
    private const val PERIOD = "(a\\.m\\.(?=\\s+\\p{Ll})|p\\.m\\.(?=\\s+\\p{Ll})|a\\.?m\\b|p\\.?m\\b|in the morning|in the afternoon|in the evening|at night)"
    private val period = Regex("(?<![\\p{L}\\d:])(?:(1[0-2]|[1-9]):([0-5]\\d)|$hour)\\s*$PERIOD", RegexOption.IGNORE_CASE)
    private val year = rule("(in|since|of) (nineteen|twenty)[\\s-]+(${words(small.filterValues { it >= 10 })})")
    private val compound = rule(
        "(?:(${words(small)})[\\s-]+thousand(?:\\s+(?:and\\s+)?)?)?(?:(${words(units)})[\\s-]+hundred(?:\\s+(?:and\\s+)?)?)?(${words(small)})?",
    )
    private val digitByDigit = rule("(?:(?:${words(units)}|zero|oh)[\\s,-]+){2,}(?:${words(units)}|zero|oh)")

    fun toDigits(text: String): String = text
        .replace(half) { time(hours.value(it.groupValues[1]), 30) }
        .replace(quarter) { offset(15, it.groupValues[1], it.groupValues[2]) }
        .replace(offset) { offset(minutes.value(it.groupValues[1]), it.groupValues[2], it.groupValues[3]) }
        .replace(offsetAt) { "${it.groupValues[1]} ${offset(minutes.value(it.groupValues[2]), it.groupValues[3], it.groupValues[4])}" }
        .replace(pair) { "${it.groupValues[1]} ${time(hours.value(it.groupValues[2]), minutes.value(it.groupValues[3]))}" }
        .replace(oClock) { time(hours.value(it.groupValues[1]), 0) }
        .replace(period, ::withPeriod)
        .replace(digitByDigit) { match -> match.value.lowercase().split(Regex("[\\s,-]+")).joinToString("") { "${units[it] ?: 0}" } }
        .replace(year) { "${it.groupValues[1]} ${small.value(it.groupValues[2]) * 100 + small.value(it.groupValues[3])}" }
        .replace(compound, ::compoundValue)

    private fun offset(minutes: Int, word: String, hourWord: String): String {
        val hour = hours.value(hourWord)
        return if (word.lowercase() in setOf("past", "after")) time(hour, minutes) else time(before(hour), 60 - minutes)
    }

    private fun withPeriod(match: MatchResult): String {
        val (clockHour, minutes, hourWord, period) = match.destructured
        val hour = if (clockHour.isEmpty()) hours.value(hourWord) else clockHour.toInt()
        val morning = period.lowercase().let { it.startsWith("a") && it != "at night" || it == "in the morning" }
        val afterMidnight = period.equals("at night", ignoreCase = true) && (hour == 12 || hour < 5)
        val value = if (morning || afterMidnight) hour % 12 else hour % 12 + 12
        return time(value, minutes.toIntOrNull() ?: 0)
    }

    private fun compoundValue(match: MatchResult): String {
        val (thousands, hundreds, rest) = match.destructured
        val simple = thousands.isEmpty() && hundreds.isEmpty() && !rest.contains(Regex("[\\s-]"))
        if (match.value.isEmpty() || simple) return match.value
        fun value(word: String) = if (word.isEmpty()) 0 else small.value(word)
        val tail = match.value.takeLastWhile(Char::isWhitespace)
        return "${value(thousands) * 1000 + value(hundreds) * 100 + value(rest)}$tail"
    }
}

private object RussianNumbers {
    private val hours = "час два три четыре пять шесть семь восемь девять десять одиннадцать двенадцать".split(" ")
        .withIndex().associate { it.value to it.index + 1 }
    private val ordinals = "первого второго третьего четвертого пятого шестого седьмого восьмого девятого десятого одиннадцатого двенадцатого"
        .split(" ").withIndex().associate { it.value to it.index + 1 }
    private val minutes = mapOf(
        "пять" to 5, "десять" to 10, "пятнадцать" to 15, "двадцать" to 20, "двадцать пять" to 25,
        "пяти" to 5, "десяти" to 10, "пятнадцати" to 15, "двадцати" to 20, "двадцати пяти" to 25, "четверти" to 15, "четверть" to 15,
    )
    private val digits = "ноль один два три четыре пять шесть семь восемь девять".split(" ").withIndex().associate { it.value to it.index }

    private val hour = "(${words(hours)}|1[0-2]|[1-9])"
    private val next = "(${words(ordinals)}|четвёртого)"
    // "The second half", "the first quarter": the ordinal belongs to the noun after it.
    private const val NOT_A_THING = "(?!\\s+(?:тайм|матч|раунд|этап|год|век|месяц|квартал|класс|ряд|курс|урок|акт|сезон|том|глав))"

    private val half = rule("(?:половин[аеуы]\\s+|пол[\\s-]?)$next$NOT_A_THING")
    private val past = rule("(?:(четверть)|(${words(minutes)}|[1-5]?\\d)\\s+минут[аы]?)\\s+$next$NOT_A_THING")
    private val without = rule("(?:(\\p{L}+)(\\s+))?без\\s+(${words(minutes)}|[1-5]?\\d)(?:\\s+минут[аы]?)?\\s+$hour")
    private val period = rule("(в|к|до|около|с|после|на|сейчас)\\s+(?:(1[0-2]|[1-9]):([0-5]\\d)|$hour)(?:\\s+час(?:а|ов)?)?\\s+(утра|дня|вечера|ночи)")
    private val oneAndHalfThousand = rule("полтор[ыа]\\s+тысяч[иа]?")
    private val oneAndHalf = rule("полтор[ыа]|полутора")
    private val digitByDigit = rule("(?:(?:${words(digits)})[\\s,-]+){2,}(?:${words(digits)})")
    private val noPreposition = setOf("в", "к", "до", "около", "с", "после", "на", "сейчас", "уже", "почти", "ровно", "и", "или")

    fun toDigits(text: String): String = text
        .replace(half) { time(before(ordinal(it.groupValues[1])), 30) }
        .replace(past) { time(before(ordinal(it.groupValues[3])), minutes.value(it.groupValues[1] + it.groupValues[2])) }
        .replace(without, ::minutesTo)
        .replace(period, ::withPeriod)
        .replace(oneAndHalfThousand, "1500")
        .replace(oneAndHalf, "1,5")
        .replace(digitByDigit) { spelled(it.value, digits) }

    private fun ordinal(word: String) = ordinals.value(word.lowercase().replace('ё', 'е'))

    /** "Приходите без четверти пять" needs a preposition once the time is in digits. */
    private fun minutesTo(match: MatchResult): String {
        val (word, space, minute, hourWord) = match.destructured
        val value = time(before(hours.value(hourWord)), 60 - minutes.value(minute))
        return if (word.isEmpty()) value else word + space + (if (word.lowercase() in noPreposition) "" else "в ") + value
    }

    private fun withPeriod(match: MatchResult): String {
        val (preposition, clockHour, minute, hourWord, period) = match.destructured
        val hour = if (clockHour.isEmpty()) hours.value(hourWord) else clockHour.toInt()
        val part = when (period.lowercase()) {
            "дня", "вечера" -> DayPart.AFTERNOON
            "ночи" -> DayPart.NIGHT
            else -> DayPart.MORNING
        }
        return "$preposition ${time(dayHour(hour, part), minute.toIntOrNull() ?: 0)}"
    }
}
