package de.swovo.opendesk.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** A stored property value as the short text a row shows (null: nothing worth showing, or a kind the app shows nowhere). Pure; the values are the page's own. */
object DbValues {
    /** [people] names members by id. */
    fun text(property: DbProperty, value: JsonElement?, people: Map<String, String> = emptyMap()): String? {
        if (value == null || value is JsonNull) return null
        return when (property.type) {
            "text", "url", "email", "phone" -> (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }?.take(200)
            "number" -> (value as? JsonPrimitive)?.doubleOrNull?.let { number(it, property.numberFormat) }
            "checkbox" -> if ((value as? JsonPrimitive)?.booleanOrNull == true) "✓" else null
            "select", "status" -> property.option((value as? JsonPrimitive)?.contentOrNull)?.name
            "multi_select" -> (value as? JsonArray)?.mapNotNull { property.option((it as? JsonPrimitive)?.contentOrNull)?.name }?.takeIf { it.isNotEmpty() }?.joinToString(", ")
            "date" -> (value as? JsonObject)?.let { d -> val s = (d["start"] as? JsonPrimitive)?.contentOrNull; val e = (d["end"] as? JsonPrimitive)?.contentOrNull; if (s == null) null else if (e != null) "$s to $e" else s }
            "person" -> (value as? JsonArray)?.mapNotNull { people[(it as? JsonPrimitive)?.contentOrNull] }?.takeIf { it.isNotEmpty() }?.joinToString(", ")
            else -> null
        }
    }

    private fun number(v: Double, format: String?): String {
        val plain = if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()
        return if (format == "percent") "$plain%" else plain
    }
}
