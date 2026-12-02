package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.files.AttachmentPolicy
import de.swovo.opendesk.core.files.AttachmentUploader
import de.swovo.opendesk.core.files.UploadResult
import de.swovo.opendesk.core.model.ContactSummary
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.ReplyAddress
import de.swovo.opendesk.core.model.SavedReply
import de.swovo.opendesk.core.model.SearchResults
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.support.HtmlText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

sealed interface Recipient {
    val display: String
    data class Known(val contact: ContactSummary) : Recipient { override val display get() = contact.displayName }
    data class Address(val email: String) : Recipient { override val display get() = email }
}

data class NewTicketState(
    /** Email the customer (a reply) or log the contact internally (a note). */
    val asReply: Boolean = true,
    val recipient: Recipient? = null,
    val subject: String = "",
    val body: String = "",
    val mailboxId: String? = null,
    val priority: Priority = Priority.Normal,
    val assigneeId: String? = null,
    /** `null`: the inbox's team; "none": no team; an id: that team. */
    val teamChoice: String? = null,
    val tags: List<String> = emptyList(),
    val attachments: List<AttachmentItem> = emptyList(),
    val mailboxes: List<ReplyAddress> = emptyList(),
    val contacts: List<ContactSummary> = emptyList(),
    val past: List<Ticket> = emptyList(),
    val creating: Boolean = false,
    val error: String? = null,
) {
    val mailbox: ReplyAddress? get() = mailboxes.firstOrNull { it.id == mailboxId }
    val teamId: String? get() = when (teamChoice) { null -> mailbox?.teamId; "none" -> null; else -> teamChoice }
    val cannotSend: Boolean get() = asReply && mailbox?.canSend == false
    val uploading: Boolean get() = attachments.any { it.uploading }
    val isDirty: Boolean get() = recipient != null || subject.isNotEmpty() || body.isNotEmpty() || tags.isNotEmpty() || attachments.isNotEmpty()

    /** What stops the ticket from being created, as a person-facing line; null when it can go. */
    val problem: String?
        get() = when {
            recipient == null -> "Add a recipient."
            subject.isBlank() -> "Add a subject."
            body.isBlank() -> "Write a message."
            cannotSend -> "This address can't send email yet. Pick another, or ask an admin to connect a way to send."
            uploading -> "Wait for the files to finish uploading."
            else -> null
        }
}

