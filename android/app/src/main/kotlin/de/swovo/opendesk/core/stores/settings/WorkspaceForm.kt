package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.DisplayOverride
import de.swovo.opendesk.core.model.Workspace
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The general settings of a workspace as a form: seeded from the current record, validated with the server's own rules (so its refusals are
 * explained before they happen), and turned into a request that holds only what changed (the server merges the settings keys it is given, so an
 * untouched key is never sent and cannot undo someone else's edit).
 */
data class WorkspaceForm(
    val name: String,
    val brandColor: String,
    val timezone: String,
    val tickets: Boolean,
    val mail: Boolean,
    val pages: Boolean,
    val undoSendSeconds: Int,
    val sendAndFinish: Boolean,
    val collabReplies: Boolean,
    val onlineTime: Boolean,
    val messageDelete: String,
    val statusLabels: Map<String, String>,
    val priorityLabels: Map<String, String>,
) {
    companion object {
        val UNDO_SEND = listOf(0, 5, 10, 20, 30)
        val STATUSES = listOf("open", "pending", "on_hold", "solved", "closed")
        val PRIORITIES = listOf("low", "normal", "high", "urgent")
        val MESSAGE_DELETE = listOf("off", "own", "all")
        private val COLOR = Regex("^#[0-9a-fA-F]{6}$")

        /**
         * A new record arrived (any workspace event) while the form is open: a field the person changed since it was [seeded] keeps their edit, the
         * others take the [fresh] value. Nothing typed is lost and nothing stale is kept.
         */
        fun reseed(seeded: WorkspaceForm, edited: WorkspaceForm, fresh: WorkspaceForm): WorkspaceForm {
            fun <T> pick(from: T, mine: T, now: T) = if (mine != from) mine else now
            return WorkspaceForm(
                pick(seeded.name, edited.name, fresh.name), pick(seeded.brandColor, edited.brandColor, fresh.brandColor), pick(seeded.timezone, edited.timezone, fresh.timezone),
                pick(seeded.tickets, edited.tickets, fresh.tickets), pick(seeded.mail, edited.mail, fresh.mail), pick(seeded.pages, edited.pages, fresh.pages),
                pick(seeded.undoSendSeconds, edited.undoSendSeconds, fresh.undoSendSeconds), pick(seeded.sendAndFinish, edited.sendAndFinish, fresh.sendAndFinish),
                pick(seeded.collabReplies, edited.collabReplies, fresh.collabReplies), pick(seeded.onlineTime, edited.onlineTime, fresh.onlineTime),
                pick(seeded.messageDelete, edited.messageDelete, fresh.messageDelete),
                STATUSES.associateWith { pick(seeded.statusLabels[it], edited.statusLabels[it], fresh.statusLabels[it]).orEmpty() },
                PRIORITIES.associateWith { pick(seeded.priorityLabels[it], edited.priorityLabels[it], fresh.priorityLabels[it]).orEmpty() },
            )
        }

        fun of(ws: Workspace): WorkspaceForm {
            val s = ws.settings
            return WorkspaceForm(
                ws.name, s?.brandColor.orEmpty(), s?.timezone.orEmpty(), s?.ticketsEnabled != false, s?.mailEnabled != false, s?.pagesEnabled != false,
                s?.undoSendSeconds ?: 5, s?.sendAndFinishButton == true, s?.collabTicketReplies != false, s?.agentOnlineTime != false, s?.messageDelete ?: "own",
                STATUSES.associateWith { s?.statusLabels?.get(it)?.label.orEmpty() }, PRIORITIES.associateWith { s?.priorityLabels?.get(it)?.label.orEmpty() },
            )
        }
    }

    /** The first problem the server would refuse, in words, or null. [mailAvailable] is the workspace's effective Mail answer. */
    fun problem(mailAvailable: Boolean): String? {
        if (name.isBlank()) return "Give the workspace a name."
        if (name.trim().length > 80) return "Keep the name to 80 characters."
        if (brandColor.isNotEmpty() && !COLOR.matches(brandColor)) return "Use a colour like #1a2b3c."
        if (timezone.isNotEmpty() && timezone !in java.util.TimeZone.getAvailableIDs()) return "Pick a time zone from the list."
        if (!tickets && !pages && !(mail && mailAvailable)) return "At least one product has to stay on."
        for (label in statusLabels.values + priorityLabels.values) if (label.length > 40 || '<' in label || '>' in label) return "Labels run to 40 characters and can't contain < or >."
        return null
    }

    /** `{name?, settings?}`: only what differs from [ws]; empty when nothing changed. */
    fun diff(ws: Workspace): JsonObject {
        val before = of(ws)
        val s = ws.settings
        return buildJsonObject {
            if (name.trim() != before.name.trim()) put("name", name.trim())
            val settings = buildJsonObject {
                if (brandColor.lowercase() != before.brandColor.lowercase() && brandColor.isNotEmpty()) put("brand_color", brandColor.lowercase())
                if (timezone != before.timezone && timezone.isNotEmpty()) put("timezone", timezone)
                if (tickets != before.tickets) put("tickets_enabled", tickets)
                if (mail != before.mail) put("mail_enabled", mail)
                if (pages != before.pages) put("pages_enabled", pages)
                if (undoSendSeconds != before.undoSendSeconds) put("undo_send_seconds", undoSendSeconds)
                if (sendAndFinish != before.sendAndFinish) put("send_and_finish_button", sendAndFinish)
                if (collabReplies != before.collabReplies) put("collab_ticket_replies", collabReplies)
                if (onlineTime != before.onlineTime) put("agent_online_time", onlineTime)
                if (messageDelete != before.messageDelete) put("message_delete", messageDelete)
                // A label map goes whole for its key, with the colours and hidden flags of the untouched entries carried, so editing one label never drops another's.
                if (statusLabels != before.statusLabels) put("status_labels", labelMap(s?.statusLabels, statusLabels))
                if (priorityLabels != before.priorityLabels) put("priority_labels", labelMap(s?.priorityLabels, priorityLabels))
            }
            if (settings.isNotEmpty()) put("settings", settings)
        }
    }

    private fun labelMap(current: Map<String, DisplayOverride>?, edited: Map<String, String>): JsonObject = buildJsonObject {
        for ((key, label) in edited) {
            val cur = current?.get(key)
            val clean = label.trim()
            if (clean.isEmpty() && cur?.color == null && cur?.hidden != true) continue
            put(key, buildJsonObject {
                if (clean.isNotEmpty()) put("label", clean)
                cur?.color?.let { put("color", it) }
                if (cur?.hidden == true) put("hidden", true)
            })
        }
    }
}
