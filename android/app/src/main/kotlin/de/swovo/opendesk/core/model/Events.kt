package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.support.Secret
import de.swovo.opendesk.core.support.SecretSerializer
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/** One event of the outbox (contracts/events.md), as the socket and `GET /v1/events` carry it. */
@Serializable
data class Envelope(
    val id: String,
    val seq: Long = 0,
    @SerialName("workspace_id") val workspaceId: String = "",
    val type: String,
    val visibility: String? = null,
    val topics: List<String>? = null,
    val data: JsonElement = JsonNull,
    @SerialName("occurred_at") val occurredAt: String? = null,
) {
    /** One member of `data` decoded as a model, or null when absent or malformed. */
    fun <T> member(key: String, strategy: DeserializationStrategy<T>): T? {
        val value = data[key] ?: return null
        return try {
            ApiJson.decodeFromJsonElement(strategy, value)
        } catch (_: Exception) {
            null
        }
    }

    fun string(key: String): String? = data[key].string
}

@Serializable
data class EventsPage(
    val data: List<Envelope> = emptyList(),
    @SerialName("latest_seq") val latestSeq: Long = 0,
    val resync: Boolean = false,
)

/** `POST /v1/realtime/token`: valid for 5 minutes, only needed at connect (contracts/realtime.md). */
@Serializable
data class RealtimeToken(
    @Serializable(SecretSerializer::class) val token: Secret,
    val url: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class NotificationTicket(val id: String, val number: Int = 0, val subject: String = "")

/** The kinds of in-app notification (contracts/api.md `Notification.type`). */
enum class NotificationKind(val raw: String) {
    Assigned("assigned"), NewTicket("new_ticket"), Mentioned("mentioned"), CustomerReplied("customer_replied"), SlaBreached("sla_breached"),
    ScheduledReplyFailed("scheduled_reply_failed"), ReplyNotDelivered("reply_not_delivered"), AiHandoff("ai_handoff"), AiCapReached("ai_cap_reached"), AiKeyFailed("ai_key_failed"),
    AiBalanceLow("ai_balance_low"), AiBalanceOut("ai_balance_out"), AutoRechargeFailed("auto_recharge_failed"), TeamJoined("team_joined"),
    ImportFinished("import_finished"), SupportChannelUnhealthy("support_channel_unhealthy"), ThreadReplied("thread_replied"),
    CollabAssigned("collab_assigned"), CollabMention("collab_mention"), WikiMention("wiki_mention"), WikiComment("wiki_comment"), WikiReminder("wiki_reminder");

    companion object {
        fun of(raw: String?): NotificationKind? = entries.firstOrNull { it.raw == raw }
    }
}

@Serializable
data class AppNotification(
    val id: String,
    val type: String = "",
    val ticket: NotificationTicket? = null,
    val data: JsonElement = JsonNull,
    @SerialName("read_at") val readAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
) {
    val kind: NotificationKind? get() = NotificationKind.of(type)
    val isUnread: Boolean get() = readAt == null

    private fun named(vararg path: String): String? {
        var node: JsonElement? = data
        for (key in path) node = node[key]
        return node.string?.takeIf { it.isNotEmpty() }
    }

    private val actorName: String? get() = named("actor", "name") ?: named("contact", "name") ?: named("by")

    /** The line the web shows (shell.json notifications.type.*). */
    val title: String
        get() {
            val who = actorName
            return when (kind) {
                NotificationKind.Assigned -> who?.let { "$it assigned you a ticket" } ?: "A ticket was assigned to you"
                NotificationKind.NewTicket -> named("contact", "name")?.let { "New ticket from $it" } ?: "A new ticket came in"
                NotificationKind.Mentioned -> who?.let { "$it mentioned you" } ?: "You were mentioned in a note"
                NotificationKind.CustomerReplied -> named("contact", "name")?.let { "$it replied" } ?: "The customer replied"
                NotificationKind.SlaBreached -> "SLA breached"
                NotificationKind.ScheduledReplyFailed -> "Your scheduled reply was not sent"
                NotificationKind.ReplyNotDelivered -> "A reply was not delivered"
                NotificationKind.AiHandoff -> named("contact", "name")?.let { "$it asked for a person" } ?: "A customer asked for a person"
                NotificationKind.AiCapReached -> "Ollie reached this month's agent spending cap"
                NotificationKind.AiBalanceLow -> "AI balance is running low"
                NotificationKind.AiBalanceOut -> "AI balance is used up: Ollie is paused"
                NotificationKind.AutoRechargeFailed -> "Auto-recharge failed and is now off"
                NotificationKind.AiKeyFailed -> if (named("reason") == "no_funds") "Your AI provider account is out of funds" else "Your AI provider rejected the workspace's key"
                NotificationKind.ThreadReplied -> (named("from", "name") ?: named("from", "email"))?.let { "$it answered your side conversation" } ?: "Someone answered your side conversation"
                NotificationKind.CollabAssigned -> who?.let { "$it assigned you a conversation" } ?: "A conversation was assigned to you"
                NotificationKind.CollabMention ->
                    if (named("reply_to") != null) who?.let { "$it replied to your comment" } ?: "Someone replied to your comment"
                    else who?.let { "$it mentioned you in a comment" } ?: "You were mentioned in a comment"
                NotificationKind.WikiMention ->
                    if (named("comment_id") != null) who?.let { "$it mentioned you in a wiki comment" } ?: "You were mentioned in a wiki comment"
                    else who?.let { "$it mentioned you on a wiki page" } ?: "You were mentioned on a wiki page"
                NotificationKind.WikiComment -> who?.let { "$it commented on a wiki page" } ?: "New comment on a wiki page"
                NotificationKind.WikiReminder -> named("label")?.let { "Reminder: $it" } ?: "Your wiki reminder is due"
                NotificationKind.TeamJoined -> {
                    val joiner = named("user", "name") ?: "Someone"
                    val team = named("team", "name")
                    when {
                        team == null -> "$joiner joined a team you lead"
                        data["team"]["private"].bool == true -> "$joiner joined the private team $team and can now see its tickets"
                        else -> "$joiner joined $team"
                    }
                }
                NotificationKind.ImportFinished -> {
                    val source = named("source_name") ?: "history"
                    when (named("status")) {
                        "completed" -> "Your $source import is done"
                        "needs_credentials" -> "Your $source import needs new credentials"
                        else -> "Your $source import stopped"
                    }
                }
                NotificationKind.SupportChannelUnhealthy -> "${named("name") ?: "Support channel"} needs attention"
                null -> "Notification"
            }
        }

    val preview: String?
        get() = named("preview") ?: if (kind == NotificationKind.SupportChannelUnhealthy) named("detail") else null
}
