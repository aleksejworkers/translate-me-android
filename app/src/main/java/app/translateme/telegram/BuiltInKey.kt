package app.translateme.telegram

import java.nio.ByteBuffer

/** The key of this app; builds without it ask the user for one. */
internal object BuiltInKey {
    private external fun read(): ByteArray

    fun load(): ApiKey? = try {
        System.loadLibrary("appkey")
        unpack(read())
    } catch (_: UnsatisfiedLinkError) {
        null
    }

    internal fun unpack(bytes: ByteArray) =
        ApiKey(ByteBuffer.wrap(bytes).int, bytes.drop(4).joinToString("") { "%02x".format(it) })
}
