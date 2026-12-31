package app.translateme.pipeline

/** "Wpół do czwartej" is 3:30: like the German one, the English model does not understand it. */
internal object PolishNumbers {
    private val stems = "pierwsz drug trzeci czwart piąt szóst siódm ósm dziewiąt dziesiąt jedenast dwunast trzynast czternast piętnast szesnast siedemnast osiemnast dziewiętnast dwudziest"
        .split(" ").withIndex().associate { it.value to it.index + 1 }

    private fun hours(ending: (String) -> String): Map<String, Int> {
        val simple = stems.map { (stem, value) -> stem + ending(stem) to value }
        val twenty = "dwudziest" + ending("dwudziest")
        return (simple + simple.take(3).map { (word, value) -> "$twenty $word" to 20 + value }).toMap()
    }

    /** "O trzeciej", "trzecia", "przed trzecią". */
    private val at = hours { if (it == "drug") "iej" else "ej" }
    private val named = hours { "a" }
    private val instrumental = hours { "ą" }

    private val units = "jeden dwa trzy cztery pięć sześć siedem osiem dziewięć".split(" ").withIndex().associate { it.value to it.index + 1 }
    private val teens = "dziesięć jedenaście dwanaście trzynaście czternaście piętnaście szesnaście siedemnaście osiemnaście dziewiętnaście".split(" ")
        .withIndex().associate { it.value to it.index + 10 }
    private val tens = "dwadzieścia trzydzieści czterdzieści pięćdziesiąt".split(" ").withIndex().associate { it.value to (it.index + 2) * 10 }
    private val small = units + teens + tens + tens.flatMap { (t, a) -> units.map { (u, b) -> "$t $u" to a + b } }
    private val digits = units + ("zero" to 0)

    private val hourAt = "(${words(at)}|1\\d|2[0-3]|[1-9])\\.?"
    private val hourNamed = "(${words(named)})"
    private val minute = "(${words(small)}|[1-5]?\\d)"
    private const val AT = "(o|do|od|po|przed|około|koło|na|między|a|godzinie)\\s+"

    private val half = rule("(?:(o) )?w?pół do (${words(at)}|1[0-2]|[1-9]\\b)")
    private val quarterPast = rule("kwadrans po $hourAt")
    private val quarterTo = rule("za kwadrans $hourNamed")
    private val quarterBefore = rule("kwadrans przed (${words(instrumental)})")
    private val past = rule("$minute (?:minut[ay]? )?po (${words(at)})")
    private val to = rule("za $minute (?:minut[ay]? )?$hourNamed")
    private val pair = rule("${AT}(${words(at)}) (${words(small.filterValues { it >= 10 })})")
    private val period = rule("${AT}(?:(1[0-2]|[1-9]):([0-5]\\d)|(${words(at.filterValues { it <= 12 })}|1[0-2]|[1-9])) (rano|po południu|wieczorem|w nocy)")
    private val digitByDigit = rule("(?:(?:${words(digits)})[\\s,-]+){2,}(?:${words(digits)})")

    fun toDigits(text: String): String = text
        .replace(half) { it.groupValues[1].let { o -> if (o.isEmpty()) "" else "$o " } + time(before(at.value(it.groupValues[2])), 30) }
        .replace(quarterPast) { time(at.value(it.groupValues[1]), 15) }
        .replace(quarterTo) { time(before(named.value(it.groupValues[1])), 45) }
        .replace(quarterBefore) { time(before(instrumental.value(it.groupValues[1])), 45) }
        .replace(past) { time(at.value(it.groupValues[2]), small.value(it.groupValues[1])) }
        .replace(to) { offset(small.value(it.groupValues[1]), false, named.value(it.groupValues[2])) }
        .replace(pair) { "${it.groupValues[1]} ${time(at.value(it.groupValues[2]), small.value(it.groupValues[3]))}" }
        .replace(period) {
            val (preposition, clockHour, minutes, hourWord, part) = it.destructured
            val hour = if (clockHour.isEmpty()) at.value(hourWord) else clockHour.toInt()
            "$preposition ${time(dayHour(hour, dayPart(part)), minutes.toIntOrNull() ?: 0)}"
        }
        .replace(digitByDigit) { spelled(it.value, digits) }

    private fun dayPart(word: String) = when (word.lowercase()) {
        "rano" -> DayPart.MORNING
        "w nocy" -> DayPart.NIGHT
        else -> DayPart.AFTERNOON
    }
}
