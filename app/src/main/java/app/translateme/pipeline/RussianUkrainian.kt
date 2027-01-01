package app.translateme.pipeline

import app.translateme.engine.Language
import app.translateme.engine.Translator

/** One direction of the [model] that translates between Russian and Ukrainian both ways without English in the middle. */
class RussianUkrainian(private val model: Translator, private val to: Language) : Translator {
    private val token = if (to == Language.UK) ">>ukr<<" else ">>rus<<"
    private val phrases = if (to == Language.UK) toUkrainian else toRussian

    /** The model needs the token at the start of every sentence. */
    override fun translate(text: String): String = sentencesOf(text).joinToString(" ") { known(it) ?: translated(it) }

    /** The model is shared and closed by its owner. */
    override fun close() = Unit

    private fun translated(sentence: String): String {
        if (to == Language.UK) return model.translate("$token ${polite(sentence)}")
        // The model turns "гривень" into dollars, and sometimes "гривен" into roubles, but leaves "грн" alone.
        val russian = moneyInWords(model.translate("$token ${hryvnia.replace(sentence, "грн")}"), to)
        return if (bill.containsMatchIn(sentence)) ofYou.replace(russian, "С вас") else russian
    }

    /** Alone, the shortest replies come out in the wrong language, and the model asks for the time word for word. */
    private fun known(sentence: String): String? {
        val words = sentence.trimEnd { !it.isLetter() }
        val phrase = phrases[words.lowercase()] ?: return null
        val end = sentence.substring(words.length)
        return (if (sentence.first().isUpperCase()) phrase.replaceFirstChar(Char::uppercase) else phrase) + end
    }

    /** The model greets strangers with a familiar "привіт". */
    private fun polite(sentence: String) =
        if (to == Language.UK) greeting.replace(sentence) { if (it.value.first().isUpperCase()) "Добрый день" else "добрый день" } else sentence

    private companion object {
        val greeting = Regex("(?<!\\p{L})здравствуй(?:те)?(?!\\p{L})", RegexOption.IGNORE_CASE)
        val hryvnia = Regex("(?<!\\p{L})гривень(?!\\p{L})|₴", RegexOption.IGNORE_CASE)

        /** "З вас 300 гривень" is a bill, not "out of you". */
        val bill = Regex("^з вас .*(?:грив|грн|₴|долар|євро|копій)", RegexOption.IGNORE_CASE)
        val ofYou = Regex("^(?:Из|С) (?:вас|них)(?!\\p{L})", RegexOption.IGNORE_CASE)
        val toUkrainian = mapOf(
            "да" to "так", "нет" to "ні", "не за что" to "нема за що",
            "который час" to "котра година", "который сейчас час" to "котра зараз година",
        )
        val toRussian = mapOf(
            "так" to "да", "ні" to "нет", "нема за що" to "не за что", "немає за що" to "не за что", "прошу" to "пожалуйста",
            "котра година" to "который час", "котра зараз година" to "который сейчас час",
        )
    }
}

// Not the ends of sentences: "ул. Шевченко", "вул. Шевченка", "500 грн. за ночь".
private val abbreviations = "ул вул д буд кв г м обл р им ім тел грн руб коп т п стр обл просп пр бул пер пров див см гр мин хв сек др ін".split(" ").toSet()
private val end = Regex("[.!?…]+[»\")]*\\s+")

/** The pieces together are the whole text, so nothing is lost. */
internal fun sentencesOf(text: String): List<String> {
    val parts = mutableListOf<String>()
    var start = 0
    for (match in end.findAll(text)) {
        val word = text.substring(start, match.range.first).takeLastWhile(Char::isLetter).lowercase()
        if (match.value.trimEnd() == "." && word in abbreviations) continue
        parts += text.substring(start, match.range.last + 1).trim()
        start = match.range.last + 1
    }
    return (parts + text.substring(start).trim()).filter(String::isNotEmpty)
}
