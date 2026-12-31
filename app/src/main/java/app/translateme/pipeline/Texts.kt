package app.translateme.pipeline

import app.translateme.engine.Language
import app.translateme.engine.Translator

/** Typed text does not need a direction switch: Russian and [peer] differ in letters, or at least in common words. */
fun languageOf(text: String, peer: Language, fallback: Language): Language {
    val cyrillic = text.count { it in '\u0400'..'\u04FF' }
    val latin = text.count { it.isLetter() && it < '\u0250' }
    return when {
        cyrillic == latin -> fallback
        cyrillic > latin -> if (peer == Language.UK && looksUkrainian(text)) Language.UK else Language.RU
        else -> peer
    }
}

private val ukrainianLetters = "іїєґ".toSet()
private val russianLetters = "ыэъё".toSet()
private val ukrainianWords = "що як це та й ми ви ти коли чому хто котра година години дякую ласка добрий добре треба був гаразд так немає перекладач".split(" ").toSet()
private val russianWords = "что как и мы вы когда почему кто который спасибо пожалуйста здравствуйте привет хорошо да нет или если меня сейчас нужно можно очень только сколько где".split(" ").toSet()

/** The owner writes Russian, so it wins when nothing speaks for either. */
private fun looksUkrainian(text: String): Boolean {
    val lower = text.lowercase()
    val letters = lower.count { it in ukrainianLetters } - lower.count { it in russianLetters }
    if (letters != 0) return letters > 0
    val words = lower.split(Regex("[^\\p{L}]+"))
    return words.count { it in ukrainianWords } > words.count { it in russianWords }
}

private val askingTheTime = Regex("сколько(\\s+сейчас)?\\s+врем(ени|я)(?=\\s*([?.!,]|$))", RegexOption.IGNORE_CASE)

private val askingTheTimeInUkrainian = Regex("скільки(\\s+зараз)?\\s+часу(?=\\s*([?.!,]|$))", RegexOption.IGNORE_CASE)

/** "Сколько времени?" became "How long?". Questions that go on, like "сколько времени это займёт", are translated well. */
fun clearQuestion(text: String, language: Language): String =
    when (language) {
        Language.RU -> askingTheTime.replace(text) { it.value.first() like "который час" }
        Language.UK -> askingTheTimeInUkrainian.replace(text) { it.value.first() like "котра година" }
        else -> text
    }

private infix fun Char.like(phrase: String) = if (isUpperCase()) phrase.replaceFirstChar(Char::uppercase) else phrase

/** Keeps the line structure: lists and letters would otherwise melt into one paragraph. */
fun Translator.translateLines(text: String): String =
    text.lines().joinToString("\n") { if (it.isBlank()) "" else translate(it.trim()).withoutExtraDash(it.trim()) }

/** The models learned from film subtitles and sometimes begin a reply with a dash. */
private fun String.withoutExtraDash(source: String): String =
    if (source.first() in DASHES) this else trimStart { it in DASHES || it == ' ' }.ifEmpty { this }

private const val DASHES = "-–—"

private val sentenceEnd = Regex("(?<=[.!?…])\\s+|\\n+")

/** Speaking by sentences starts the voice sooner and lets it stop between them. */
fun sentences(text: String): List<String> =
    text.split(sentenceEnd).map(String::trim).filter { part -> part.any(Char::isLetterOrDigit) }
