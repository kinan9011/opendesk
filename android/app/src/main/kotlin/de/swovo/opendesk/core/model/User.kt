package de.swovo.opendesk.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class User(
    val id: String,
    val email: String = "",
    val name: String = "",
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("avatar_source") val avatarSource: String? = null,
    @SerialName("email_verified") val emailVerified: Boolean? = null,
    @SerialName("totp_enabled") val totpEnabled: Boolean? = null,
    /** The clock times are shown in: "auto", "12h" or "24h". */
    @SerialName("time_format") val timeFormat: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
) {
    val displayName: String get() = name.ifEmpty { email }
}

@Serializable
data class UserRef(
    val id: String,
    val name: String = "",
    val email: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
) {
    val displayName: String get() = name.ifEmpty { email ?: "Someone" }
}

@Serializable
data class DisplayOverride(val label: String? = null, val color: String? = null, val hidden: Boolean? = null)

@Serializable
data class WorkspaceSettings(
    @SerialName("brand_color") val brandColor: String? = null,
    val timezone: String? = null,
    @SerialName("status_labels") val statusLabels: Map<String, DisplayOverride>? = null,
    @SerialName("priority_labels") val priorityLabels: Map<String, DisplayOverride>? = null,
    @SerialName("send_and_finish_button") val sendAndFinishButton: Boolean? = null,
    @SerialName("collab_ticket_replies") val collabTicketReplies: Boolean? = null,
    @SerialName("collab_ticket_reply_to") val collabTicketReplyTo: String? = null,
    @SerialName("undo_send_seconds") val undoSendSeconds: Int? = null,
    @SerialName("undo_send_chat_seconds") val undoSendChatSeconds: Int? = null,
    @SerialName("tickets_enabled") val ticketsEnabled: Boolean? = null,
    @SerialName("pages_enabled") val pagesEnabled: Boolean? = null,
    @SerialName("mail_enabled") val mailEnabled: Boolean? = null,
    @SerialName("agent_online_time") val agentOnlineTime: Boolean? = null,
    @SerialName("message_delete") val messageDelete: String? = null,
)

@Serializable
data class Workspace(
    val id: String,
    val name: String = "",
    val slug: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val settings: WorkspaceSettings? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("mail_available") val mailAvailable: Boolean? = null,
) {
    /** What the workspace offers: each until it says otherwise. */
    val ticketsOn: Boolean get() = settings?.ticketsEnabled != false
    val mailOn: Boolean get() = mailAvailable != false
    val pagesOn: Boolean get() = settings?.pagesEnabled != false
}

@Serializable
data class Membership(val workspace: Workspace, val role: Role = Role.Viewer) {
    val id: String get() = workspace.id
}

@Serializable
data class Me(val user: User, val memberships: List<Membership> = emptyList())

@Serializable
data class MemberUser(
    val id: String,
    val name: String = "",
    val email: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
)

@Serializable
data class Member(
    val user: MemberUser,
    val role: Role = Role.Viewer,
    val availability: Availability? = null,
    val presence: Availability? = null,
    @SerialName("open_tickets") val openTickets: Int? = null,
    @SerialName("last_seen_at") val lastSeenAt: String? = null,
    /** An agent's own delete rule over the workspace's (`null` follows the workspace). */
    @SerialName("message_delete") val messageDelete: String? = null,
) {
    val id: String get() = user.id
}
