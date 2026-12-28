package app.translateme.log

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** File log with rotation. Never pass recognized or translated text here: conversations are private. */
class AppLog(private val dir: File, private val maxBytes: Long = 1_000_000, private val maxFiles: Int = 5) {
    private val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val current get() = File(dir, "app.log")

    @Synchronized
    fun write(tag: String, message: String, error: Throwable? = null) {
        // Losing a log line must never break the app itself.
        runCatching {
            dir.mkdirs()
            if (current.length() > maxBytes) rotate()
            val details = error?.let { "\n" + it.stackTraceToString() }.orEmpty()
            current.appendText("${LocalDateTime.now().format(time)} $tag: $message$details\n")
        }
    }

    /** Everything in one string, oldest first. */
    @Synchronized
    fun readAll(): String =
        ((maxFiles - 1 downTo 1).map(::old) + current).filter(File::isFile).joinToString("") { it.readText() }

    private fun old(i: Int) = File(dir, "app.$i.log")

    private fun rotate() {
        old(maxFiles - 1).delete()
        for (i in maxFiles - 2 downTo 1) old(i).renameTo(old(i + 1))
        current.renameTo(old(1))
    }
}
