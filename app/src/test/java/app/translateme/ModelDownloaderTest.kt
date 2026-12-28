package app.translateme

import app.translateme.models.ChecksumException
import app.translateme.models.Download
import app.translateme.models.ModelDownloader
import app.translateme.models.ModelFile
import app.translateme.models.NotEnoughSpaceException
import app.translateme.models.Unpack
import app.translateme.models.parseManifest
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

class ModelDownloaderTest {
    @get:Rule val temp = TemporaryFolder()

    private val content = ByteArray(200_000) { (it * 31 % 251).toByte() }
    private val archive = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(content) } }.toByteArray()

    private fun entry(path: String, bytes: ByteArray, unpack: Unpack, sha: String = sha256(bytes)) =
        ModelFile(path, "https://example.com/$path", bytes.size.toLong(), sha, unpack)

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun downloader(file: ModelFile, space: Long = Long.MAX_VALUE / 2, open: (String, Long) -> Download) =
        ModelDownloader(temp.root, listOf(file), open) { space }

    private fun tar(name: String) = ByteArrayOutputStream().also { out ->
        TarArchiveOutputStream(BZip2CompressorOutputStream(out)).use { tar ->
            tar.putArchiveEntry(TarArchiveEntry(name, true).apply { size = 3 })
            tar.write("abc".toByteArray())
            tar.closeArchiveEntry()
        }
    }.toByteArray()

    @Test fun installsAndReportsProgress() {
        val progress = mutableListOf<Long>()
        val d = downloader(entry("asr/m.bin", archive, Unpack.GZ)) { _, _ -> Download(archive.inputStream(), false) }
        assertFalse(d.isReady())
        d.install(progress::add)
        assertTrue(d.isReady())
        assertTrue(File(temp.root, "asr/m.bin").readBytes().contentEquals(content))
        assertEquals(archive.size.toLong(), progress.last())
        assertFalse(temp.root.walk().any { it.name.endsWith(".part") || it.name.endsWith(".tmp") })
    }

    @Test fun resumesAfterLostConnection() {
        val half = archive.size / 2
        val offsets = mutableListOf<Long>()
        val d = downloader(entry("m", archive, Unpack.GZ)) { _, offset ->
            offsets += offset
            if (offset == 0L) Download(archive.copyOf(half).inputStream(), false)
            else Download(archive.copyOfRange(offset.toInt(), archive.size).inputStream(), true)
        }
        assertThrows(IOException::class.java) { d.install {} }
        assertFalse(d.isReady())
        d.install {}
        assertTrue(d.isReady())
        assertEquals(listOf(0L, half.toLong()), offsets)
    }

    @Test fun restartsWhenServerIgnoresRange() {
        val half = archive.copyOf(archive.size / 2)
        var first = true
        val d = downloader(entry("m", archive, Unpack.GZ)) { _, _ ->
            Download((if (first) half else archive).inputStream(), false).also { first = false }
        }
        assertThrows(IOException::class.java) { d.install {} }
        d.install {}
        assertTrue(File(temp.root, "m").readBytes().contentEquals(content))
    }

    @Test fun rejectsWrongChecksumAndForgetsTheFile() {
        val d = downloader(entry("m", archive, Unpack.GZ, sha = "0".repeat(64))) { _, _ -> Download(archive.inputStream(), false) }
        assertThrows(ChecksumException::class.java) { d.install {} }
        assertFalse(d.isReady())
        assertFalse(File(temp.root, "m").exists())
        assertFalse(temp.root.walk().any { it.name.endsWith(".part") })
    }

    @Test fun checksSpaceBeforeDownloading() {
        val d = downloader(entry("m", archive, Unpack.GZ), space = 10) { _, _ -> error("must not download") }
        assertThrows(NotEnoughSpaceException::class.java) { d.install {} }
    }

    @Test fun unpacksArchiveWithoutItsTopDirectory() {
        val bytes = tar("voice/data/x.txt")
        downloader(entry("tts/ru", bytes, Unpack.TAR_BZ2)) { _, _ -> Download(bytes.inputStream(), false) }.install {}
        assertEquals("abc", File(temp.root, "tts/ru/data/x.txt").readText())
    }

    @Test fun refusesToUnpackOutsideTheDirectory() {
        val bytes = tar("voice/../../../evil.txt")
        val d = downloader(entry("tts/ru", bytes, Unpack.TAR_BZ2)) { _, _ -> Download(bytes.inputStream(), false) }
        assertThrows(IOException::class.java) { d.install {} }
        assertFalse(d.isReady())
    }

    @Test fun shippedManifestIsValid() {
        val files = parseManifest(File("src/main/assets/models.json").readText())
        assertEquals(files.size, files.map { it.path }.toSet().size)
        files.forEach {
            assertTrue(it.url, it.url.startsWith("https://"))
            assertTrue(it.path, it.sha256.matches(Regex("[0-9a-f]{64}")) && it.size > 0)
        }
    }
}
