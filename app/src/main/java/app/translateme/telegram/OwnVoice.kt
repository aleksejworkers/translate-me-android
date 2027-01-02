package app.translateme.telegram

import app.translateme.engine.Pcm
import kotlin.math.sqrt

/**
 * Finds the app's own voice in the sound of a call. When the other phone is within earshot, or does not suppress echo, the
 * translation comes back, and the recognizer turns it into words that nobody said: a Ukrainian "А скільки буде 2500…" was heard as
 * the Russian "Это будет 2500…".
 *
 * Everything said during the translation is kept unless the loudness of the two sounds rises and falls together.
 */
class OwnVoice {
    /** [first] is the number of a chunk; [end] is set when the sound stops. */
    private class Played(val kind: Kind, val first: Int, val shape: Shape) {
        var end = -1
    }

    /** An echo of one way says nothing about the other. */
    enum class Kind { ALOUD, INTO_CALL }

    /** Loudness of the sound and of its high part, 50 times a second. */
    private class Shape(val low: FloatArray, val high: FloatArray)

    private val shapes = ArrayDeque<Shape>()
    private var count = 0
    private val played = ArrayDeque<Played>()
    private val dropped = ArrayDeque<IntRange>()
    private val delay = mutableMapOf<Kind, Int>()

    /** Chunks left out so far, for the log. */
    var droppedChunks = 0
        private set

    /** Every chunk of the call, as it arrives: [CHUNK] samples at 16 kHz. Returns its number. */
    @Synchronized
    fun heard(chunk: FloatArray): Int {
        shapes += shape(chunk)
        if (shapes.size > MEMORY) shapes.removeFirst()
        return count++
    }

    suspend fun playing(kind: Kind, pcm: Pcm, play: suspend () -> Unit) {
        val now = synchronized(this) { Played(kind, count, shape(pcm.resampled(RATE).samples)).also { played += it } }
        try {
            play()
        } finally {
            synchronized(this) { now.end = count }
        }
    }

    /** Asked when a chunk is about to be recognized, which never happens while the app speaks. */
    @Synchronized
    fun isEcho(number: Int): Boolean {
        while (played.firstOrNull()?.let { it.end >= 0 } == true) judge(played.removeFirst())
        while (dropped.firstOrNull()?.let { it.last < number } == true) dropped.removeFirst()
        return dropped.any { number in it }.also { if (it) droppedChunks++ }
    }

    private fun judge(sound: Played) {
        val start = sound.first - (count - shapes.size)
        if (start >= 0) {
            val heard = shapes.drop(start).let { parts -> Shape(join(parts) { it.low }, join(parts) { it.high }) }
            val (lag, likeness) = (0..MAX_LAG).map { it to likeness(sound.shape, heard, it) }.maxBy { it.second }
            when {
                likeness > SAME -> delay[sound.kind] = lag
                // Long enough to be sure: the other phone has moved away or is muted.
                likeness > -1f && likeness < DIFFERENT && sound.shape.low.size > SURE -> delay.remove(sound.kind)
            }
        }
        // A short phrase proves nothing by itself, but follows what was found before.
        val lag = delay[sound.kind] ?: return
        dropped += sound.first + lag / FRAMES..sound.end + lag / FRAMES + TAIL
    }

    /** How much the two shapes agree, -1 when they overlap too little to tell. */
    private fun likeness(a: Shape, b: Shape, lag: Int): Float {
        val n = minOf(a.low.size, b.low.size - lag)
        if (n < ENOUGH) return -1f
        // The shorter the overlap, the more alike two sounds may be by chance.
        return (correlation(a.low, b.low, lag, n) + correlation(a.high, b.high, lag, n)) / 2 - CHANCE / n
    }

    private fun correlation(a: FloatArray, b: FloatArray, lag: Int, n: Int): Float {
        var (meanA, meanB) = 0f to 0f
        for (i in 0 until n) { meanA += a[i] / n; meanB += b[i + lag] / n }
        var (ab, aa, bb) = Triple(0f, 1e-12f, 1e-12f)
        for (i in 0 until n) {
            val (x, y) = a[i] - meanA to b[i + lag] - meanB
            ab += x * y; aa += x * x; bb += y * y
        }
        return ab / (sqrt(aa) * sqrt(bb))
    }

    private fun shape(pcm: FloatArray): Shape {
        val size = CHUNK / FRAMES
        val n = pcm.size / size
        fun loudness(value: (Int) -> Float) = FloatArray(n) { frame ->
            var sum = 0f
            for (i in frame * size until (frame + 1) * size) value(i).let { sum += it * it }
            sqrt(sum / size)
        }
        return Shape(loudness { pcm[it] }, loudness { if (it == 0) 0f else pcm[it] - pcm[it - 1] })
    }

    private inline fun join(parts: List<Shape>, part: (Shape) -> FloatArray) = parts.flatMap { part(it).asList() }.toFloatArray()

    companion object {
        private const val RATE = 16_000
        const val CHUNK = RATE / 10

        /** Parts of a chunk. */
        private const val FRAMES = 5
        private const val MEMORY = 600
        private const val MAX_LAG = 120
        private const val ENOUGH = 60
        private const val SURE = 150
        private const val TAIL = 5

        // Simulated with a room, a narrow phone line and noise: found about 8 of 10 echoes from two seconds on, and no echo in 600 samples of other speech.
        private const val SAME = 0.47f
        private const val DIFFERENT = 0.35f
        private const val CHANCE = 12f
    }
}
