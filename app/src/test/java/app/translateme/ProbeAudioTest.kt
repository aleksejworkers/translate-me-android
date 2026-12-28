package app.translateme

import app.translateme.call.LevelMeter
import app.translateme.call.Measurement
import app.translateme.call.ProbeState
import app.translateme.call.beepsThenSpeech
import app.translateme.call.toPcm16
import app.translateme.engine.Pcm
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeAudioTest {
    @Test
    fun `meter counts loud frames across uneven portions`() {
        val meter = LevelMeter(320)
        val quiet = ShortArray(320) { 50 }
        val loud = ShortArray(320) { if (it == 0) Short.MIN_VALUE else 0 }
        for (part in (quiet + loud + quiet).toList().chunked(100)) meter.add(part.toShortArray(), part.size)
        assertEquals(3, meter.frames)
        assertEquals(1, meter.voicedFrames)
        assertEquals(32768, meter.peak)
    }

    @Test
    fun `pcm16 is little endian and clipped`() {
        assertArrayEquals(byteArrayOf(0, 0, -1, 127, 1, -128), Pcm(floatArrayOf(0f, 2f, -2f), 16_000).toPcm16())
    }

    @Test
    fun `beeps are separated by silence and followed by speech`() {
        val rate = 16_000
        val speech = byteArrayOf(1, 2, 3, 4)
        val pcm = beepsThenSpeech(2, speech, rate)
        assertEquals(2 * 2 * rate * 7 / 10 + speech.size, pcm.size)
        assertArrayEquals(speech, pcm.copyOfRange(pcm.size - 4, pcm.size))
        val pause = pcm.copyOfRange(2 * rate * 4 / 10, 2 * rate * 7 / 10)
        assertTrue(pause.all { it == 0.toByte() })
        assertTrue(pcm.take(2 * rate * 4 / 10).any { it != 0.toByte() })
    }

    @Test
    fun `a click is not speech and the sides are not mixed up`() {
        val click = Measurement("peer-direct", 9000, 2, 300, "")
        val voice = Measurement("you-mic", 9000, 100, 200, "")
        assertFalse(ProbeState(measurements = listOf(click, voice)).hearsPeer)
        assertTrue(ProbeState(measurements = listOf(click, voice)).hearsYou)
    }
}
