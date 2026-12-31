package app.translateme.pipeline

/** "Пів на четверту" is 3:30 and "чверть на четверту" 3:15: the English model turns both into nonsense. */
internal object UkrainianNumbers {
    private val stems = "перш друг трет четверт п'ят шост сьом восьм дев'ят десят одинадцят дванадцят тринадцят чотирнадцят п'ятнадцят шістнадцят сімнадцят вісімнадцят дев'ятнадцят двадцят"
        .split(" ").withIndex().associate { it.value to it.index + 1 }

    /** [third] is the soft ending of "третя". */
    private fun hours(ending: String, third: String): Map<String, Int> {
        fun word(stem: String) = stem + if (stem == "трет") third else ending
        val simple = stems.map { (stem, value) -> word(stem) to value }
        return (simple + simple.take(3).map { (word, value) -> "двадцять $word" to 20 + value }).toMap()
    }

    private val named = hours("а", "я")
    private val towards = hours("у", "ю")
    private val at = hours("ій", "ій")
    private val of = hours("ої", "ьої")
    private val atOrOf = at + of

    private val units = "один два три чотири п'ять шість сім вісім дев'ять".split(" ").withIndex().associate { it.value to it.index + 1 }
    private val teens = "десять одинадцять дванадцять тринадцять чотирнадцять п'ятнадцять шістнадцять сімнадцять вісімнадцять дев'ятнадцять".split(" ")
        .withIndex().associate { it.value to it.index + 10 }
    private val tens = "двадцять тридцять сорок п'ятдесят".split(" ").withIndex().associate { it.value to (it.index + 2) * 10 }
    private val small = units + teens + tens + tens.flatMap { (t, a) -> units.map { (u, b) -> "$t $u" to a + b } }
    private val digits = units + ("нуль" to 0)

    private val minute = "(${words(small)}|[1-5]?\\d)"
    private const val AT = "(о|об|до|від|з|після|близько|приблизно|на|зараз)\\s+"

    private val half = rule("пів\\s?(?:на (${words(towards)}|1[0-2]|[1-9])|до (${words(of)}|1[0-2]|[1-9]))")
    private val quarterTowards = rule("чверть на (${words(towards)}|1[0-2]|[1-9])")
    private val quarterPast = rule("чверть (?:по|після) (${words(atOrOf)}|1[0-2]|[1-9])")
    private val quarterTo = rule("(?:за чверть (${words(named)})|чверть до (${words(of)}))")
    private val towardsNext = rule("$minute хвилин[иу]? на (${words(towards)})")
    private val past = rule("$minute (?:хвилин[иу]? )?(?:по|після) (${words(atOrOf)})(?!\\s+(?:вулиц|лінії|програм|частин|груп|поверх))")
    private val to = rule("за $minute (?:хвилин[иу]? )?(${words(named)})")
    private val pair = rule("${AT}(${words(atOrOf)})(?: годин[іи])? (${words(small.filterValues { it >= 10 })})(?: хвилин[иу]?)?")
    private val period = rule("${AT}(?:(1[0-2]|[1-9]):([0-5]\\d)|(${words(atOrOf.filterValues { it <= 12 })}|1[0-2]|[1-9]))(?: годин[іиа])? (ранку|дня|вечора|ночі)")
    private val digitByDigit = rule("(?:(?:${words(digits)})[\\s,-]+){2,}(?:${words(digits)})")
    private val apostrophe = Regex("(?<=\\p{L})[’ʼ`](?=\\p{L})")

    fun toDigits(text: String): String = text
        .replace(apostrophe, "'")
        .replace(half) { time(before((towards + of).value(it.either(1, 2))), 30) }
        .replace(quarterTowards) { time(before(towards.value(it.groupValues[1])), 15) }
        .replace(quarterPast) { time(atOrOf.value(it.groupValues[1]), 15) }
        .replace(quarterTo) { time(before((named + of).value(it.either(1, 2))), 45) }
        .replace(towardsNext) { time(before(towards.value(it.groupValues[2])), small.value(it.groupValues[1])) }
        .replace(past) { time(atOrOf.value(it.groupValues[2]), small.value(it.groupValues[1])) }
        .replace(to) { offset(small.value(it.groupValues[1]), false, named.value(it.groupValues[2])) }
        .replace(pair) { "${it.groupValues[1]} ${time(atOrOf.value(it.groupValues[2]), small.value(it.groupValues[3]))}" }
        .replace(period) {
            val (preposition, clockHour, minutes, hourWord, part) = it.destructured
            val hour = if (clockHour.isEmpty()) atOrOf.value(hourWord) else clockHour.toInt()
            "$preposition ${time(dayHour(hour, dayPart(part)), minutes.toIntOrNull() ?: 0)}"
        }
        .replace(digitByDigit) { spelled(it.value, digits) }

    private fun MatchResult.either(first: Int, second: Int) = groupValues[first].ifEmpty { groupValues[second] }

    private fun dayPart(word: String) = when (word.lowercase()) {
        "ранку" -> DayPart.MORNING
        "ночі" -> DayPart.NIGHT
        else -> DayPart.AFTERNOON
    }
}
