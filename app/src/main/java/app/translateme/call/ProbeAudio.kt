package app.translateme.call

import app.translateme.engine.Pcm
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** Shared by the app and the helper process. */
object ProbeProtocol {
    const val STAGE_LISTEN = 1
    const val STAGE_PLAY = 2
    const val STAGE_SPEAK = 3
    const val NO_CALL = "no-call"
    const val RATE = 16_000
}

/** Counts loud 20 ms frames. Line noise stays below [VOICE]; speech does not. */
class LevelMeter(private val frameSamples: Int) {
    var peak = 0; private set
    var frames = 0; private set
    var voicedFrames = 0; private set
    private var filled = 0
    private var framePeak = 0

    fun add(samples: ShortArray, count: Int) {
        for (i in 0 until count) {
            framePeak = maxOf(framePeak, abs(samples[i].toInt()))
            if (++filled == frameSamples) {
                peak = maxOf(peak, framePeak)
                if (framePeak > VOICE) voicedFrames++
                frames++
                filled = 0
                framePeak = 0
            }
        }
    }

    companion object {
        const val VOICE = 300
    }
}

data class Measurement(val name: String, val peak: Int, val voicedFrames: Int, val frames: Int, val note: String) {
    /** At least 0.4 s of sound, so that a click does not count as speech. */
    val heard get() = voicedFrames >= 20

    override fun toString() = "$name peak=$peak voiced=$voicedFrames/$frames" + if (note.isEmpty()) "" else " note=$note"
}

fun Pcm.toPcm16(): ByteArray {
    val out = ByteArray(samples.size * 2)
    samples.forEachIndexed { i, sample ->
        val value = (sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).roundToInt()
        out[2 * i] = value.toByte()
        out[2 * i + 1] = (value shr 8).toByte()
    }
    return out
}

/** [count] beeps of 0.4 s with 0.3 s pauses, then the speech. */
fun beepsThenSpeech(count: Int, speech: ByteArray, rate: Int): ByteArray {
    val beep = rate * 4 / 10
    val step = beep + rate * 3 / 10
    val tone = FloatArray(step * count) { i ->
        val pos = i % step
        if (pos < beep) (0.4 * sin(2 * PI * 800 * pos / rate)).toFloat() else 0f
    }
    return Pcm(tone, rate).toPcm16() + speech
}
