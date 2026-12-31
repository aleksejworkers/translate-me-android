package app.translateme.pipeline

import app.translateme.engine.Language
import app.translateme.engine.Translator

/** There are no direct models between Russian and German, Polish or Ukrainian, so the text goes through English. */
class Pivot(private val toEnglish: Translator, private val fromEnglish: Translator) : Translator {
    // Digits survive the second model better than words, just as they do the first one.
    override fun translate(text: String): String = fromEnglish.translate(digitsFirst(toEnglish.translate(text), Language.EN))

    /** The two models are shared and closed by their owner. */
    override fun close() = Unit
}
