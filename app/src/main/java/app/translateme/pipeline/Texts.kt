package app.translateme.pipeline

import app.translateme.engine.Language
import app.translateme.engine.Translator

/** Russian uses other letters than [peer], so typed text does not need a direction switch. */
fun languageOf(text: String, peer: Language, fallback: Language): Language {
    val cyrillic = text.count { it in '\u0400'..'\u04FF' }
    val latin = text.count { it.isLetter() && it < '\u0250' }
    return when {
        cyrillic == latin -> fallback
        cyrillic > latin -> Language.RU
        else -> peer
    }
}

private val askingTheTime = Regex("сколько(\\s+сейчас)?\\s+врем(ени|я)(?=\\s*([?.!,]|$))", RegexOption.IGNORE_CASE)

/** "Сколько времени?" became "How long?". Questions that go on, like "сколько времени это займёт", are translated well. */
fun clearQuestion(text: String, language: Language): String =
    if (language != Language.RU) text
    else askingTheTime.replace(text) { if (it.value.first().isUpperCase()) "Который час" else "который час" }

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
