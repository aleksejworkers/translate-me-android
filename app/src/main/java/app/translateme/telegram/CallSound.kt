package app.translateme.telegram

import app.translateme.call.toPcm16
import app.translateme.engine.Pcm
import kotlinx.coroutines.CompletableDeferred

/** Speech waiting to be sent, cut into frames of [frameSamples]; silence when there is nothing to say. */
class OutgoingSound(frameSamples: Int) {
    private class Phrase(val bytes: ByteArray) {
        var position = 0
        val sent = CompletableDeferred<Unit>()
    }

    private val size = frameSamples * 2
    private val silence = ByteArray(size)
    private val lock = Any()
    private var phrase: Phrase? = null
    private var closed = false

    /** Only one phrase at a time; cancelling stops it at once. */
    suspend fun say(pcm: Pcm) {
        val mine = Phrase(pcm.toPcm16())
        synchronized(lock) {
            if (closed || mine.bytes.isEmpty()) return
            phrase?.sent?.complete(Unit)
            phrase = mine
        }
        try {
            mine.sent.await()
        } finally {
            synchronized(lock) { if (phrase === mine) phrase = null }
        }
    }

    fun frame(): ByteArray = synchronized(lock) {
        val current = phrase ?: return silence
        val end = minOf(current.position + size, current.bytes.size)
        val frame = current.bytes.copyOfRange(current.position, end).copyOf(size)
        current.position = end
        if (end == current.bytes.size) {
            phrase = null
            current.sent.complete(Unit)
        }
        frame
    }

    fun close() = synchronized(lock) {
        closed = true
        phrase?.sent?.complete(Unit)
        phrase = null
    }
}

/** Collects 16-bit little-endian frames into chunks of [size] samples. */
class Chunks(private val size: Int, private val emit: (FloatArray) -> Unit) {
    private var chunk = FloatArray(size)
    private var filled = 0

    fun add(bytes: ByteArray) {
        for (i in 0 until bytes.size / 2) {
            chunk[filled++] = ((bytes[2 * i].toInt() and 0xFF) or (bytes[2 * i + 1].toInt() shl 8)) / 32768f
            if (filled == size) {
                emit(chunk)
                chunk = FloatArray(size)
                filled = 0
            }
        }
    }
}
