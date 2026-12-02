package de.swovo.opendesk.core.stores.settings

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * huma's body validation, as the Channels model servers apply it (one copy for them all): a body with a key the struct does not have is refused
 * (`additionalProperties: false`), as is a value of another JSON type, an enum value that is not listed and a length or number out of the tag's range.
 * Lengths count **characters** (code points), as huma's `maxLength` does; a byte bound is a separate `Bytes` (Go `len`). A pointer field accepts `null` as
 * "not given" ([K.Opt]); a non-pointer field does not. Every refusal is `422 validation_failed`.
 */
sealed interface K {
    data class Str(val max: Int = Int.MAX_VALUE, val min: Int = 0, val enum: List<String>? = null) : K
    data class Bytes(val max: Int) : K
    data class Num(val min: Int = Int.MIN_VALUE, val max: Int = Int.MAX_VALUE) : K
    data object Bool : K
    data class Arr(val max: Int = Int.MAX_VALUE, val of: K? = null) : K
    data class Obj(val schema: Map<String, K>) : K
    /** A pointer or `Nullable` field: `null` is accepted. */
    data class Opt(val of: K) : K
    /** Any JSON value (a field the model does not look into). */
    data object Any : K
}

object Huma {
    /** The first problem line of [body] against [schema], or null. */
    fun problem(body: JsonObject, schema: Map<String, K>): String? {
        for ((key, value) in body) {
            val kind = schema[key] ?: return "unexpected property $key"
            check(key, value, kind)?.let { return it }
        }
        return null
    }

    private fun check(key: String, v: JsonElement, kind: K): String? = when (kind) {
        K.Any -> null
        is K.Opt -> if (v is JsonNull) null else check(key, v, kind.of)
        is K.Str -> when {
            v !is JsonPrimitive || !v.isString -> "expected string for $key"
            v.content.codePointCount(0, v.content.length) > kind.max -> "$key is too long"
            v.content.codePointCount(0, v.content.length) < kind.min -> "$key is too short"
            kind.enum != null && v.content !in kind.enum -> "$key must be one of ${kind.enum}"
            else -> null
        }
        is K.Bytes -> if (v !is JsonPrimitive || !v.isString) "expected string for $key" else if (v.content.toByteArray(Charsets.UTF_8).size > kind.max) "$key is too long" else null
        is K.Num -> when {
            v !is JsonPrimitive || v.isString || v.intOrNull == null || v.content.contains('.') -> "expected integer for $key"
            v.intOrNull!! < kind.min || v.intOrNull!! > kind.max -> "$key out of range"
            else -> null
        }
        K.Bool -> if (v !is JsonPrimitive || v.isString || v.booleanOrNull == null) "expected boolean for $key" else null
        is K.Arr -> if (v !is JsonArray) "expected array for $key" else if (v.size > kind.max) "$key has too many items" else v.firstNotNullOfOrNull { e -> kind.of?.let { check(key, e, it) } }
        is K.Obj -> if (v !is JsonObject) "expected object for $key" else problem(v, kind.schema)
    }
}
