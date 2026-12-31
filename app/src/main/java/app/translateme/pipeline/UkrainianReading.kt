package app.translateme.pipeline

import java.text.Normalizer

/**
 * Prepares a text for a voice that reads Ukrainian letters and skips everything else without a word:
 * numbers, signs and Latin names become Ukrainian words, and long words get their stress.
 */
internal class UkrainianReading(private val stressedVowel: (String) -> Int?) {
    fun prepare(text: String): String = Normalizer.normalize(stress(speakable(text)), Normalizer.Form.NFD)

    internal fun speakable(text: String): String {
        var out = text.lowercase().replace(Regex("[’ʼ`´]"), "'").replace(Regex("[\\u00A0\\u202F]"), " ").replace("…", ".")
        out = joinThousands(out)
        out = TIME.replace(out) { time(it) ?: it.value }
        out = DAY.replace(out) { it.groupValues[1].toInt().takeIf { day -> day in 1..31 }?.let { day -> ordinal(day, "ого") + it.groupValues[2] } ?: it.value }
        out = YEAR.replace(out) { ordinal(it.groupValues[1].toInt(), "ого") + it.groupValues[2] }
        out = MONEY.replace(out) { "${it.groupValues[2]} ${it.groupValues[1]}" }
        out = DECIMAL.replace(out) { "${it.groupValues[1]} кома ${it.groupValues[2]}" }
        out = NUMBER.replace(out) { " " + number(it.groupValues[1], it.groupValues[2]) + " " }
        SIGNS.forEach { (sign, word) -> out = out.replace(sign, " $word ") }
        LATIN.forEach { (latin, letters) -> out = out.replace(latin, letters) }
        return out.replace(Regex("[^а-щьюяєіїґ$ACUTE' .,!?:;—-]"), " ").replace(Regex("\\s+"), " ").replace(Regex(" (?=[.,!?:;])"), "").trim()
    }

    private fun stress(text: String) = WORD.replace(text) { match ->
        val word = match.value
        val vowels = word.indices.filter { word[it] in VOWELS }
        if (ACUTE in word || vowels.size < 2) return@replace word
        val number = if (word in MOVING && AFTER.containsMatchIn(text.substring(0, match.range.first))) 1 else stressedVowel(word)
        val at = number?.let { vowels.getOrNull(it - 1) } ?: return@replace word
        word.substring(0, at + 1) + ACUTE + word.substring(at + 1)
    }

    /** "5 000" is one number, "067 123 45 67" is not. */
    private fun joinThousands(text: String) = Regex("(?<![\\d ]|\\d )([1-9]\\d{0,2})((?: \\d{3})+)(?![ ]?\\d)").replace(text) { match ->
        if (match.groupValues[2].contains(" 0")) match.value.replace(" ", "") else match.value
    }

    private fun time(match: MatchResult): String? {
        val (before, hourText, minuteText, after) = match.destructured
        val hour = hourText.toInt()
        val minute = minuteText.toInt()
        if (hour > 24 || minute > 59) return null
        val (ending, noun) = when (before.trim()) {
            "о", "об" -> "ій" to "годи́ні"
            "до", "від", "з", "із", "після", "близько" -> "ої" to "годи́ни"
            "на", "за", "через" -> "у" to "годи́ну"
            else -> "а" to "годи́на"
        }
        val minutes = when {
            minute == 0 -> if (after.isEmpty()) " $noun" else ""
            minute < 10 -> " нуль ${cardinal(minute.toLong())}"
            else -> " ${cardinal(minute.toLong())}"
        }
        return before + (if (hour == 0) "нульов$ending" else ordinal(hour, ending)) + minutes + after
    }

    private fun number(digits: String, next: String): String {
        val value = digits.toLongOrNull()
        // Phone numbers and codes are dictated digit by digit.
        if (value == null || digits.length > 6 && !digits.endsWith("000") || digits.length > 1 && digits[0] == '0') {
            return digits.map { cardinal(it.digitToInt().toLong()) }.joinToString(" ") + next
        }
        return cardinal(value, FEMININE.containsMatchIn(next)) + next
    }

    private fun cardinal(value: Long, feminine: Boolean = false): String {
        if (value == 0L) return "нуль"
        if (value >= 1_000_000_000) return value.toString().map { cardinal(it.digitToInt().toLong()) }.joinToString(" ")
        val parts = mutableListOf<String>()
        fun scale(count: Long, one: String, few: String, many: String, feminineScale: Boolean) {
            if (count == 0L) return
            if (count > 1) parts += cardinal(count, feminineScale)
            parts += when {
                count % 100 in 11..14 -> many
                count % 10 == 1L -> one
                count % 10 in 2..4 -> few
                else -> many
            }
        }
        scale(value / 1_000_000, "мільйо́н", "мільйо́ни", "мільйо́нів", false)
        scale(value / 1000 % 1000, "ти́сяча", "ти́сячі", "ти́сяч", true)
        val rest = (value % 1000).toInt()
        if (rest >= 100) parts += HUNDREDS[rest / 100 - 1]
        val small = rest % 100
        if (small >= 20) parts += TENS[small / 10 - 2]
        val last = if (small >= 20) small % 10 else small
        when {
            last == 1 && feminine -> parts += "одна́"
            last == 2 && feminine -> parts += "дві"
            last > 0 -> parts += UNITS[last - 1]
        }
        return parts.joinToString(" ")
    }

