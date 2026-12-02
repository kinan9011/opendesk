package de.swovo.opendesk.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Collab mail (contracts/collab.md "Shapes"). Memory only: nothing here is ever written to storage or saved state.
// Dates stay the server's RFC 3339 strings, as the other models; every member the screens can live without has a default.

@Serializable
data class MailAudience(
    val everyone: Boolean = false,
    @SerialName("team_ids") val teamIds: List<String> = emptyList(),
    @SerialName("user_ids") val userIds: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = !everyone && teamIds.isEmpty() && userIds.isEmpty()
}

@Serializable
data class MailAddress(val name: String = "", val email: String = "") {
    val display: String get() = name.ifEmpty { email }
    val short: String get() = name.substringBefore(' ').ifEmpty { email.substringBefore('@') }
}

@Serializable
enum class MailProvider {
    @SerialName("google") Google,
    @SerialName("microsoft") Microsoft,
    @SerialName("imap") Imap,
}

@Serializable
data class MailIdentity(
    val id: String? = null,
    val email: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("signature_html") val signatureHtml: String = "",
    val primary: Boolean = false,
    @SerialName("default") val isDefault: Boolean = false,
    @SerialName("can_send") val canSend: Boolean = true,
    @SerialName("from_name") val fromName: String = "",
    @SerialName("filled_signature_html") val filledSignatureHtml: String? = null,
    @SerialName("reply_to") val replyTo: String = "",
) {
    val signature: String get() = filledSignatureHtml ?: signatureHtml
}

@Serializable
data class MailCategory(val key: String, val name: String = "", val description: String = "", val color: String = "gray") {
    val isPrimary: Boolean get() = key == PRIMARY
    companion object { const val PRIMARY = "primary" }
}

@Serializable
data class MailAccountCategories(
    val enabled: Boolean = false,
    val categories: List<MailCategory> = emptyList(),
    val source: String = "none",
    val mode: String = "follow",
    val engine: String = "local",
    val locked: Boolean = false,
) {
    val syncsGmail: Boolean get() = engine == "gmail"
}

@Serializable
data class MailAccount(
    val id: String,
    val provider: MailProvider = MailProvider.Imap,
    val email: String = "",
    val name: String = "",
    @SerialName("display_name") val displayName: String = "",
    val color: String = "gray",
    val owner: UserRef? = null,
    val visibility: String = "private",
    @SerialName("shared_with") val sharedWith: MailAudience = MailAudience(),
    @SerialName("signature_html") val signatureHtml: String = "",
    val status: String = "active",
    val reconnect: Boolean = false,
    @SerialName("last_error") val lastError: String = "",
    @SerialName("can_manage") val canManage: Boolean = false,
    val unread: Int = 0,
    val identities: List<MailIdentity> = emptyList(),
    @SerialName("default_from") val defaultFrom: String = "",
    @SerialName("handling_enabled") val handlingEnabled: Boolean = false,
    @SerialName("reply_all") val replyAll: Boolean = false,
    val categories: MailAccountCategories? = null,
) {
    val label: String get() = name.ifEmpty { email }
    val isPrivate: Boolean get() = visibility != "shared"
    /** Done, Needs action and Snooze apply: shared with handling on. */
    val handles: Boolean get() = handlingEnabled && !isPrivate
    val addresses: Set<String> get() = (listOf(email) + identities.map { it.email }).map { it.lowercase() }.filter { it.isNotEmpty() }.toSet()
    val inboxCategories: List<MailCategory> get() = categories?.takeIf { it.enabled && it.categories.size > 1 }?.categories.orEmpty()
}

/** The account as a conversation carries it (also for one shared on its own, which the person has no account row for). */
@Serializable
data class MailThreadAccount(
    val id: String,
    val email: String = "",
    val name: String = "",
    @SerialName("display_name") val displayName: String = "",
    val color: String = "gray",
    val provider: MailProvider = MailProvider.Imap,
    @SerialName("signature_html") val signatureHtml: String = "",
    val identities: List<MailIdentity> = emptyList(),
    @SerialName("default_from") val defaultFrom: String = "",
    @SerialName("reply_all") val replyAll: Boolean = false,
) {
    val label: String get() = name.ifEmpty { email }
    val addresses: Set<String> get() = (listOf(email) + identities.map { it.email }).map { it.lowercase() }.filter { it.isNotEmpty() }.toSet()
}

