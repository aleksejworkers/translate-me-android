package app.translateme.pipeline

import app.translateme.engine.Language
import app.translateme.engine.Translator

/** The small models translate phrases well but stumble over the shortest replies: "I see" became a word that does not exist. */
class ReadyPhrases(private val model: Translator, private val from: Language, private val to: Language) : Translator {
    private val phrases = ready[from to to].orEmpty()

    override fun translate(text: String): String {
        val parts = sentencesOf(text)
        if (parts.none { phrases.ready(it) != null || clearMoney(it) != it }) return model.translate(text)
        return parts.joinToString(" ") { phrases.ready(it) ?: model.translate(clearMoney(it)) }
    }

    /** The model takes "гривень" for dollars and "З вас 300" for "300 of you". */
    private fun clearMoney(sentence: String): String =
        if (from != Language.UK) sentence else hryvnia.replace(if (isBill(sentence)) "Ви винні" + sentence.drop("З вас".length) else sentence, "грн")

    /** The model belongs to its owner. */
    override fun close() = Unit
}

internal val hryvnia = Regex("(?<!\\p{L})гривень(?!\\p{L})|₴", RegexOption.IGNORE_CASE)
private val bill = Regex("^з вас .*(?:грив|грн|₴|долар|євро|копій)", RegexOption.IGNORE_CASE)

/** "З вас 300 гривень" is a bill, not "out of you". */
internal fun isBill(sentence: String) = bill.containsMatchIn(sentence)

/** The translation of the whole [sentence] if it is one of the keys, which are lower-case words without punctuation. */
internal fun Map<String, String>.ready(sentence: String): String? {
    val words = sentence.trimEnd { !it.isLetter() }
    val phrase = this[words.lowercase().replace('’', '\'').split(between).joinToString(" ")] ?: return null
    return (if (sentence.first().isUpperCase()) phrase.replaceFirstChar(Char::uppercase) else phrase) + sentence.substring(words.length)
}

private val between = Regex("[\\s,]+")

private fun phrases(vararg lines: Pair<String, String>) =
    lines.flatMap { (keys, translation) -> keys.split("|").map { it to translation } }.toMap()

private val ready = mapOf(
    (Language.EN to Language.UK) to phrases(
        "sure" to "звісно", "you're welcome|you are welcome" to "будь ласка", "i see|got it" to "зрозуміло",
        "hello|hi" to "добрий день", "goodbye|bye|bye bye" to "до побачення", "what time is it" to "котра година",
        "hold on|hold on please|please hold on" to "зачекайте, будь ласка", "speaking" to "слухаю",
    ),
    (Language.EN to Language.DE) to phrases(
        "you're welcome|you are welcome" to "gern geschehen", "i see" to "verstehe", "got it" to "verstanden", "ok|okay" to "okay",
        "hello|hi" to "guten Tag", "excuse me" to "entschuldigung", "what time is it" to "wie spät ist es",
        "hold on|hold on please|please hold on" to "einen Moment, bitte", "speaking" to "am Apparat",
    ),
    (Language.EN to Language.PL) to phrases(
        "yes" to "tak", "no" to "nie", "thank you|thanks" to "dziękuję", "sure" to "oczywiście", "you're welcome|you are welcome" to "proszę bardzo",
        "i see|got it" to "rozumiem", "hello|hi" to "dzień dobry",
        "hold on|hold on please|please hold on" to "proszę chwilę poczekać", "speaking" to "przy telefonie",
    ),
    (Language.UK to Language.EN) to phrases(
        "нема за що|немає за що" to "you're welcome", "котра година|котра зараз година" to "what time is it", "алло|слухаю|слухаю вас" to "hello",
        "привіт|добрий день|здрастуйте|вітаю" to "hello", "до побачення|на все добре|усього доброго" to "goodbye",
        "перепрошую|вибачте|пробачте" to "excuse me", "зрозуміло|зрозумів|зрозуміла" to "I see", "не зрозумів|не зрозуміла|не розумію" to "I don't understand",
    ),
    (Language.DE to Language.EN) to phrases(
        "ja gerne|ja gern" to "yes, please", "auf wiederhören|auf wiedersehen|tschüss" to "goodbye", "genau" to "exactly", "bitte" to "please",
    ),
    (Language.PL to Language.EN) to phrases(
        "tak" to "yes", "nie" to "no", "proszę" to "please", "słucham" to "hello", "nie ma za co" to "you're welcome",
    ),
)