    /** [ending] is that of a hard adjective: "а", "ої", "ій", "у", "ого". */
    private fun ordinal(value: Int, ending: String): String {
        val small = value % 100
        val last = if (small in 1..20) small else small % 10
        if (last > 0) {
            val soft = when (ending) { "а" -> "я"; "у" -> "ю"; "ої" -> "ьої"; "ого" -> "ього"; else -> ending }
            val word = ORDINALS[last - 1] + if (last == 3) soft else ending
            val head = value - last
            return if (head == 0) word else "${cardinal(head.toLong())} $word"
        }
        if (small > 0) {
            val head = value - small
            return (if (head > 0) cardinal(head.toLong()) + " " else "") + ORDINAL_TENS[small / 10 - 3] + ending
        }
        // Round years: "двотисячного".
        return if (value == 2000) "двоти́сячн$ending" else cardinal(value.toLong())
    }

    private companion object {
        const val ACUTE = '\u0301'
        const val VOWELS = "аеєиіїоуюя"
        val WORD = Regex("[а-щьюяєіїґ$ACUTE]+(?:'[а-щьюяєіїґ$ACUTE]+)*")
        // "Мене́", but "у ме́не".
        val MOVING = "мене тебе себе його того цього кого чого всього тому цьому".split(" ").toSet()
        val AFTER = Regex("(?:^|[^а-яєіїґ'])(?:без|біля|в|у|від|для|до|з|із|за|крім|на|над|перед|під|після|по|при|про|серед|через) $")
        val TIME = Regex("((?<![а-яєіїґ'])(?:об|о|до|від|із|з|після|близько|на|за|через) )?(?<![\\d:.,])(\\d{1,2}):(\\d{2})(?![\\d:])( годин[а-яі]*)?")
        val DAY = Regex("(?<![\\d:.,])(\\d{1,2})( (?:січня|лютого|березня|квітня|травня|червня|липня|серпня|вересня|жовтня|листопада|грудня))")
        val YEAR = Regex("(?<![\\d:.,])([12]\\d{3})( року)")
        val MONEY = Regex("([$€£₴]) ?(\\d+(?:[.,]\\d+)?)")
        val DECIMAL = Regex("(?<![\\d.,])(\\d+)[.,](\\d{1,2})(?![\\d.,]\\d|\\d)")
        val NUMBER = Regex("(\\d+)( [а-яєіїґ']+)?")
        val FEMININE = Regex("^ (?:годин|хвилин|секунд|гривн|тисяч|людин|кімнат|особ|таблет|доб|сторін|копій|ніч|ночі|дитин|пляш|ложк|краплі|порці|зупин)")
        val UNITS = ("оди́н два три чоти́ри п'ять шість сім ві́сім де́в'ять де́сять одина́дцять двана́дцять трина́дцять чотирна́дцять " +
            "п'ятна́дцять шістна́дцять сімна́дцять вісімна́дцять дев'ятна́дцять").split(" ")
        val TENS = "два́дцять три́дцять со́рок п'ятдеся́т шістдеся́т сімдеся́т вісімдеся́т дев'яно́сто".split(" ")
        val HUNDREDS = "сто дві́сті три́ста чоти́риста п'ятсо́т шістсо́т сімсо́т вісімсо́т дев'ятсо́т".split(" ")
        val ORDINALS = ("пе́рш дру́г тре́т четве́рт п'я́т шо́ст сьо́м во́сьм дев'я́т деся́т одина́дцят двана́дцят трина́дцят чотирна́дцят " +
            "п'ятна́дцят шістна́дцят сімна́дцят вісімна́дцят дев'ятна́дцят двадця́т").split(" ")
        val ORDINAL_TENS = "тридця́т сороко́в п'ятдеся́т шістдеся́т сімдеся́т вісімдеся́т дев'яно́ст".split(" ")
        val SIGNS = listOf("%" to "відсо́тків", "€" to "є́вро", "$" to "до́ларів", "£" to "фу́нтів", "₴" to "гри́вень", "№" to "но́мер", "&" to "і", "+" to "плюс", "°" to "гра́дусів")
        val LATIN = listOf(
            "sch" to "ш", "sh" to "ш", "ch" to "ч", "zh" to "ж", "th" to "т", "ph" to "ф", "ck" to "к", "kh" to "х", "ee" to "і", "oo" to "у", "qu" to "кв",
            "a" to "а", "b" to "б", "c" to "к", "d" to "д", "e" to "е", "f" to "ф", "g" to "г", "h" to "г", "i" to "і", "j" to "дж", "k" to "к", "l" to "л",
            "m" to "м", "n" to "н", "o" to "о", "p" to "п", "q" to "к", "r" to "р", "s" to "с", "t" to "т", "u" to "у", "v" to "в", "w" to "в", "x" to "кс",
            "y" to "и", "z" to "з", "ы" to "и", "э" to "е", "ё" to "йо", "ъ" to "'",
        )
    }
}
