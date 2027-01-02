package app.translateme

import app.translateme.engine.Pcm
import app.translateme.telegram.OwnVoice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin
import kotlin.random.Random

class OwnVoiceTest {
    private var call = OwnVoice()

    /** Vowels and hisses of random length and loudness, as speech looks to the filter. */
    private fun speech(seconds: Int, seed: Int): FloatArray {
        val random = Random(seed)
        val sound = FloatArray(seconds * 16_000)
        var i = 0
        while (i < sound.size) {
            val (low, high) = random.nextFloat() * 0.3f to random.nextFloat() * random.nextFloat() * 0.3f
            repeat(random.nextInt(800, 3_000)) { if (i < sound.size) { sound[i] = low * sin(i * 0.08f) + high * (random.nextFloat() * 2 - 1); i++ } }
        }
        return sound
    }

    private fun hear(sound: FloatArray) = sound.toList().chunked(OwnVoice.CHUNK).map { call.heard(it.toFloatArray()) }

    /** Plays [own] while [line] comes from the call, then lists which chunks reach the recognizer. */
    private fun talk(own: FloatArray, line: FloatArray, kind: OwnVoice.Kind = OwnVoice.Kind.ALOUD): List<Boolean> = runBlocking {
        val numbers = mutableListOf<Int>()
        call.playing(kind, Pcm(own, 16_000)) { numbers += hear(line.copyOf(own.size)) }
        // As in a call: what has gathered is recognized at once, the rest as it comes.
        val kept = numbers.map { !call.isEcho(it) }
        kept + line.copyOfRange(own.size, line.size).toList().chunked(OwnVoice.CHUNK).map { !call.isEcho(call.heard(it.toFloatArray())) }
    }

    private fun echo(own: FloatArray, delay: Int, size: Int) = FloatArray(size) { i -> 0.1f * (own.getOrElse(i - delay) { 0f } + 0.3f * own.getOrElse(i - delay - 900) { 0f }) }

    @Test fun `the echo of a translation is left out and the answer after it is kept`() {
        val own = speech(4, 1)
        val answer = speech(3, 2)
        val line = echo(own, 8_000, 9 * 16_000).also { answer.copyInto(it, 6 * 16_000) }
        val kept = talk(own, line)
        assertTrue(kept.subList(5, 45).none { it })
        assertTrue(kept.subList(60, 90).all { it })
        assertEquals(kept.count { !it }, call.droppedChunks)
    }

    @Test fun `words of the other person during the translation are kept`() {
        val mistaken = (10..60).filter { seed ->
            call = OwnVoice()
            talk(speech(4, seed), speech(6, seed + 100)).any { !it }
        }
        assertEquals(emptyList<Int>(), mistaken)
    }

    @Test fun `short phrases follow what a longer one has shown`() {
        // At first there is nothing to go by.
        val short = speech(1, 5)
        assertTrue(talk(short, echo(short, 8_000, 32_000)).all { it })
        val long = speech(4, 6)
        talk(long, echo(long, 8_000, 6 * 16_000))
        assertTrue(talk(short, echo(short, 8_000, 32_000)).subList(5, 15).none { it })
        hear(FloatArray(16_000)) // a pause
        // What goes into the call is another way with an echo of its own.
        assertTrue(talk(short, echo(short, 8_000, 48_000), OwnVoice.Kind.INTO_CALL).all { it })
        // The other phone has moved away.
        talk(speech(4, 7), speech(6, 8))
        assertTrue(talk(short, speech(2, 9)).all { it })
    }
}
