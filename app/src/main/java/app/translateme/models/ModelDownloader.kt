package app.translateme.models

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** Body of a response; [resumed] is true when the server honoured the requested offset. */
class Download(val body: InputStream, val resumed: Boolean)

class NotEnoughSpaceException(val missingBytes: Long) : IOException("not enough space: $missingBytes bytes missing")

class ChecksumException(path: String) : IOException("checksum mismatch: $path")

/** Downloads, verifies and unpacks models into [root]. Blocking: call it from an IO thread. */
class ModelDownloader(
    private val root: File,
    private val files: List<ModelFile>,
    private val open: (url: String, offset: Long) -> Download = ::openHttp,
    private val freeSpace: () -> Long = { root.usableSpace },
) {
    val totalBytes: Long = files.sumOf { it.size }

    fun missingBytes(): Long = files.filterNot(::isInstalled).sumOf { it.size }

    fun file(path: String) = File(root, path)

    fun isReady(): Boolean = files.all(::isInstalled)

    /** Continues where a previous attempt stopped. [onProgress] receives downloaded bytes out of [totalBytes]. */
    fun install(onProgress: (Long) -> Unit) {
        root.mkdirs()
        val pending = files.filterNot(::isInstalled)
        // Unpacked models take up to about twice the size of the archive, which is on disk at the same time.
        val missing = pending.sumOf { it.size } * 3 - freeSpace()
        if (pending.isNotEmpty() && missing > 0) throw NotEnoughSpaceException(missing)

        var done = files.filter(::isInstalled).sumOf { it.size }
        onProgress(done)
        for (file in pending) {
            val part = partFile(file)
            fetch(file, part) { onProgress(done + it) }
            if (part.length() != file.size || sha256(part) != file.sha256) {
                part.delete()
                throw ChecksumException(file.path)
            }
            unpack(file, part)
            part.delete()
            done += file.size
            onProgress(done)
        }
    }

    private fun isInstalled(file: ModelFile) = marker(file).let { it.isFile && it.readText() == file.sha256 }

    private fun safeName(file: ModelFile) = file.path.replace('/', '_')

    private fun marker(file: ModelFile) = File(root, ".${safeName(file)}.ok")

    private fun partFile(file: ModelFile) = File(root, ".${safeName(file)}.part")

    private fun fetch(file: ModelFile, part: File, onProgress: (Long) -> Unit) {
        if (part.length() > file.size) part.delete()
        val offset = part.length()
        if (offset == file.size) return
        val download = open(file.url, offset)
        download.body.use { input ->
            val append = download.resumed && offset > 0
            var written = if (append) offset else 0L
            java.io.FileOutputStream(part, append).use { output ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    written += n
                    if (written > file.size) throw ChecksumException(file.path).also { output.close(); part.delete() }
                    output.write(buffer, 0, n)
                    onProgress(written)
                }
            }
        }
        if (part.length() < file.size) throw IOException("connection lost: ${file.path}")
    }

    private fun unpack(file: ModelFile, archive: File) {
        val target = File(root, file.path)
        val temp = File(root, ".${safeName(file)}.tmp")
        temp.deleteRecursively()
        archive.inputStream().buffered(BUFFER).use { input ->
            when (file.unpack) {
                Unpack.GZ -> GZIPInputStream(input, BUFFER).use { gz -> temp.outputStream().use { gz.copyTo(it, BUFFER) } }
                Unpack.TAR_BZ2 -> untar(BZip2CompressorInputStream(input), temp)
            }
        }
        target.deleteRecursively()
        target.parentFile?.mkdirs()
        if (!temp.renameTo(target)) throw IOException("cannot move ${file.path}")
        // Written last: its presence means that the model is complete.
        marker(file).writeText(file.sha256)
    }

    /** Drops the archive's single top directory. */
    private fun untar(input: InputStream, dir: File) {
        dir.mkdirs()
        val base = dir.canonicalPath + File.separator
        TarArchiveInputStream(input).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val name = entry.name.removePrefix("./").substringAfter('/', "")
                if (name.isEmpty()) continue
                val out = File(dir, name)
                if (!(out.canonicalPath + File.separator).startsWith(base)) throw IOException("unsafe path in archive: ${entry.name}")
                when {
                    entry.isDirectory -> out.mkdirs()
                    entry.isFile -> {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { tar.copyTo(it, BUFFER) }
                    }
                }
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}

private fun openHttp(url: String, offset: Long): Download {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 30_000
    // Otherwise the platform asks for gzip on its own and the byte counts no longer match.
    connection.setRequestProperty("Accept-Encoding", "identity")
    if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
    val code = connection.responseCode
    if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
        connection.disconnect()
        throw IOException("HTTP $code")
    }
    return Download(connection.inputStream, resumed = code == HttpURLConnection.HTTP_PARTIAL)
}