@Serializable
enum class MailFolderRole {
    @SerialName("inbox") Inbox, @SerialName("sent") Sent, @SerialName("drafts") Drafts, @SerialName("archive") Archive,
    @SerialName("trash") Trash, @SerialName("spam") Spam, @SerialName("starred") Starred, @SerialName("important") Important,
    @SerialName("all") All, @SerialName("other") Other,
}

@Serializable
data class MailFolder(
    val id: String,
    @SerialName("account_id") val accountId: String = "",
    val name: String = "",
    val path: String = "",
    val role: MailFolderRole? = null,
    val kind: String = "folder",
    val unread: Int = 0,
    val total: Int = 0,
    val color: String? = null,
    @SerialName("can_rename") val canRename: Boolean = false,
) {
    val isLabel: Boolean get() = kind == "label"
    val isCustom: Boolean get() = role == null || role == MailFolderRole.Other
}

@Serializable
data class MailThread(
    val id: String,
    @SerialName("account_id") val accountId: String = "",
    val subject: String = "",
    val snippet: String = "",
    val participants: List<MailAddress> = emptyList(),
    @SerialName("last_message_at") val lastMessageAt: String = "",
    @SerialName("message_count") val messageCount: Int = 1,
    val unread: Boolean = false,
    val starred: Boolean = false,
    @SerialName("has_attachments") val hasAttachments: Boolean = false,
    @SerialName("folder_ids") val folderIds: List<String> = emptyList(),
    val shared: Boolean = false,
    val assignees: List<UserRef> = emptyList(),
    @SerialName("comment_count") val commentCount: Int = 0,
    @SerialName("to_address") val toAddress: String? = null,
    @SerialName("needs_action") val needsAction: Boolean = false,
    @SerialName("snoozed_until") val snoozedUntil: String? = null,
    val category: String? = null,
) {
    val displaySubject: String get() = subject.ifEmpty { "(no subject)" }
}

@Serializable
data class MailAttachment(
    val id: String,
    val filename: String = "",
    @SerialName("content_type") val contentType: String = "application/octet-stream",
    val size: Int = 0,
    val inline: Boolean = false,
    @SerialName("content_id") val contentId: String = "",
    val url: String = "",
) {
    val isImage: Boolean get() = contentType.startsWith("image/")
}

@Serializable
data class MailMessage(
    val id: String,
    @SerialName("thread_id") val threadId: String = "",
    @SerialName("account_id") val accountId: String = "",
    @SerialName("message_id") val messageId: String = "",
    val from: MailAddress = MailAddress(),
    val to: List<MailAddress> = emptyList(),
    val cc: List<MailAddress> = emptyList(),
    val bcc: List<MailAddress> = emptyList(),
    @SerialName("reply_to") val replyTo: List<MailAddress> = emptyList(),
    val subject: String = "",
    val snippet: String = "",
    @SerialName("body_html") val bodyHtml: String = "",
    @SerialName("body_text") val bodyText: String = "",
    @SerialName("sent_at") val sentAt: String = "",
    val unread: Boolean = false,
    val starred: Boolean = false,
    val draft: Boolean = false,
    @SerialName("folder_ids") val folderIds: List<String> = emptyList(),
    val attachments: List<MailAttachment> = emptyList(),
    @SerialName("sent_by") val sentBy: UserRef? = null,
    @SerialName("draft_id") val draftId: String? = null,
    @SerialName("in_reply_to_id") val inReplyToId: String? = null,
    @SerialName("own_address") val ownAddress: String? = null,
    @SerialName("drafted_by_ai") val draftedByAi: String? = null,
) {
    val files: List<MailAttachment> get() = attachments.filter { !it.inline }
}

@Serializable
data class MailCommentQuote(val author: UserRef? = null, val excerpt: String = "")

@Serializable
data class MailComment(
    val id: String,
    @SerialName("thread_id") val threadId: String = "",
    val author: UserRef? = null,
    @SerialName("body_html") val bodyHtml: String = "",
    val mentions: List<String> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("reply_to") val replyTo: String? = null,
    val parent: MailCommentQuote? = null,
    @SerialName("parent_deleted") val parentDeleted: Boolean = false,
)

@Serializable
data class MailTicketLink(val id: String, val number: Int = 0, val subject: String = "")

