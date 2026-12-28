package app.translateme.engine

import org.json.JSONArray
import org.json.JSONObject

/** Parses the event list returned by tinyasr (format: tinyasr.h). */
internal fun parseAsrEvents(json: String): List<AsrEvent> {
    val array = JSONArray(json)
    return (0 until array.length()).mapNotNull { i ->
        val event = array.getJSONObject(i)
        when (event.getString("type")) {
            "commit" -> AsrEvent.Commit(event.words("words"))
            "partial" -> AsrEvent.Partial(listOf(event.words("open"), event.words("tail")).filter(String::isNotEmpty).joinToString(" "))
            "eou" -> AsrEvent.EndOfUtterance(event.getDouble("p").toFloat())
            else -> null
        }
    }
}

private fun JSONObject.words(key: String): String {
    val words = optJSONArray(key) ?: return ""
    return (0 until words.length()).joinToString(" ") { words.getJSONObject(it).getString("text") }
}
