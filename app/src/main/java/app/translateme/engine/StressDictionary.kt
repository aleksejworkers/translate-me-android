package app.translateme.engine

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import java.nio.channels.FileChannel

/**
 * Which vowel of a word is stressed. The file is made by scripts/build-stress.py: sorted 8-byte records,
 * the upper 56 bits of the FNV-1a hash of the word and the number of the vowel, counted from 1.
 */
class StressDictionary(private val records: LongBuffer) {
    fun vowel(word: String): Int? {
        val wanted = hash(word) and COUNT.inv()
        var low = 0
        var high = records.limit() - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val record = records.get(middle)
            val order = java.lang.Long.compareUnsigned(record and COUNT.inv(), wanted)
            when {
                order < 0 -> low = middle + 1
                order > 0 -> high = middle - 1
                else -> return (record and COUNT).toInt()
            }
        }
        return null
    }

    companion object {
        private const val COUNT = 0xFFL

        fun open(file: File): StressDictionary = FileChannel.open(file.toPath()).use {
            val bytes: ByteBuffer = it.map(FileChannel.MapMode.READ_ONLY, 0, it.size())
            StressDictionary(bytes.order(ByteOrder.LITTLE_ENDIAN).asLongBuffer())
        }

        internal fun hash(word: String): Long {
            var hash = -0x340d631b7bdddcdbL
            for (byte in word.toByteArray()) hash = (hash xor (byte.toLong() and 0xFF)) * 0x100000001b3L
            return hash
        }
    }
}
