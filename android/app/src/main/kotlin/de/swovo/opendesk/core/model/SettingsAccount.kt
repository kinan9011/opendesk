package de.swovo.opendesk.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The workspace profile customers see on a reply: one line each (80, 40, 40 characters). The signature is rich text and is edited on the web. */
@Serializable
data class MemberProfile(
    val title: String = "",
    val phone: String = "",
    val pronouns: String = "",
    @SerialName("signature_html") val signatureHtml: String = "",
) {
    companion object {
        const val TITLE_MAX = 80
        const val PHONE_MAX = 40
        const val PRONOUNS_MAX = 40
    }
}

@Serializable
data class NotificationChannels(val email: Boolean = false, val push: Boolean = false, val desktop: Boolean = false)

@Serializable
data class NotificationTypePrefs(
    val type: String,
    val group: String = "",
    val email: Boolean = false,
    val push: Boolean = false,
    val desktop: Boolean = false,
    val defaults: NotificationChannels? = null,
    val urgent: Boolean = false,
)

@Serializable
data class NotificationTeamPref(val id: String, val name: String = "", val notify: Boolean = true)

/** `GET /v1/me/notification-preferences`: channels per type for this workspace, the email schedule and the pause for the account. */
@Serializable
data class NotificationPrefs(
    @SerialName("email_cadence") val emailCadence: String = "instant",
    @SerialName("digest_hour") val digestHour: Int = 9,
    val timezone: String = "UTC",
    @SerialName("paused_until") val pausedUntil: String? = null,
    val email: String = "",
    @SerialName("email_verified") val emailVerified: Boolean = true,
    @SerialName("unsubscribed_at") val unsubscribedAt: String? = null,
    val types: List<NotificationTypePrefs> = emptyList(),
    val teams: List<NotificationTeamPref> = emptyList(),
) {
    companion object {
        val CADENCES = listOf("instant" to "Right away", "hourly" to "Hourly", "daily" to "Once a day", "off" to "Never")
    }
}

enum class NotifChannel(val wire: String, val label: String) { Email("email", "Email"), Push("push", "Phone"), Desktop("desktop", "Desktop") }

fun NotificationTypePrefs.on(channel: NotifChannel): Boolean = when (channel) { NotifChannel.Email -> email; NotifChannel.Push -> push; NotifChannel.Desktop -> desktop }
fun NotificationTypePrefs.with(channel: NotifChannel, value: Boolean): NotificationTypePrefs = when (channel) {
    NotifChannel.Email -> copy(email = value); NotifChannel.Push -> copy(push = value); NotifChannel.Desktop -> copy(desktop = value)
}

/** The words for a notification type, from the contract's table (a type this app does not know is shown by its own name, tidied). */
object NotificationTypeNames {
    private val names = mapOf(
        "assigned" to "Assigned to you", "mentioned" to "Mentioned", "sla_breached" to "SLA breached", "new_ticket" to "New unassigned ticket",
        "customer_replied" to "Customer replied", "thread_replied" to "Side conversation answered", "scheduled_reply_failed" to "Scheduled reply failed", "reply_not_delivered" to "Replies not delivered",
        "ai_handoff" to "AI handed a ticket over", "team_joined" to "Joined a team", "ai_cap_reached" to "AI monthly cap reached", "ai_key_failed" to "AI key failed",
        "ai_balance_low" to "AI balance low", "ai_balance_out" to "AI balance used up", "auto_recharge_failed" to "Auto-recharge failed", "import_finished" to "Import finished",
        "support_channel_unhealthy" to "Support channel unhealthy", "collab_assigned" to "Mail conversation assigned", "collab_mention" to "Mentioned in mail",
        "wiki_mention" to "Mentioned in the wiki", "wiki_reminder" to "Wiki reminder", "wiki_comment" to "Wiki comments",
    )
    private val groups = mapOf("tickets" to "Tickets", "team" to "Teams", "mail" to "Mail", "wiki" to "Wiki", "ai_billing" to "AI and billing", "workspace" to "Workspace")

