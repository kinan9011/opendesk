package de.swovo.opendesk.core.settings.spec

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** A combination of values the server refuses (for example a team with a shared view): checked before anything is sent. */
fun interface SpecRule {
    /** A line for a person, or null. [base] is the record as it is now, [body] what is about to be sent. */
    fun problem(base: JsonObject, body: JsonObject): String?
}

/** The fields of one kind of record: what a create may carry, what an update may change (a create-only key never appears in [edit]). */
class SpecPage(val create: List<FieldSpec>, val edit: List<FieldSpec>, val rules: List<SpecRule> = emptyList())

class Diff(val body: JsonObject, val problems: List<String>) {
    val ok: Boolean get() = problems.isEmpty()
}

/**
 * What goes into a request. An update carries only the keys the person touched whose value differs from the record's, each as JSON of its spec's own type,
 * `null` only for a nullable field that was cleared, a list the server replaces whole as the whole list. A value of another kind, a value out of range
 * and a combination the server refuses are problems and never reach the body.
 */
object SpecDiff {
    private const val WRONG_KIND = "That value can't be saved."

    fun patch(page: SpecPage, base: JsonObject, edited: Map<String, FieldValue>): Diff {
        val body = LinkedHashMap<String, JsonElement>()
        val problems = mutableListOf<String>()
        for (spec in page.edit) {
            if (!spec.editable) continue
            val value = edited[spec.key] ?: continue
            if (!spec.accepts(value)) { problems += WRONG_KIND; continue }
            spec.problem(value)?.let { problems += it; continue }
            val encoded = spec.encode(value)
            // The record's own value, brought to the same form; one that could not be sent itself (an empty required value) is never equal.
            val current = runCatching { spec.decode(base[spec.key]).takeIf { spec.problem(it) == null }?.let { spec.encode(it) } }.getOrNull()
            if (encoded != current) body[spec.key] = encoded
        }
        val out = JsonObject(body)
        for (rule in page.rules) rule.problem(base, out)?.let { problems += it }
        return Diff(out, problems)
    }

    /**
     * A create: every key in [edited] except an optional one left empty. A form for a new record starts [edited] from each field's `createDefault`, so what is
     * drawn is what is sent; a key that is not in [edited] is left to the server, and is a problem only if it cannot be empty.
     */
    fun create(page: SpecPage, edited: Map<String, FieldValue>): Diff {
        val body = LinkedHashMap<String, JsonElement>()
        val problems = mutableListOf<String>()
        for (spec in page.create) {
            val value = edited[spec.key]
            if (value == null) {
                // Never set: only a field the server has no default for is needed.
                if (spec.requiredOnCreate) problems += spec.problem(spec.decode(null)) ?: "${spec.label} is needed."
                continue
            }
            if (!spec.accepts(value)) { problems += WRONG_KIND; continue }
            if (spec.isEmpty(value) && (spec.problem(value) == null || spec.leftOutIsAuto)) continue
            spec.problem(value)?.let { problems += it; continue }
            body[spec.key] = spec.encode(value)
        }
        val out = JsonObject(body)
        for (rule in page.rules) rule.problem(JsonObject(emptyMap()), out)?.let { problems += it }
        return Diff(out, problems)
    }
}
