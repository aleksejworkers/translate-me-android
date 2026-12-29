package app.translateme.pipeline

import app.translateme.engine.AsrEvent
import app.translateme.engine.RecognitionSession

/**
 * Collects the text of one spoken turn and decides when it is over. The end-of-turn event of tinyasr is only a hint:
 * on short questions it often stays below 0.5, so a longer pause ends the turn as well.
 */
class Listening(private val session: RecognitionSession) {
    private var committed = ""
    private var partial = ""
    private var letters = ""
    private var samples = 0L
    private var changedAt = 0L
    private var sentenceEnded = false

    val text get() = listOf(committed, partial).filter(String::isNotBlank).joinToString(" ")

    /** Returns true when the turn is over. */
    fun push(pcm: FloatArray): Boolean {
        samples += pcm.size
        accept(session.push(pcm))
        val pause = samples - changedAt
        return when {
            samples >= MAX_TURN -> true
            letters.isEmpty() -> samples >= NO_SPEECH
            sentenceEnded -> pause >= PAUSE_AFTER_SENTENCE
            else -> pause >= PAUSE
        }
    }

    fun finish(): String {
        accept(session.finish())
        return text
    }

    private fun accept(events: List<AsrEvent>) {
        for (event in events) when (event) {
            is AsrEvent.Commit -> {
                committed = "$committed ${event.text}".trim()
                partial = ""
            }
            is AsrEvent.Partial -> partial = event.text
            is AsrEvent.EndOfUtterance -> sentenceEnded = event.probability > 0.5f
        }
        // The recognizer keeps changing punctuation in silence; only new words mean that the person is speaking.
        val now = text.filter(Char::isLetterOrDigit).lowercase()
        if (now != letters) {
            letters = now
            changedAt = samples
            if (events.none { it is AsrEvent.EndOfUtterance }) sentenceEnded = false
        }
    }

    private companion object {
        const val RATE = 16_000L
        const val PAUSE_AFTER_SENTENCE = RATE * 12 / 10
        const val PAUSE = RATE * 25 / 10
        const val NO_SPEECH = RATE * 10
        const val MAX_TURN = RATE * 60
    }
}