    fun type(type: String): String = names[type] ?: type.replace('_', ' ').replaceFirstChar { it.uppercase() }.take(60)
    fun group(group: String): String = groups[group] ?: group.replace('_', ' ').replaceFirstChar { it.uppercase() }.take(40)
}

/** A saved reply as the settings list edits it (`GET /v1/saved-replies`). The body is stored as HTML and edited as plain text. */
@Serializable
data class SavedReplyItem(
    val id: String,
    val title: String = "",
    val shortcut: String? = null,
    @SerialName("body_html") val bodyHtml: String = "",
    @SerialName("team_id") val teamId: String? = null,
)

@Serializable
data class Invitation(
    val id: String,
    val email: String = "",
    val role: Role = Role.Agent,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
)

/** `POST /v1/invitations/{id}/link`: the invitation's link, which signs someone in as the invited person: a secret, shown once. */
@Serializable
data class InvitationLink(
    @Serializable(de.swovo.opendesk.core.support.SecretSerializer::class) val url: de.swovo.opendesk.core.support.Secret,
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class TeamMemberRole(@SerialName("user_id") val userId: String, val role: String = "member")

/** A team as the settings edit it (`contracts/teams.md`): the colour, signature, hours and assignment rules stay on the web. */
@Serializable
data class TeamFull(
    val id: String,
    val name: String = "",
    val description: String = "",
    val private: Boolean = false,
    val members: List<TeamMemberRole> = emptyList(),
    @SerialName("member_ids") val memberIds: List<String> = emptyList(),
) {
    /** Every member's id with a role, from `members` (or `member_ids` as plain members for an older answer). */
    val roles: List<TeamMemberRole> get() = members.ifEmpty { memberIds.map { TeamMemberRole(it) } }
}

@Serializable
data class BillingLimits(@SerialName("max_mailboxes") val maxMailboxes: Int = 0, @SerialName("max_members") val maxMembers: Int = 0)

@Serializable
data class BillingUsage(val mailboxes: Int = 0, val members: Int = 0)

@Serializable
data class AiBalance(
    val unlimited: Boolean = false,
    @SerialName("monthly_usd") val monthlyUsd: Double = 0.0,
    @SerialName("used_usd") val usedUsd: Double = 0.0,
    @SerialName("purchased_usd") val purchasedUsd: Double = 0.0,
    @SerialName("remaining_usd") val remainingUsd: Double = 0.0,
    @SerialName("period_end") val periodEnd: String? = null,
)

@Serializable
data class AutoRecharge(
    val enabled: Boolean = false,
    @SerialName("threshold_usd") val thresholdUsd: Double = 0.0,
    @SerialName("amount_usd") val amountUsd: Double = 0.0,
    @SerialName("monthly_limit_usd") val monthlyLimitUsd: Double = 0.0,
)

@Serializable
data class PaymentMethod(val brand: String = "", val last4: String = "")

/** `GET /v1/billing`: every figure is the API's; nothing is computed or gated here. */
@Serializable
data class Billing(
    val plan: String = "",
    @SerialName("billing_enabled") val billingEnabled: Boolean = false,
    val status: String = "none",
    val interval: String = "month",
    val seats: Int = 0,
    @SerialName("billed_seats") val billedSeats: Int = 0,
    @SerialName("current_period_end") val currentPeriodEnd: String? = null,
    @SerialName("cancel_at_period_end") val cancelAtPeriodEnd: Boolean = false,
    val limits: BillingLimits = BillingLimits(),
    val usage: BillingUsage = BillingUsage(),
    val ai: AiBalance = AiBalance(),
    @SerialName("auto_recharge") val autoRecharge: AutoRecharge? = null,
    @SerialName("payment_method") val paymentMethod: PaymentMethod? = null,
)

/** One invoice as text: its Stripe links are never opened by the app. */
@Serializable
data class Invoice(
    val id: String,
    val number: String = "",
    val created: String = "",
    val total: Long = 0,
    val currency: String = "",
    val status: String = "",
    val kind: String = "",
    val description: String = "",
)

@Serializable
data class InvoiceList(val data: List<Invoice> = emptyList())
