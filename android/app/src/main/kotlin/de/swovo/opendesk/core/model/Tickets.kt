package de.swovo.opendesk.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

// The shapes the inbox and the ticket view start on (contracts/api.md). Keys are copied exactly;
// every member the app can live without has a default, so a server that grows or trims a field
// never fails a whole screen.

@Serializable
data class Team(val id: String, val name: String = "", @SerialName("member_ids") val memberIds: List<String>? = null)

@Serializable
data class TagRef(val id: String, val name: String = "", val color: String? = null, @SerialName("group_id") val groupId: String? = null)

@Serializable
data class Tag(
    val id: String,
    val name: String = "",
    val color: String? = null,
    val description: String? = null,
    @SerialName("group_id") val groupId: String? = null,
    val archived: Boolean? = null,
    @SerialName("applies_to") val appliesTo: List<String>? = null,
) {
    val ref: TagRef get() = TagRef(id, name, color, groupId)
}

@Serializable
enum class TicketStatus(val title: String) {
    @SerialName("open") Open("Open"),
    @SerialName("pending") Pending("Pending"),
    @SerialName("on_hold") OnHold("On hold"),
    @SerialName("solved") Solved("Solved"),
    @SerialName("closed") Closed("Closed");

    val isDone: Boolean get() = this == Solved || this == Closed
}

@Serializable
enum class Priority(val title: String, val rank: Int) {
    @SerialName("urgent") Urgent("Urgent", 3),
    @SerialName("high") High("High", 2),
    @SerialName("normal") Normal("Normal", 1),
    @SerialName("low") Low("Low", 0),
}

@Serializable
enum class Severity(val title: String, val short: String) {
    @SerialName("sev1") Sev1("Sev 1", "S1"),
    @SerialName("sev2") Sev2("Sev 2", "S2"),
    @SerialName("sev3") Sev3("Sev 3", "S3"),
    @SerialName("sev4") Sev4("Sev 4", "S4"),
}

@Serializable
enum class Channel(val title: String) {
    @SerialName("email") Email("Email"),
    @SerialName("chat") Chat("Chat"),
    @SerialName("api") Api("API"),
    @SerialName("portal") Portal("Portal"),
    @SerialName("phone") Phone("Phone"),
    @SerialName("whatsapp") Whatsapp("WhatsApp"),
}

@Serializable
data class ContactRef(
    val id: String,
    val email: String? = null,
    val name: String = "",
    @SerialName("avatar_url") val avatarUrl: String? = null,
) {
    val displayName: String get() = name.ifEmpty { email ?: "Unknown" }
}

@Serializable
data class TicketSla(
    @SerialName("policy_id") val policyId: String? = null,
    @SerialName("first_response_due_at") val firstResponseDueAt: String? = null,
    @SerialName("resolution_due_at") val resolutionDueAt: String? = null,
    val breached: Boolean = false,
)

@Serializable
data class Csat(val score: Int = 0, val comment: String? = null)

@Serializable
data class TicketSkill(val id: String, val name: String = "")

