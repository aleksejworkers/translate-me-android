package app.translateme.pipeline

import app.translateme.engine.Language
import app.translateme.engine.Translator

/** Typed text does not need a direction switch: the two languages differ in letters, or at least in common words. */
fun languageOf(text: String, me: Language, peer: Language, fallback: Language): Language {
    val cyrillic = text.count { it in '\u0400'..'\u04FF' }
    val latin = text.count { it.isLetter() && it < '\u0250' }
    if (cyrillic == latin) return fallback
    val possible = listOf(me, peer).filter { (it in CYRILLIC) == (cyrillic > latin) }
    return when (possible.size) {
        0 -> fallback
        1 -> possible.single()
        // The owner types more often, so their language wins when nothing speaks for either.
        else -> if (signsOf(peer, text) > signsOf(me, text)) peer else me
    }
}

private val CYRILLIC = setOf(Language.RU, Language.UK)

private val letters = mapOf(Language.DE to "äöüß", Language.PL to "ąćęłńóśźż", Language.RU to "ыэъё", Language.UK to "іїєґ")

private val commonWords = mapOf(
    Language.EN to "the a an is are am was i you he she we they my your it this that to of in on at and or not no yes do does have has can could would will what when where who how much please hello hi thank thanks good for with need want",
    Language.DE to "der die das ein eine einen ist sind bin war ich sie er wir ihr mein meine es zu von in im an am und oder nicht nein ja haben habe hat kann können was wann wo wer wie viel bitte hallo danke guten gut für mit auf brauche will",
    Language.PL to "to jest są jestem był ja ty pan pani my mój moja w na z do od i lub nie tak mam ma czy można mogę co kiedy gdzie kto jak ile proszę dziękuję cześć dzień dobry dla potrzebuję chcę się",
    Language.RU to "что как и мы вы когда почему кто который спасибо пожалуйста здравствуйте привет хорошо да нет или если меня сейчас нужно можно очень только сколько где",
    Language.UK to "що як це та й ми ви ти коли чому хто котра година години дякую ласка добрий добре треба був гаразд так немає перекладач",
).mapValues { (_, words) -> words.split(" ").toSet() }

/** How many words can only, or most likely, be in [language]. */
private fun signsOf(language: Language, text: String): Int =
    text.lowercase().split(Regex("[^\\p{L}]+")).count { word -> word in commonWords.getValue(language) || word.any { it in letters[language].orEmpty() } }

private val askingTheTime = Regex("сколько(\\s+сейчас)?\\s+врем(ени|я)(?=\\s*([?.!,]|$))", RegexOption.IGNORE_CASE)

private val askingTheTimeInUkrainian = Regex("скільки(\\s+зараз)?\\s+часу(?=\\s*([?.!,]|$))", RegexOption.IGNORE_CASE)

/** "Сколько времени?" became "How long?". Questions that go on, like "сколько времени это займёт", are translated well. */
fun clearQuestion(text: String, language: Language): String =
    when (language) {
        Language.RU -> askingTheTimeWrongly.getValue(language).replace(askingTheTime.replace(text) { it.value.first() like "который час" }) { it.value.first() like "который" }
        Language.UK -> askingTheTimeWrongly.getValue(language).replace(askingTheTimeInUkrainian.replace(text) { it.value.first() like "котра година" }) { it.value.first() like "котра" }
        else -> text
    }

private val askingTheTimeWrongly = mapOf(
    // People say it both ways, the models only know the first one.
    Language.UK to Regex("яка(?=(\\s+зараз)?\\s+година(?!\\p{L}))", RegexOption.IGNORE_CASE),
    Language.RU to Regex("какой(?=(\\s+сейчас)?\\s+час(?!\\p{L}))", RegexOption.IGNORE_CASE),
)

private val timeQuestion = Regex(
    "котор(ый|ом)( сейчас)? час|сколько (сейчас )?врем|какой( сейчас)? час|во сколько|(котра|яка|котрій)( зараз)? годин|скільки (зараз )?часу" +
        "|what time|wie ?viel uhr|wie spät|która( jest| teraz)? godzin|o której",
    RegexOption.IGNORE_CASE,
)
private val fourDigits = Regex("\\D*([01]\\d|2[0-3])\\s?([0-5]\\d)\\D*")

/** "Ноль ноль двадцать" is recognized as 0020. It is a time only if the other side has just asked for it: it may be a code as well. */
fun clockAnswer(text: String, question: String?): String {
    if (question == null || !timeQuestion.containsMatchIn(question)) return text
    val (hour, minute) = fourDigits.matchEntire(text)?.destructured ?: return text
    return text.replace(Regex("\\d{2}\\s?\\d{2}"), "${hour.toInt()}:$minute")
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