/** The new-ticket form (`POST /v1/tickets`), as iOS `NewTicketStore`: the text stays typed text, sent escaped, with one idempotency key per attempt. */
class NewTicketStore(
    private val scope: CoroutineScope,
    private val uploader: (ApiClient) -> AttachmentUploader? = { null },
    private val debounceMs: Long = 220,
    private val newKey: () -> String = { UUID.randomUUID().toString() },
) {
    private val mutable = MutableStateFlow(NewTicketState())
    val state: StateFlow<NewTicketState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var contactJob: Job? = null
    private var attempt: String? = null

    fun start(api: ApiClient, me: String?, mailboxes: List<ReplyAddress>) {
        this.api = api
        attempt = null
        val usable = mailboxes.filter { it.status != "disabled" }
        mutable.value = NewTicketState(assigneeId = me, mailboxes = usable, mailboxId = (usable.firstOrNull { it.status == "active" && it.canSend } ?: usable.firstOrNull())?.id)
    }

    fun stop() { contactJob?.cancel(); api = null; mutable.value = NewTicketState() }

    fun update(change: (NewTicketState) -> NewTicketState) { attempt = null; mutable.update(change) }

    fun setRecipient(recipient: Recipient?) {
        update { it.copy(recipient = recipient, contacts = emptyList(), past = emptyList()) }
        val known = (recipient as? Recipient.Known)?.contact ?: return
        val client = api ?: return
        scope.launch {
            val page = runCatching { client.get<Page<Ticket>>("v1/contacts/${known.id}/tickets", mapOf("limit" to "5")) }.getOrNull() ?: return@launch
            mutable.update { s -> if ((s.recipient as? Recipient.Known)?.contact?.id == known.id) s.copy(past = page.data) else s }
        }
    }

    /** Searches contacts as the person types an address or a name. */
    fun searchContacts(text: String) {
        contactJob?.cancel()
        val query = text.trim()
        if (query.isEmpty()) { mutable.update { it.copy(contacts = emptyList()) }; return }
        contactJob = scope.launch {
            delay(debounceMs)
            val client = api ?: return@launch
            val hits = try { client.get<SearchResults>("v1/search", mapOf("q" to query)).contacts } catch (c: CancellationException) { throw c } catch (_: Exception) { emptyList() }
            mutable.update { it.copy(contacts = hits) }
        }
    }

    /** A typed address, accepted as a new contact. */
    fun useAddress(text: String): Boolean {
        val address = text.trim()
        if (!isEmail(address)) return false
        setRecipient(Recipient.Address(address))
        return true
    }

    fun insert(reply: SavedReply) {
        val text = HtmlText.toPlain(reply.bodyHtml).trim()
        if (text.isEmpty()) return
        update { it.copy(body = if (it.body.isBlank()) text else it.body.trimEnd() + "\n\n" + text) }
    }

    fun attach(uris: List<String>, describe: (String) -> Pair<String, Long?>) {
        val client = api ?: return
        val up = uploader(client) ?: return
        for (uri in uris) {
            val (name, size) = describe(uri)
            val item = AttachmentItem(UUID.randomUUID().toString(), AttachmentPolicy.cleanFilename(name), size ?: 0)
            // The limits count every file already in the form, uploading or done, so a multi-pick cannot pass them.
            val counted = mutable.value.attachments.filter { it.error == null }
            val done = counted.size
            val total = counted.sumOf { it.attachment?.sizeBytes?.toLong() ?: it.sizeBytes }
            update { it.copy(attachments = it.attachments + item) }
            scope.launch {
                val result: UploadResult? = try { up.upload(uri, done, total) } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
                val finished = when (result) {
                    is UploadResult.Done -> item.copy(attachment = result.attachment)
                    is UploadResult.Refused -> item.copy(error = result.reason.message)
                    null -> item.copy(error = "The file couldn't be uploaded.")
                }
                update { s -> s.copy(attachments = s.attachments.map { if (it.localId == item.localId) finished else it }) }
            }
        }
    }

    fun removeAttachment(localId: String) { update { s -> s.copy(attachments = s.attachments.filter { it.localId != localId }) } }

    /** Creates the ticket; null on a refusal (the line is in [NewTicketState.error]). Trying again after a failure reuses the same key. */
    suspend fun create(): Ticket? {
        val client = api ?: return null
        val s = mutable.value
        if (s.problem != null || s.creating) return null
        val key = attempt ?: newKey().also { attempt = it }
        mutable.update { it.copy(creating = true, error = null) }
        val recipient = s.recipient
        val body = jsonBody(
            "subject" to s.subject.trim(),
            "contact_id" to (recipient as? Recipient.Known)?.contact?.id,
            "contact" to (recipient as? Recipient.Address)?.let { jsonBody("email" to it.email, "name" to "") },
            // An email ticket needs its mailbox (later replies go out through it), also when it starts as a note.
            "channel" to if (s.mailboxId == null) "api" else "email", "mailbox_id" to s.mailboxId,
            "body_html" to HtmlText.fromPlain(s.body), "kind" to if (s.asReply) "reply" else "note",
            "priority" to TicketPatch.wire(s.priority), "assignee_id" to s.assigneeId, "team_id" to s.teamId,
            "status" to if (s.asReply) "pending" else "open",
            "tags" to s.tags.takeIf { it.isNotEmpty() }?.let { JsonArray(it.map(::JsonPrimitive)) },
            "attachment_ids" to s.attachments.mapNotNull { it.attachment?.id }.takeIf { it.isNotEmpty() }?.let { ids -> JsonArray(ids.map(::JsonPrimitive)) },
        )
        return try {
            val ticket: Ticket = client.post("v1/tickets", body, idempotencyKey = key)
            attempt = null
            mutable.update { it.copy(creating = false) }
            ticket
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            mutable.update { it.copy(creating = false, error = error.userMessage) }
            null
        }
    }

    companion object {
        private val EMAIL = Regex("""^[^\s@]+@[^\s@]+\.[^\s@]+$""")
        fun isEmail(text: String) = EMAIL.matches(text)
    }
}