@Serializable
data class Ticket(
    val id: String,
    val number: Int = 0,
    val alias: String? = null,
    val subject: String = "",
    val status: TicketStatus = TicketStatus.Open,
    val priority: Priority = Priority.Normal,
    val severity: Severity? = null,
    val channel: Channel = Channel.Email,
    @SerialName("mailbox_id") val mailboxId: String? = null,
    /** The address of ours the first email was written to; the reply's default From when it is one of the mailbox's aliases. */
    @SerialName("received_at") val receivedAt: String = "",
    /** The address an agent chose to answer from: an alias, `""` for the mailbox's own address, null to follow [receivedAt]. */
    @SerialName("reply_alias") val replyAlias: String? = null,
    @SerialName("brand_id") val brandId: String? = null,
    val contact: ContactRef? = null,
    val assignee: UserRef? = null,
    @SerialName("team_id") val teamId: String? = null,
    val tags: List<TagRef> = emptyList(),
    @SerialName("required_skills") val requiredSkills: List<TicketSkill> = emptyList(),
    val fields: JsonObject = JsonObject(emptyMap()),
    val sla: TicketSla? = null,
    @SerialName("first_responded_at") val firstRespondedAt: String? = null,
    @SerialName("solved_at") val solvedAt: String? = null,
    @SerialName("snoozed_until") val snoozedUntil: String? = null,
    @SerialName("last_message_at") val lastMessageAt: String? = null,
    @SerialName("last_customer_message_at") val lastCustomerMessageAt: String? = null,
    @SerialName("waiting_since") val waitingSince: String? = null,
    @SerialName("last_message_preview") val lastMessagePreview: String = "",
    @SerialName("message_count") val messageCount: Int = 0,
    val spam: Boolean = false,
    val csat: Csat? = null,
    val custom: JsonObject = JsonObject(emptyMap()),
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
) {
    val displaySubject: String get() = subject.ifEmpty { "(no subject)" }
    val contactName: String get() = contact?.displayName ?: "Unknown"
    val aiHandedOff: Boolean get() = custom["ai_handoff"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content == "true" } == true
}

@Serializable
data class TeamCount(val open: Int = 0, val unassigned: Int = 0)

/** One inbox's folders, `pending` with on hold. */
@Serializable
data class MailboxCount(val unassigned: Int = 0, val mine: Int = 0, val open: Int = 0, val pending: Int = 0)

@Serializable
data class TicketCounts(
    val unassigned: Int = 0,
    val mine: Int = 0,
    val open: Int = 0,
    val pending: Int = 0,
    @SerialName("on_hold") val onHold: Int = 0,
    val solved: Int = 0,
    val spam: Int = 0,
    val views: Map<String, Int> = emptyMap(),
    val teams: Map<String, TeamCount> = emptyMap(),
    @SerialName("my_teams") val myTeams: TeamCount? = null,
    val mailboxes: Map<String, MailboxCount> = emptyMap(),
)

@Serializable
data class FieldFilter(val key: String, val op: String = "is", val value: String = "")

@Serializable
data class TicketFilters(
    val status: List<String>? = null,
    val priority: List<String>? = null,
    val severity: List<String>? = null,
    val assignee: String? = null,
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("mailbox_id") val mailboxId: String? = null,
    val tag: String? = null,
    val channel: String? = null,
    val q: String? = null,
    val fields: List<FieldFilter>? = null,
    @SerialName("received_at") val receivedAt: String? = null,
    @SerialName("brand_id") val brandId: String? = null,
    @SerialName("widget_id") val widgetId: String? = null,
    @SerialName("team_not") val teamNot: String? = null,
    @SerialName("mailbox_not") val mailboxNot: String? = null,
    @SerialName("contact_not") val contactNot: String? = null,
    @SerialName("company_not") val companyNot: String? = null,
    @SerialName("tag_not") val tagNot: String? = null,
    val untagged: Boolean? = null,
    @SerialName("channel_not") val channelNot: List<String>? = null,
)

@Serializable
data class ViewIcon(val kind: String = "", val value: String = "", val color: String? = null)

@Serializable
data class SavedView(
    val id: String,
    val name: String = "",
    val shared: Boolean? = null,
    val filters: TicketFilters? = null,
    val position: Int? = null,
    @SerialName("team_id") val teamId: String? = null,
    val section: String? = null,
    val icon: ViewIcon? = null,
)

@Serializable
data class SavedReply(
    val id: String,
    val title: String = "",
    val shortcut: String? = null,
    @SerialName("body_html") val bodyHtml: String = "",
)

@Serializable
data class Attachment(
    val id: String,
    val filename: String = "",
    @SerialName("content_type") val contentType: String = "",
    @SerialName("size_bytes") val sizeBytes: Int = 0,
    val inline: Boolean = false,
    val url: String = "",
) {
    val isImage: Boolean get() = contentType.startsWith("image/")
}

