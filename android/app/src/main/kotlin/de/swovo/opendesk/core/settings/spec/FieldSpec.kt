package de.swovo.opendesk.core.settings.spec

import de.swovo.opendesk.core.support.Ids
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** What a field of a settings form holds. One kind per spec: a spec accepts only its own, so a number is never sent as text and text never as a number. */
sealed interface FieldValue {
    data class Text(val value: String) : FieldValue
    data class Flag(val value: Boolean) : FieldValue
    /** A whole number; null is an empty box. */
    data class Whole(val value: Int?) : FieldValue
    data class Real(val value: Double?) : FieldValue
    /** One of a list; null is "none" (only for a nullable spec) or nothing chosen. */
    data class Pick(val value: String?) : FieldValue
    data class Multi(val values: List<String>) : FieldValue
    /** Rows the server stores whole (a custom field's options, assignment rules, holidays). */
    data class Records(val items: List<JsonObject>) : FieldValue
    /** One JSON object the server replaces whole (a bot's look). */
    data class Obj(val value: JsonObject) : FieldValue
}

/**
 * One field of a settings record, typed. [decode] reads the record's own JSON (a missing or wrong-typed value is the empty one, never thrown),
 * [problem] is the shape check the server would also make (a line for a person), and [encode] gives a JSON value of exactly the spec's type.
 * A field whose list the server replaces whole is [whole]: it is sent complete or not at all.
 */
sealed class FieldSpec(val key: String, val label: String) {
    abstract fun decode(json: JsonElement?): FieldValue
    abstract fun accepts(value: FieldValue): Boolean
    abstract fun problem(value: FieldValue): String?
    abstract fun encode(value: FieldValue): JsonElement
    /** Nothing was entered: an optional field in this state is left out of a create. */
    open fun isEmpty(value: FieldValue): Boolean = false
    open val whole: Boolean get() = false
    open val editable: Boolean get() = true
    /** A create must carry this field (the server has no default for it). */
    open val requiredOnCreate: Boolean get() = false
    /** On a create, an empty value stands for "the server chooses" (a label's colour): it is left out of the body and is no problem. */
    open val leftOutIsAuto: Boolean get() = false
    /**
     * What the server makes of this field when a create leaves it out, if that is not the empty value (an SLA policy starts on, a label applies to everything).
     * A form for a new record starts from it and so draws what the server will do, and a create sends what is drawn.
     */
    open val createDefault: FieldValue? get() = null
    /**
     * A create must SEND this field's empty value, not leave the key out: the server's default for a missing key is not empty (a procedure's channels start as chat and email), so
     * an empty choice that is left out becomes the default. True only for a list whose [createDefault] is not empty and for which `[]` and a missing key differ to the server;
     * a `null` of a pick, a number or an object is the same as a missing key to the server, so it is never sent for this.
     */
    open val sendsEmptyOnCreate: Boolean get() = false
}

private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** [bytes]: the bound counts UTF-8 bytes (Go's `len`), otherwise characters (Go's `utf8.RuneCountInString`: a code point is one, whatever its UTF-16 length). */
class TextField(key: String, label: String, val max: Int, val min: Int = 0, val pattern: Regex? = null, val bytes: Boolean = false, val rule: ((String) -> String?)? = null, val multiline: Boolean = false) : FieldSpec(key, label) {
    override fun decode(json: JsonElement?) = FieldValue.Text(json.string() ?: "")
    override fun accepts(value: FieldValue) = value is FieldValue.Text
    override fun problem(value: FieldValue): String? {
        val text = (value as FieldValue.Text).value.trim()
        val size = if (bytes) text.toByteArray(Charsets.UTF_8).size else text.codePointCount(0, text.length)
        return when {
            size < min -> "$label is needed."
            size > max -> if (bytes) "$label is too long." else "Keep $label to $max characters."
            pattern != null && text.isNotEmpty() && !pattern.matches(text) -> "$label isn't in the right form."
            else -> rule?.invoke(text)
        }
    }
    override fun encode(value: FieldValue): JsonElement = JsonPrimitive((value as FieldValue.Text).value.trim())
    override fun isEmpty(value: FieldValue) = (value as FieldValue.Text).value.isBlank()
    override val requiredOnCreate get() = min > 0
}

