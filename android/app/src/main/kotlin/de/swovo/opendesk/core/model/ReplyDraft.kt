package de.swovo.opendesk.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A reply the member scheduled: when it goes, and what it carries (contracts/api.md "Reply drafts"). */
@Serializable
data class ReplySchedule(
    @SerialName("send_at") val sendAt: String = "",
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val status: String? = null,
    @SerialName("mailbox_id") val mailboxId: String = "",
)

/** The member's own unsent reply on a ticket. Only the scheduling of it is used here: a plain draft is the sealed local one (`DraftStore`). */
@Serializable
data class ReplyDraft(
    @SerialName("ticket_id") val ticketId: String = "",
    @SerialName("body_html") val bodyHtml: String = "",
    val attachments: List<Attachment> = emptyList(),
    @SerialName("updated_at") val updatedAt: String = "",
    /** Null: the customer's reply address. */
    val to: List<String>? = null,
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    @SerialName("mailbox_id") val mailboxId: String? = null,
    @SerialName("from_account") val fromAccount: MessageFromAccount? = null,
    val schedule: ReplySchedule? = null,
    @SerialName("send_error") val sendError: String = "",
) {
    val scheduled: Boolean get() = schedule != null

    /** Why a scheduled send did not go out, in plain words; null when it did not fail. */
    val error: String? get() = ScheduleError.words(sendError)
}

@Serializable
data class ReplyDraftEnvelope(val draft: ReplyDraft? = null)

/** The words for a scheduled reply that did not go out (`send_error`) and for a refused schedule. */
object ScheduleError {
    /** One sentence for each code the server names; none for no error; a code this app does not know still gets a sentence. */
    fun words(code: String): String? = when (code) {
        "" -> null
        "merged" -> "The ticket was merged into another, so the reply was not sent."
        "not_visible" -> "The ticket is gone or you can no longer see it, so the reply was not sent."
        "cannot_send_from" -> "You can no longer send from this address, so the reply was not sent. Pick another address and send it again."
        "member_gone" -> "You can no longer reply on this ticket, so the reply was not sent."
        "refused" -> "The reply could no longer be sent as it was written when it was due. Check it and send it again."
        "failed" -> "The scheduled reply could not be sent. Send it again."
        else -> "The scheduled reply was not sent."
    }

    /** What a refused schedule or send-now says; null when the code has no words of its own here. */
    fun refusal(code: String?): String? = when (code) {
        "ticket_merged" -> "This ticket was merged into another, so a reply cannot be scheduled or sent from it."
        else -> null
    }
}