@Serializable
data class BotRef(
    val id: String = "",
    val name: String = "",
    @SerialName("avatar_url") val avatarUrl: String = "",
    @SerialName("look_kind") val lookKind: String = "",
    val emoji: String = "",
)

@Serializable
data class MessageAuthor(val type: String = "", val user: UserRef? = null, val contact: ContactRef? = null, val bot: BotRef? = null)

@Serializable
data class MessageFromAccount(@SerialName("account_id") val accountId: String = "", val email: String = "", @SerialName("reply_to") val replyTo: String = "")

@Serializable
enum class MessageKind {
    @SerialName("reply") Reply,
    @SerialName("note") Note,
}

@Serializable
data class Message(
    val id: String,
    @SerialName("ticket_id") val ticketId: String = "",
    val kind: MessageKind = MessageKind.Reply,
    val direction: String = "",
    val author: MessageAuthor = MessageAuthor(),
    @SerialName("body_html") val bodyHtml: String = "",
    @SerialName("body_text") val bodyText: String = "",
    @SerialName("has_quoted") val hasQuoted: Boolean = false,
    val subject: String = "",
    @SerialName("from_email") val fromEmail: String = "",
    @SerialName("from_name") val fromName: String = "",
    val to: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    @SerialName("delivery_status") val deliveryStatus: String = "",
    @SerialName("delivery_error") val deliveryError: String = "",
    val ai: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("thread_id") val threadId: String? = null,
    @SerialName("edited_at") val editedAt: String? = null,
    @SerialName("from_account") val fromAccount: MessageFromAccount? = null,
    val bcc: List<String> = emptyList(),
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("sent_as_reply_id") val sentAsReplyId: String? = null,
    /** Where a reply to this inbound email goes instead of [fromEmail] (a Reply-To at the sender's own organisation); empty otherwise. */
    @SerialName("reply_address") val replyAddress: String = "",
    /** An inbound email whose From failed sender authentication: it never changes who a reply reaches. */
    @SerialName("auth_failed") val authFailed: Boolean = false,
) {
    /** A deleted message, or a note sent as a reply: a marker the app does not show. */
    val isHidden: Boolean get() = deletedAt != null || sentAsReplyId != null
    /** An event copy that left members out (a chat reply arrives customer-safe): it carries no author. */
    val isPartial: Boolean get() = author.type.isEmpty() && author.user == null && author.contact == null && author.bot == null
    val isNote: Boolean get() = kind == MessageKind.Note
    val isInbound: Boolean get() = direction == "inbound"
    /** A reply shown before the server has answered. */
    val isLocal: Boolean get() = id.startsWith("tmp-")
    val authorName: String
        get() = author.bot?.name?.takeIf { (ai || author.type == "api") && it.isNotEmpty() }
            ?: author.user?.displayName?.takeIf { author.user.name.isNotEmpty() || author.user.email != null }
            ?: author.contact?.displayName ?: fromName.ifEmpty { fromEmail }
}

@Serializable
data class ActivityActor(val type: String = "", val user: UserRef? = null)

@Serializable
data class Activity(
    val id: String,
    @SerialName("ticket_id") val ticketId: String = "",
    val actor: ActivityActor = ActivityActor(),
    val type: String = "",
    val data: JsonElement = JsonNull,
    @SerialName("created_at") val createdAt: String? = null,
) {
    val isAi: Boolean get() = actor.type == "ai"
}

/** An event copy merged into the stored one, keeping the members the event left out. */
fun Message.merged(with: Message): Message {
    if (!with.isPartial) return with
    return with.copy(
        to = with.to.ifEmpty { to }, cc = with.cc.ifEmpty { cc }, attachments = with.attachments.ifEmpty { attachments },
        author = if (with.author.user == null && with.author.contact == null && with.author.bot == null) author else with.author,
        fromEmail = with.fromEmail.ifEmpty { fromEmail }, threadId = with.threadId ?: threadId,
    )
}
