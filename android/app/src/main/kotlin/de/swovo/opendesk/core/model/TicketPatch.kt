package de.swovo.opendesk.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A member of a patch that can be set to a value or cleared (sent as JSON `null`); absent means unchanged. */
sealed interface Ref<out T> {
    data class Set<T>(val value: T) : Ref<T>
    data object Clear : Ref<Nothing>
}

/** `PATCH /v1/tickets/{id}` and the `patch` of a bulk change (contracts/api.md), with its optimistic twin [applied]. */
data class TicketPatch(
    val status: TicketStatus? = null,
    val priority: Priority? = null,
    val severity: Ref<Severity>? = null,
    val assigneeId: Ref<String>? = null,
    val teamId: Ref<String>? = null,
    /** An ISO-8601 instant. */
    val snoozedUntil: Ref<String>? = null,
    val spam: Boolean? = null,
    val tags: List<String>? = null,
    val addTags: List<String>? = null,
    val removeTags: List<String>? = null,
    val subject: String? = null,
    val alias: Ref<String>? = null,
    /** Custom field values, merged; a JSON null clears one. */
    val fields: JsonObject? = null,
) {
    val isEmpty: Boolean get() = this == TicketPatch()

    fun toJson(): JsonObject = buildJsonObject {
        status?.let { put("status", wire(it)) }
        priority?.let { put("priority", wire(it)) }
        put("severity", severity) { wire(it) }
        put("assignee_id", assigneeId) { it }
        put("team_id", teamId) { it }
        put("snoozed_until", snoozedUntil) { it }
        spam?.let { put("spam", it) }
        tags?.let { put("tags", strings(it)) }
        addTags?.let { put("add_tags", strings(it)) }
        removeTags?.let { put("remove_tags", strings(it)) }
        subject?.let { put("subject", it) }
        put("alias", alias) { it }
        fields?.let { put("fields", it) }
    }

    /** The ticket as it will look once the server has applied this patch. */
    fun applied(to: Ticket, me: UserRef?, members: List<Member>): Ticket {
        var next = to
        if (status != null) {
            next = next.copy(status = status, snoozedUntil = if (status != TicketStatus.OnHold) null else next.snoozedUntil)
        }
        if (priority != null) next = next.copy(priority = priority)
        when (severity) {
            is Ref.Set -> next = next.copy(severity = severity.value)
            Ref.Clear -> next = next.copy(severity = null)
            null -> Unit
        }
        when (assigneeId) {
            is Ref.Set -> {
                val id = assigneeId.value
                val person = if (me?.id == id) me else members.firstOrNull { it.id == id }?.let { UserRef(it.id, it.user.name, it.user.email, it.user.avatarUrl) }
                if (person != null) next = next.copy(assignee = person)
            }
            Ref.Clear -> next = next.copy(assignee = null)
            null -> Unit
        }
        when (teamId) {
            is Ref.Set -> next = next.copy(teamId = teamId.value)
            Ref.Clear -> next = next.copy(teamId = null)
            null -> Unit
        }
        when (snoozedUntil) {
            is Ref.Set -> next = next.copy(snoozedUntil = snoozedUntil.value, status = if (status == null) TicketStatus.OnHold else next.status)
            Ref.Clear -> next = next.copy(snoozedUntil = null)
            null -> Unit
        }
        if (spam != null) next = next.copy(spam = spam)
        if (subject != null) next = next.copy(subject = subject)
        when (alias) {
            is Ref.Set -> next = next.copy(alias = alias.value)
            Ref.Clear -> next = next.copy(alias = null)
            null -> Unit
        }
        if (fields != null) {
            val merged = next.fields.toMutableMap()
            for ((key, value) in fields) if (value is JsonNull) merged.remove(key) else merged[key] = value
            next = next.copy(fields = JsonObject(merged))
        }
        if (tags != null) {
            val keep = tags.map { it.lowercase() }
            next = next.copy(tags = next.tags.filter { it.name.lowercase() in keep } + tags.filter { n -> next.tags.none { it.name.equals(n, true) } }.map { TagRef(id = "", name = it) })
        }
        if (addTags != null) {
            next = next.copy(tags = next.tags + addTags.filter { n -> next.tags.none { it.name.equals(n, true) } }.map { TagRef(id = "", name = it) })
        }
        if (removeTags != null) {
            val gone = removeTags.map { it.lowercase() }.toSet()
            next = next.copy(tags = next.tags.filter { it.name.lowercase() !in gone })
        }
        return next
    }

    private fun strings(list: List<String>): JsonArray = JsonArray(list.map(::JsonPrimitive))

    private fun <T> kotlinx.serialization.json.JsonObjectBuilder.put(key: String, ref: Ref<T>?, encode: (T) -> String) {
        when (ref) {
            is Ref.Set -> put(key, encode(ref.value))
            Ref.Clear -> put(key, JsonNull)
            null -> Unit
        }
    }

    companion object {
        fun wire(status: TicketStatus): String = when (status) {
            TicketStatus.Open -> "open"; TicketStatus.Pending -> "pending"; TicketStatus.OnHold -> "on_hold"
            TicketStatus.Solved -> "solved"; TicketStatus.Closed -> "closed"
        }

        fun wire(priority: Priority): String = when (priority) {
            Priority.Urgent -> "urgent"; Priority.High -> "high"; Priority.Normal -> "normal"; Priority.Low -> "low"
        }

        fun wire(severity: Severity): String = when (severity) {
            Severity.Sev1 -> "sev1"; Severity.Sev2 -> "sev2"; Severity.Sev3 -> "sev3"; Severity.Sev4 -> "sev4"
        }

        fun wire(channel: Channel): String = when (channel) {
            Channel.Email -> "email"; Channel.Chat -> "chat"; Channel.Api -> "api"; Channel.Portal -> "portal"; Channel.Phone -> "phone"; Channel.Whatsapp -> "whatsapp"
        }

        fun assign(userId: String?) = TicketPatch(assigneeId = if (userId == null) Ref.Clear else Ref.Set(userId))
    }
}

/** A JSON value for a custom field: text, a number, a boolean, or null to clear. */
fun fieldValue(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is String -> JsonPrimitive(value)
    is JsonElement -> value
    else -> JsonPrimitive(value.toString())
}
