package app.translateme.models

import org.json.JSONObject

enum class Unpack { GZ, TAR_BZ2 }

data class ModelFile(
    /** Relative to the models directory: a file for [Unpack.GZ], a directory for [Unpack.TAR_BZ2]. */
    val path: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val unpack: Unpack,
    /** Null for the files that everybody needs, otherwise the language they add. */
    val pack: String? = null,
)

/** The list is built into the APK, so nobody can swap a model on the server unnoticed. */
fun parseManifest(json: String): List<ModelFile> {
    val files = JSONObject(json).getJSONArray("files")
    return (0 until files.length()).map { i ->
        val f = files.getJSONObject(i)
        ModelFile(
            path = f.getString("path"),
            url = f.getString("url"),
            size = f.getLong("size"),
            sha256 = f.getString("sha256"),
            unpack = when (val u = f.getString("unpack")) {
                "gz" -> Unpack.GZ
                "tar.bz2" -> Unpack.TAR_BZ2
                else -> error("unknown unpack: $u")
            },
            pack = f.optString("pack").ifEmpty { null },
        )
    }
}
