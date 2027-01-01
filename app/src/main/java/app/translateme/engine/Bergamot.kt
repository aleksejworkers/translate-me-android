package app.translateme.engine

import java.io.File

internal object MtNative {
    init {
        System.loadLibrary("translate_mt")
    }

    @JvmStatic external fun load(model: ByteArray, vocab: ByteArray, shortlist: ByteArray): Long
    @JvmStatic external fun translate(handle: Long, text: ByteArray): ByteArray
    @JvmStatic external fun free(handle: Long)
}

/** One model; [dir] holds model.bin, vocab.spm and, for the small models from Mozilla, lex.bin. */
class Bergamot(dir: File) : Translator {
    private val handle = Handle(
        MtNative.load(path(dir, "model.bin"), path(dir, "vocab.spm"), if (File(dir, "lex.bin").exists()) path(dir, "lex.bin") else ByteArray(0)),
        MtNative::free,
    )

    override fun translate(text: String): String =
        MtNative.translate(handle.get(), text.toByteArray()).toString(Charsets.UTF_8)

    override fun close() = handle.close()

    private fun path(dir: File, name: String) = File(dir, name).path.toByteArray()
}
