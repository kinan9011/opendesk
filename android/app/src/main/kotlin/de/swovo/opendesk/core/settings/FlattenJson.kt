package de.swovo.opendesk.core.settings

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The data of a log row as `key: value` lines of plain text: nested keys joined by dots to a depth of three, at most [maxLines] lines, every value cleaned and bounded. Linear. */
object FlattenJson {
    fun lines(data: JsonElement, maxLines: Int = 12): List<String> {
        val out = ArrayList<String>()
        walk(data, "", 0, out, maxLines)
        return out
    }

    private fun walk(e: JsonElement, key: String, depth: Int, out: MutableList<String>, max: Int) {
        if (out.size >= max) return
        when (e) {
            is JsonObject -> if (depth >= 3) out += PlainText.clean(key, 40) + ": …" else for ((k, v) in e) { if (out.size >= max) return; walk(v, if (key.isEmpty()) k else "$key.$k", depth + 1, out, max) }
            is JsonArray -> out += PlainText.clean(key, 40) + ": " + PlainText.clean(e.take(8).joinToString(", ") { (it as? JsonPrimitive)?.content ?: "…" }, 200)
            JsonNull -> if (key.isNotEmpty()) out += PlainText.clean(key, 40) + ": "
            is JsonPrimitive -> if (key.isNotEmpty()) out += PlainText.clean(key, 40) + ": " + PlainText.clean(e.content, 200)
        }
    }
}