/**
 * A secret the person types and the server never returns (a mailbox password): write-only. It is never read from a record (it decodes to empty), so a record
 * never seeds it; an untouched or emptied box equals what the record "holds" and so is never sent (a blank would clear the stored one); a typed value is sent as typed
 * (a password is not trimmed). The bound is in bytes, as Go's `maxLength` counts them.
 */
class SecretField(key: String, label: String, val maxBytes: Int = 1024, val rule: ((String) -> String?)? = null) : FieldSpec(key, label) {
    override fun decode(json: JsonElement?) = FieldValue.Text("")
    override fun accepts(value: FieldValue) = value is FieldValue.Text
    override fun problem(value: FieldValue): String? {
        val text = (value as FieldValue.Text).value
        return if (text.toByteArray(Charsets.UTF_8).size > maxBytes) "$label is too long." else if (text.isEmpty()) null else rule?.invoke(text)
    }
    override fun encode(value: FieldValue): JsonElement = JsonPrimitive((value as FieldValue.Text).value)
    override fun isEmpty(value: FieldValue) = (value as FieldValue.Text).value.isEmpty()
}

class FlagField(key: String, label: String, val onByDefault: Boolean = false) : FieldSpec(key, label) {
    override val createDefault get() = if (onByDefault) FieldValue.Flag(true) else null
    override fun decode(json: JsonElement?) = FieldValue.Flag((json as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: false)
    override fun accepts(value: FieldValue) = value is FieldValue.Flag
    override fun problem(value: FieldValue): String? = null
    override fun encode(value: FieldValue): JsonElement = JsonPrimitive((value as FieldValue.Flag).value)
}

class WholeField(key: String, label: String, val range: IntRange, val nullable: Boolean = false, val default: Int? = null) : FieldSpec(key, label) {
    override val createDefault get() = default?.let { FieldValue.Whole(it) }
    override fun decode(json: JsonElement?) = FieldValue.Whole((json as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull)
    override fun accepts(value: FieldValue) = value is FieldValue.Whole
    override fun problem(value: FieldValue): String? {
        val n = (value as FieldValue.Whole).value ?: return if (nullable) null else "$label is needed."
        return if (n !in range) "$label must be between ${range.first} and ${range.last}." else null
    }
    override fun encode(value: FieldValue): JsonElement = (value as FieldValue.Whole).value?.let { JsonPrimitive(it) } ?: if (nullable) JsonNull else error("$key is not nullable")
    override fun isEmpty(value: FieldValue) = (value as FieldValue.Whole).value == null
    override val requiredOnCreate get() = !nullable
}

class RealField(key: String, label: String, val min: Double, val max: Double) : FieldSpec(key, label) {
    override fun decode(json: JsonElement?) = FieldValue.Real((json as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull)
    override fun accepts(value: FieldValue) = value is FieldValue.Real
    override fun problem(value: FieldValue): String? {
        val n = (value as FieldValue.Real).value ?: return "$label is needed."
        return if (n.isNaN() || n < min || n > max) "$label must be between $min and $max." else null
    }
    override fun encode(value: FieldValue): JsonElement = JsonPrimitive((value as FieldValue.Real).value ?: error("$key is empty"))
    override fun isEmpty(value: FieldValue) = (value as FieldValue.Real).value == null
    override val requiredOnCreate get() = true
}

/** [autoLabel]: the name of the choice "leave it to the server" on a create (drawn first, selected while nothing is chosen), for a field the server fills when it is left out. */
class PickField(key: String, label: String, val options: List<String>, val nullable: Boolean = false, val required: Boolean = false, val autoLabel: String? = null, val default: String? = null) : FieldSpec(key, label) {
    override val createDefault get() = default?.let { FieldValue.Pick(it) }
    override fun decode(json: JsonElement?) = FieldValue.Pick(json.string())
    override fun accepts(value: FieldValue) = value is FieldValue.Pick
    override fun problem(value: FieldValue): String? {
        val v = (value as FieldValue.Pick).value ?: return if (nullable) null else "Choose $label."
        return if (v !in options) "Choose $label from the list." else null
    }
    override fun encode(value: FieldValue): JsonElement = (value as FieldValue.Pick).value?.let { JsonPrimitive(it) } ?: if (nullable) JsonNull else error("$key is not nullable")
    override fun isEmpty(value: FieldValue) = (value as FieldValue.Pick).value == null
    /** Only a choice the server has no default for (a custom field's type); a colour, say, is chosen by the server when it is left out. */
    override val requiredOnCreate get() = required
    override val leftOutIsAuto get() = autoLabel != null
}

/** Several of a fixed list. The server replaces the whole list, so it is sent whole. */
class MultiField(
    key: String, label: String, private val fixed: List<String>, val min: Int = 0, val max: Int = Int.MAX_VALUE, val byDefault: List<String>? = null,
    /** The options when they are read later (the workspace's bots): asked for when the value is checked and drawn. */
    private val source: (() -> List<String>)? = null,
) : FieldSpec(key, label) {
    val options: List<String> get() = source?.invoke() ?: fixed
    override val createDefault get() = byDefault?.let { FieldValue.Multi(it) }
    override val sendsEmptyOnCreate get() = byDefault?.isNotEmpty() == true
    override fun decode(json: JsonElement?) = FieldValue.Multi((json as? JsonArray)?.mapNotNull { it.string() } ?: emptyList())
    override fun accepts(value: FieldValue) = value is FieldValue.Multi
    override fun problem(value: FieldValue): String? {
        val v = (value as FieldValue.Multi).values
        return when {
            v.size < min -> "Choose at least $min for $label."
            v.size > max -> "Choose at most $max for $label."
            v.toSet().size != v.size -> "$label has a repeat."
            v.any { it !in options } -> "Choose $label from the list."
            else -> null
        }
    }
    override fun encode(value: FieldValue): JsonElement = JsonArray((value as FieldValue.Multi).values.map { JsonPrimitive(it) })
    override fun isEmpty(value: FieldValue) = (value as FieldValue.Multi).values.isEmpty()
    override val whole get() = true
}

/** The id of another record (a team, a group): checked as an id before it is sent. [clearsWithEmpty]: the server clears it with `""` (a `*string`), where JSON `null` would mean "no change". */
class RefField(key: String, label: String, val nullable: Boolean = false, val clearsWithEmpty: Boolean = false) : FieldSpec(key, label) {
    override fun decode(json: JsonElement?) = FieldValue.Pick(json.string())
    override fun accepts(value: FieldValue) = value is FieldValue.Pick
    override fun problem(value: FieldValue): String? {
        val v = (value as FieldValue.Pick).value ?: return if (nullable) null else "Choose $label."
        return if (!Ids.ok(v)) "Choose $label from the list." else null
    }
    override fun encode(value: FieldValue): JsonElement = (value as FieldValue.Pick).value?.let { JsonPrimitive(it) } ?: if (!nullable) error("$key is not nullable") else if (clearsWithEmpty) JsonPrimitive("") else JsonNull
    override fun isEmpty(value: FieldValue) = (value as FieldValue.Pick).value == null
    override val requiredOnCreate get() = !nullable
}

/** A list of free strings the server replaces whole (aliases, allowed sites, suggestions): at most [maxItems], each at most [itemMax] characters and passing [check] (a line, or null). */
class StringListField(key: String, label: String, val maxItems: Int, val itemMax: Int, val check: (String) -> String? = { null }) : FieldSpec(key, label) {
    override fun decode(json: JsonElement?) = FieldValue.Multi((json as? JsonArray)?.mapNotNull { it.string() } ?: emptyList())
    override fun accepts(value: FieldValue) = value is FieldValue.Multi
    override fun problem(value: FieldValue): String? {
        val items = (value as FieldValue.Multi).values.map { it.trim() }
        if (items.size > maxItems) return "$label can have at most $maxItems."
        for (item in items) {
            if (item.isEmpty()) return "$label has an empty line."
            if (item.codePointCount(0, item.length) > itemMax) return "Keep each line of $label to $itemMax characters."
            check(item)?.let { return it }
        }
        return null
    }
    override fun encode(value: FieldValue): JsonElement = JsonArray((value as FieldValue.Multi).values.map { JsonPrimitive(it.trim()) })
    override fun isEmpty(value: FieldValue) = (value as FieldValue.Multi).values.isEmpty()
    override val whole get() = true
}

/** Rows the server keeps whole. Each row is checked by [check] (a line, or null). */
class RecordsField(key: String, label: String, val max: Int, val default: List<JsonObject>? = null, val check: (JsonObject) -> String? = { null }) : FieldSpec(key, label) {
    override val createDefault get() = default?.let { FieldValue.Records(it) }
    override val sendsEmptyOnCreate get() = default?.isNotEmpty() == true
    override fun decode(json: JsonElement?) = FieldValue.Records((json as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList())
    override fun accepts(value: FieldValue) = value is FieldValue.Records
    override fun problem(value: FieldValue): String? {
        val items = (value as FieldValue.Records).items
        if (items.size > max) return "$label can have at most $max."
        return items.firstNotNullOfOrNull(check)
    }
    override fun encode(value: FieldValue): JsonElement = JsonArray((value as FieldValue.Records).items)
    override fun isEmpty(value: FieldValue) = (value as FieldValue.Records).items.isEmpty()
    override val whole get() = true
}

/** One JSON object the server replaces whole (a bot's look): sent complete or not at all. [check] says what is wrong with it (a line for a person), or null. */
class ObjectField(key: String, label: String, val default: JsonObject? = null, val check: (JsonObject) -> String? = { null }) : FieldSpec(key, label) {
    override val createDefault get() = default?.let { FieldValue.Obj(it) }
    override fun decode(json: JsonElement?) = FieldValue.Obj(json as? JsonObject ?: JsonObject(emptyMap()))
    override fun accepts(value: FieldValue) = value is FieldValue.Obj
    override fun problem(value: FieldValue): String? = check((value as FieldValue.Obj).value)
    override fun encode(value: FieldValue): JsonElement = (value as FieldValue.Obj).value
    override fun isEmpty(value: FieldValue) = (value as FieldValue.Obj).value.isEmpty()
    override val whole get() = true
}

/**
 * One of a list that is read later (the models the instance offers): [options] is asked for when the value is checked and drawn. `""` is the server's own choice (the default) and is always allowed;
 * a value that is not in the list is refused here, as the server would.
 */
class ChoiceField(key: String, label: String, val options: () -> List<String>) : FieldSpec(key, label) {
    override fun decode(json: JsonElement?) = FieldValue.Pick(json.string() ?: "")
    override fun accepts(value: FieldValue) = value is FieldValue.Pick
    override fun problem(value: FieldValue): String? {
        val v = (value as FieldValue.Pick).value ?: return "Choose $label."
        return if (v != "" && v !in options()) "Choose $label from the list." else null
    }
    override fun encode(value: FieldValue): JsonElement = JsonPrimitive((value as FieldValue.Pick).value ?: error("$key is empty"))
    override fun isEmpty(value: FieldValue) = false
}

/** Shown, never sent. */
class ReadOnlyField(key: String, label: String, val pick: String? = null) : FieldSpec(key, label) {
    /** [pick] names the one string to show of an object the server sends (the triage engine's provider). */
    override fun decode(json: JsonElement?) = FieldValue.Text(json.string() ?: pick?.let { (json as? JsonObject)?.get(it).string() } ?: "")
    override fun accepts(value: FieldValue) = false
    override fun problem(value: FieldValue): String? = null
    override fun encode(value: FieldValue): JsonElement = error("$key is read-only")
    override val editable get() = false
}
