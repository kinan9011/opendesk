package de.swovo.opendesk.core.stores

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * What is typed into a contact or company form and not saved yet, held in memory only: it survives a rotation (the container
 * owns it) and is gone with the process, the account or [clearAll]. It is never in saved state, a bundle, a preference or the
 * sealed store, because it is customer data.
 *
 * A create carries one `Idempotency-Key` per attempt: the same body keeps it (a retry replays), any change makes a new one.
 */
class DirectoryEdits(private val newKey: () -> String = { UUID.randomUUID().toString() }) {
    private val forms = ConcurrentHashMap<String, Map<String, String>>()
    private val keys = ConcurrentHashMap<String, Pair<Int, String>>()

    fun get(form: String): Map<String, String> = forms[form].orEmpty()

    fun set(form: String, field: String, value: String) { forms.merge(form, mapOf(field to value)) { old, add -> old + add } }

    fun clear(form: String) { forms.remove(form); keys.remove(form) }

    fun clearAll() { forms.clear(); keys.clear() }

    /** The key for sending [body] from [form]: the same one for the same body, a new one when it changed. */
    fun keyFor(form: String, body: String): String {
        val hash = body.hashCode()
        val held = keys[form]
        if (held != null && held.first == hash) return held.second
        return newKey().also { keys[form] = hash to it }
    }
}