@Serializable
data class MailThreadDetail(
    val thread: MailThread,
    val account: MailThreadAccount,
    val messages: List<MailMessage> = emptyList(),
    val comments: List<MailComment> = emptyList(),
    val shares: MailAudience = MailAudience(),
    @SerialName("can_act") val canAct: Boolean = false,
    val following: Boolean = false,
    val ticket: MailTicketLink? = null,
)

@Serializable
data class MailCounts(
    val boxes: Map<String, Int> = emptyMap(),
    val accounts: Map<String, Int> = emptyMap(),
    val folders: Map<String, Int> = emptyMap(),
    val assigned: Map<String, Int> = emptyMap(),
    val addresses: Map<String, Map<String, Int>> = emptyMap(),
    val categories: Map<String, Map<String, Int>> = emptyMap(),
)

/** `GET /v1/collab`: whether Collab is available for the workspace and, when not, why (by reason, never by plan name). */
@Serializable
data class CollabStatus(val enabled: Boolean = false, val reason: String? = null, val accounts: Int = 0)

@Serializable
data class MailSidebarPrefs(@SerialName("mark_read_on_open") val markReadOnOpen: Boolean = true)

@Serializable
data class MailPersonFile(
    @SerialName("thread_id") val threadId: String = "",
    @SerialName("message_id") val messageId: String = "",
    @SerialName("sent_at") val sentAt: String = "",
    val attachment: MailAttachment,
)

@Serializable
data class MailPerson(
    val email: String,
    val name: String = "",
    val conversations: Int = 0,
    val others: Int = 0,
    @SerialName("first_at") val firstAt: String? = null,
    @SerialName("last_at") val lastAt: String? = null,
    val threads: List<MailThread> = emptyList(),
    val files: List<MailPersonFile> = emptyList(),
)

@Serializable
data class MailHeader(val name: String = "", val value: String = "")

@Serializable
data class MailMessageDetails(
    @SerialName("mailed_by") val mailedBy: String = "",
    @SerialName("signed_by") val signedBy: List<String> = emptyList(),
    val via: String = "",
    val spf: String = "",
    val dkim: String = "",
    val dmarc: String = "",
    val encryption: String = "",
    val warning: String = "",
    val headers: List<MailHeader> = emptyList(),
)

/** A box of the mail list; [spansAccounts] boxes ignore the account in view. */
enum class MailBox(val wire: String, val spansAccounts: Boolean = false, val reachesBeyondAccounts: Boolean = false, val role: MailFolderRole? = null) {
    Inbox("inbox", role = MailFolderRole.Inbox), Unread("unread"), Starred("starred"), Sent("sent", role = MailFolderRole.Sent),
    Drafts("drafts", role = MailFolderRole.Drafts), Archive("archive", role = MailFolderRole.Archive), Trash("trash", role = MailFolderRole.Trash),
    Spam("spam", role = MailFolderRole.Spam), All("all"), Shared("shared", true, true), Assigned("assigned", false, true),
    Mentions("mentions", true, true), Snoozed("snoozed", true, true), NeedsAction("needs_action", true, true);

    companion object { fun of(wire: String?): MailBox? = entries.firstOrNull { it.wire == wire } }
}

enum class MailAction(val wire: String) {
    Read("read"), Unread("unread"), Star("star"), Unstar("unstar"), Archive("archive"), Inbox("inbox"), Trash("trash"), Spam("spam"),
    NotSpam("not_spam"), Move("move"), Label("label"), Unlabel("unlabel"), Done("done"), NeedsAction("needs_action"), Snooze("snooze"), Categorize("categorize");

    /** The action that undoes this one, where there is one. */
    val undo: MailAction? get() = when (this) {
        Archive, Trash, Spam -> Inbox
        Read -> Unread
        Unread -> Read
        Star -> Unstar
        Unstar -> Star
        Done -> NeedsAction
        NeedsAction -> Done
        else -> null
    }
}

/**
 * The file view the shared download and share code works on. Its id names the message and the place in it (`<message>-<index>`, the
 * index the signed link uses), so two messages' first attachments never share a folder on disk; null when that is not a plain id.
 */
fun MailMessage.attachmentFor(a: MailAttachment): Attachment? {
    val index = attachments.indexOf(a).takeIf { it >= 0 } ?: return null
    val id = "$id-$index"
    return if (de.swovo.opendesk.core.support.Ids.ok(id)) Attachment(id = id, filename = a.filename, contentType = a.contentType, sizeBytes = a.size, inline = a.inline, url = a.url) else null
}
