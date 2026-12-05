package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.Activity
import de.swovo.opendesk.core.model.Attachment
import de.swovo.opendesk.core.model.ContactDetail
import de.swovo.opendesk.core.model.HtmlResult
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.model.MessageAuthor
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.ReplyDraft
import de.swovo.opendesk.core.model.ReplyDraftEnvelope
import de.swovo.opendesk.core.model.ScheduleError
import de.swovo.opendesk.core.model.SharedDraft
import de.swovo.opendesk.core.model.SharedDraftEnvelope
import de.swovo.opendesk.core.model.SideThread
import de.swovo.opendesk.core.model.SideThreadCreated
import de.swovo.opendesk.core.model.TemplatePreview
import de.swovo.opendesk.core.model.ThreadStatus
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketLink
import de.swovo.opendesk.core.model.TicketPanel
import de.swovo.opendesk.core.model.TicketPanelData
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.TicketVariables
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.model.WhatsAppRefusal
import de.swovo.opendesk.core.model.WhatsAppTemplate
import de.swovo.opendesk.core.model.WhatsAppTicketState
import de.swovo.opendesk.core.model.WhatsAppWindow
import de.swovo.opendesk.core.model.SearchResults
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.model.merged
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.ApiRequest
import de.swovo.opendesk.core.net.UserFacing
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.support.WhatsAppTemplates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.util.UUID

/** A reply, note or thread message as the composer hands it over. The text is always escaped HTML; the client never fills `{{ }}`. */
data class OutgoingMessage(
    val kind: MessageKind,
    val html: String,
    val text: String = "",
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    /** The status the ticket takes once the reply is sent ("send and solve"). */
    val status: TicketStatus? = null,
    val mailboxId: String? = null,
    val fromNoteId: String? = null,
    val savedReplyIds: List<String> = emptyList(),
    /** Answer from one of the member's own Collab addresses (`from_account`); then the ticket's reply address is not named. */
    val fromAccount: de.swovo.opendesk.core.model.MessageFromAccount? = null,
    /** Answer from this alias of the reply address (`from_alias`); the reply address's own address resets it. */
    val fromAlias: String? = null,
    /** Who an email reply goes to when the agent chose; empty leaves it to the server (the customer's reply address). */
    val to: List<String> = emptyList(),
) {
    val attachmentIds: List<String> get() = attachments.map { it.id }
}

data class TicketState(
    val ticket: Ticket? = null,
    val messages: List<Message> = emptyList(),
    val activities: List<Activity> = emptyList(),
    val threads: List<SideThread> = emptyList(),
    val sharedDraft: SharedDraft? = null,
    val links: List<TicketLink> = emptyList(),
    val contact: ContactDetail? = null,
    val contactTickets: List<Ticket> = emptyList(),
    val variables: TicketVariables? = null,
    val panels: List<TicketPanel> = emptyList(),
    val panelData: Map<String, TicketPanelData> = emptyMap(),
    val loading: Boolean = true,
    val error: String? = null,
    /** The ticket is a 404: hidden by a private team, deleted, or never there. It is shown as gone and nothing of it is kept. */
    val gone: Boolean = false,
    /** The ticket went to the trash while it was open. */
    val removed: Boolean = false,
    /** Messages of the original email, loaded on request, by message id. */
    val originals: Map<String, String> = emptyMap(),
    /** The member's own Collab accounts, loaded once a reply could go from one (memory only, only while Collab is on). */
    val mailAccounts: List<de.swovo.opendesk.core.model.MailAccount> = emptyList(),
    /** The member's own reply on this ticket, when it is scheduled or its scheduled send failed (`GET /reply-draft`, kept live by `reply_draft.updated`). */
    val replyDraft: ReplyDraft? = null,
    /** A WhatsApp ticket's number and 24 hour window; null for any other ticket. */
    val whatsApp: WhatsAppTicketState? = null,
)

/** An address the member may answer a ticket from: one of their own Collab addresses, under a mailbox's rules. */
data class PersonalSender(val account: de.swovo.opendesk.core.model.MailAccount, val email: String, val name: String) {
    val id: String get() = account.id + "/" + email
    val label: String get() = if (name.isEmpty()) email else "$name <$email>"

    /** Whether [from] names this address. */
    fun matches(from: de.swovo.opendesk.core.model.MessageFromAccount) = account.id == from.accountId && email.equals(from.email, ignoreCase = true)

    /** Where answers go when the member leaves it at "This address": the identity's own reply-to, else the address. */
    val ownReplyTo: String get() = account.identities.firstOrNull { it.email.equals(email, ignoreCase = true) }?.replyTo?.ifEmpty { null } ?: email

    /** The signature this address adds: its own identity's, else the account's. */
    val signatureHtml: String get() = account.identities.firstOrNull { it.email.equals(email, ignoreCase = true) }?.signature?.ifEmpty { null } ?: account.signatureHtml
}

/**
 * The signature a reply adds, as plain text for the bar: the chosen personal address's, else the one the server resolved for the chosen team
 * address or alias ([TicketVariables.signatureHtml], `GET /v1/tickets/{id}/variables`). Only text is drawn, so no stored HTML is ever rendered here.
 */
fun replySignature(team: TicketVariables?, personal: PersonalSender?): String =
    de.swovo.opendesk.core.support.HtmlText.toPlain(if (personal != null) personal.signatureHtml else team?.signatureHtml.orEmpty()).trim()

/**
 * One open ticket: the conversation, what sits around it, and every change to it (iOS `TicketStore`).
 * Everything is in memory only; a `404` on any read or write makes the ticket [TicketState.gone] and drops what was held.
 * The Ollie (AI) and Collab parts of the iOS store are not here (W3).
 */
class TicketStore(
    val ticketId: String,
    private val api: ApiClient,
    private val scope: CoroutineScope,
    private val me: () -> UserRef?,
    private val clearLive: (ticketId: String, messageId: String) -> Unit = { _, _ -> },
    private val reloadMessagesMs: Long = 300,
    private val onGone: (ticketId: String) -> Unit = {},
    private val newKey: () -> String = { UUID.randomUUID().toString() },
    /** The workspace a send is for: a reply held for undo is sent in the workspace it was written in, whatever is open by then. */
    private val workspace: WorkspaceScope = WorkspaceScope.Current,
) {
    private val mutable = MutableStateFlow(TicketState())
    val state: StateFlow<TicketState> = mutable.asStateFlow()
    private val outgoing = java.util.concurrent.ConcurrentHashMap<String, OutgoingMessage>()
    private var messagesReload: Job? = null
    private val variablesAsked = java.util.concurrent.atomic.AtomicInteger()
    /** The address and alias the signature was last asked for: a reload of the ticket keeps asking for them. */
    @Volatile private var variablesChoice: Pair<String?, String?> = null to null

    private fun markGone() {
        windowWake?.cancel()
        outgoing.clear()
        mutable.value = TicketState(loading = false, gone = true)
        onGone(ticketId)
    }

    /** The ticket went to the trash: it leaves the list too. */
    private fun markRemoved() {
        mutable.update { it.copy(removed = true) }
        onGone(ticketId)
    }

    private fun Exception.isNotFound() = this is ApiError.Problem && status == 404

    /** Runs a read; a 404 is [TicketState.gone], any other failure is passed on. */
    private suspend fun <T> guarded(block: suspend () -> T): T = try {
        block()
    } catch (error: Exception) {
        if (error !is CancellationException && error.isNotFound()) markGone()
        throw error
    }

    // MARK: Personal senders (Collab)

    /** The member's Collab accounts (`GET /v1/collab/accounts`). Only asked while Collab is on; `403 feature_disabled` empties them. */
    suspend fun loadMailAccounts(collabOn: Boolean) {
        if (!collabOn) { mutable.update { it.copy(mailAccounts = emptyList()) }; return }
        if (mutable.value.mailAccounts.isNotEmpty()) return
        try {
            val list = api.get<List<de.swovo.opendesk.core.model.MailAccount>>("v1/collab/accounts")
            mutable.update { it.copy(mailAccounts = list) }
        } catch (c: CancellationException) { throw c } catch (_: Exception) { mutable.update { it.copy(mailAccounts = emptyList()) } }
    }

    /**
     * The addresses the member may answer from, under every rule that decides it: the mailbox's own `personal_replies.enabled` (which
     * overrides the workspace's `collab_ticket_replies`; both default to on), and a ticket that is an email conversation with a customer address.
     * Anything else the server would refuse with `409 collab_ticket_replies_off`.
     */
    fun personalSenders(address: de.swovo.opendesk.core.model.ReplyAddress?, workspaceEnabled: Boolean?, emailTicket: Boolean, canWrite: Boolean = true): List<PersonalSender> {
        val allowed = address?.personalReplies?.enabled ?: workspaceEnabled ?: true
        return if (allowed && emailTicket && canWrite) personalSenders(address) else emptyList()
    }

    /** The addresses the member may answer from under [address]'s rules ("Answering tickets"): accounts they see that need no reconnecting, limited to shared accounts or the address's own domains when its mailbox says so. */
    fun personalSenders(address: de.swovo.opendesk.core.model.ReplyAddress?): List<PersonalSender> {
        val rule = address?.personalReplies?.accounts?.ifEmpty { null } ?: "any"
        val domains = address?.let { (listOf(it.email) + it.aliases).map { e -> e.substringAfter('@').lowercase() } }.orEmpty()
        return mutable.value.mailAccounts.filter { !it.reconnect }.flatMap { a ->
            val usable = a.identities.filter { it.canSend }
            val ids = if (a.identities.isEmpty()) listOf(de.swovo.opendesk.core.model.MailIdentity(email = a.email.lowercase(), primary = true)) else usable
            ids.map { PersonalSender(a, it.email.lowercase(), it.fromName.ifEmpty { it.displayName.ifEmpty { a.displayName } }) }
        }.filter { snd ->
            when (rule) { "shared" -> !snd.account.isPrivate; "domain" -> snd.email.substringAfter('@') in domains; else -> true }
        }
    }

    /** The address the member last answered this ticket from: their latest reply that is not deleted, if it went out from a personal address. */
    fun lastPersonalFrom(me: String?): de.swovo.opendesk.core.model.MessageFromAccount? {
        me ?: return null
        return mutable.value.messages.lastOrNull { it.direction == "outbound" && it.kind == MessageKind.Reply && it.threadId == null && it.deletedAt == null && it.author.user?.id == me }?.fromAccount
    }

    /** Where the member's next reply starts: [lastPersonalFrom], when it is still one of the [senders] they may answer from. */
    fun defaultPersonalFrom(me: String?, senders: List<PersonalSender>): de.swovo.opendesk.core.model.MessageFromAccount? =
        lastPersonalFrom(me)?.takeIf { last -> senders.any { it.matches(last) } }

    // MARK: Loading

    suspend fun load() {
        mutable.update { it.copy(loading = it.ticket == null) }
        try {
            coroutineScope {
                val ticket = async { api.get<Ticket>("v1/tickets/$ticketId") }
                val first = async { api.get<Page<Message>>("v1/tickets/$ticketId/messages", mapOf("limit" to "100")) }
                val activities = async { runCatching { api.get<Page<Activity>>("v1/tickets/$ticketId/activities", mapOf("limit" to "100")).data }.getOrDefault(emptyList()) }
                val loaded = ticket.await()
                var all = first.await()
                var cursor = all.nextCursor
                var rounds = 0
                var messages = all.data
                // Long threads: follow the cursor so the latest messages are always there.
                while (cursor != null && rounds < 10) {
                    val page = api.get<Page<Message>>("v1/tickets/$ticketId/messages", mapOf("limit" to "100", "cursor" to cursor))
                    messages = messages + page.data
                    cursor = page.nextCursor
                    rounds++
                }
                val acts = activities.await()
                mutable.update { s ->
                    val local = s.messages.filter { it.isLocal }
                    s.copy(
                        ticket = loaded, messages = (messages.filter { !it.isHidden } + local).sortedBy { InboxStore.ms(it.createdAt) },
                        activities = acts, error = null, gone = false, loading = false,
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (error.isNotFound()) markGone() else mutable.update { it.copy(error = error.userMessage, loading = false) }
        }
    }

    /** What sits around the conversation: side conversations, the shared draft, links, the customer and their tickets, the panels. */
    suspend fun loadAround() {
        val ticket = mutable.value.ticket ?: return
        coroutineScope {
            val threads = async { runCatching { api.get<Page<SideThread>>("v1/tickets/$ticketId/threads").data }.getOrNull() }
            val draft = async { runCatching { api.get<SharedDraftEnvelope>("v1/tickets/$ticketId/draft").draft }.getOrNull() }
            val links = async { runCatching { api.get<Page<TicketLink>>("v1/tickets/$ticketId/links").data }.getOrNull() }
            threads.await()?.let { t -> mutable.update { it.copy(threads = t) } }
            draft.await().let { d -> mutable.update { it.copy(sharedDraft = d) } }
            links.await()?.let { l -> mutable.update { it.copy(links = l) } }
        }
        loadContact(ticket.contact?.id)
        loadVariables(variablesChoice.first, variablesChoice.second)
        loadReplyDraft()
        loadWhatsApp()
        loadPanels()
    }

    suspend fun loadContact(id: String? = mutable.value.ticket?.contact?.id) {
        id ?: return
        coroutineScope {
            val contact = async { runCatching { api.get<ContactDetail>("v1/contacts/$id") }.getOrNull() }
            val tickets = async { runCatching { api.get<Page<Ticket>>("v1/contacts/$id/tickets", mapOf("limit" to "20")).data }.getOrNull() }
            val c = contact.await(); val t = tickets.await()
            mutable.update { it.copy(contact = c ?: it.contact, contactTickets = (t ?: it.contactTickets).filter { x -> x.id != ticketId }) }
        }
    }

    /**
     * The ticket's template values and the signature a reply carries from [mailboxId] (null: the ticket's address) as [alias] (null: its own
     * address). An answer for an earlier choice never replaces the one for the latest.
     */
    suspend fun loadVariables(mailboxId: String? = null, alias: String? = null) {
        val mine = variablesAsked.incrementAndGet()
        variablesChoice = mailboxId to alias
        val query = buildMap { mailboxId?.let { put("mailbox_id", it) }; alias?.let { put("alias", it) } }
        val v = runCatching { api.get<TicketVariables>("v1/tickets/$ticketId/variables", query) }.getOrNull() ?: return
        if (mine == variablesAsked.get()) mutable.update { it.copy(variables = v) }
    }

    suspend fun loadPanels() {
        val list = runCatching { api.get<Page<TicketPanel>>("v1/ticket-panels").data.filter { it.enabled }.sortedBy { it.position } }.getOrNull() ?: return
        mutable.update { it.copy(panels = list) }
        for (panel in list) loadPanel(panel.id)
    }

    suspend fun loadPanel(id: String, refresh: Boolean = false) {
        val data = runCatching { api.get<TicketPanelData>("v1/tickets/$ticketId/panels/$id", if (refresh) mapOf("refresh" to "true") else emptyMap()) }.getOrNull() ?: return
        mutable.update { it.copy(panelData = it.panelData + (id to data)) }
    }

    private fun reloadMessagesSoon() {
        messagesReload?.cancel()
        messagesReload = scope.launch {
            delay(reloadMessagesMs)
            val page = runCatching { api.get<Page<Message>>("v1/tickets/$ticketId/messages", mapOf("limit" to "100")) }.getOrNull() ?: return@launch
            mutable.update { s ->
                val fresh = page.data.associateBy { it.id }
                var merged = s.messages.map { fresh[it.id] ?: it }
                val known = merged.map { it.id }.toSet()
                merged = merged + page.data.filter { it.id !in known }
                s.copy(messages = merged.filter { !it.isHidden }.sortedBy { InboxStore.ms(it.createdAt) })
            }
        }
    }

    // MARK: Realtime

    fun handle(update: RealtimeUpdate) {
        when (update) {
            RealtimeUpdate.Resync -> scope.launch { load(); loadAround() }
            is RealtimeUpdate.Event -> apply(update.envelope)
        }
    }

    private fun apply(envelope: de.swovo.opendesk.core.model.Envelope) {
        val mine = { id: String? -> id == ticketId }
        when (envelope.type) {
            "ticket.updated", "ticket.created" -> {
                val fresh = envelope.member("ticket", Ticket.serializer())?.takeIf { it.id == ticketId } ?: return
                val contactChanged = fresh.contact?.id != mutable.value.ticket?.contact?.id
                // An update of this ticket means it exists: a restore from the trash (`deleted_at` in `changes`) brings it back.
                mutable.update { it.copy(ticket = fresh, removed = false, contact = if (contactChanged) null else it.contact, contactTickets = if (contactChanged) emptyList() else it.contactTickets) }
                if (contactChanged) scope.launch { loadContact(fresh.contact?.id) }
            }
            "ticket.deleted" -> if (mine(envelope.string("ticket_id"))) markRemoved()
            "ticket.hidden" -> if (mine(envelope.string("ticket_id"))) markGone()
            "message.created", "message.updated" -> {
                val message = envelope.member("message", Message.serializer()) ?: return
                if (!mine(envelope.string("ticket_id") ?: message.ticketId)) return
                mergeMessage(message)
                if (message.ai) clearLive(ticketId, message.id)
                // A customer's message opens or extends the WhatsApp window.
                if (envelope.type == "message.created" && message.direction == "inbound" && mutable.value.ticket?.channel == de.swovo.opendesk.core.model.Channel.Whatsapp) scope.launch { loadWhatsApp() }
            }
            "reply_draft.updated" -> if (mine(envelope.string("ticket_id"))) mutable.update { it.copy(replyDraft = envelope.member("draft", ReplyDraft.serializer())) }
            "activity.created", "activity.updated" -> {
                val activity = envelope.member("activity", Activity.serializer()) ?: return
                if (!mine(envelope.string("ticket_id") ?: activity.ticketId)) return
                mutable.update { s ->
                    val index = s.activities.indexOfFirst { it.id == activity.id }
                    s.copy(activities = if (index >= 0) s.activities.mapIndexed { i, a -> if (i == index) activity else a } else s.activities + activity)
                }
            }
            "thread.created", "thread.updated" -> {
                val thread = envelope.member("thread", SideThread.serializer()) ?: return
                if (!mine(envelope.string("ticket_id") ?: thread.ticketId)) return
                upsert(thread)
            }
            "ticket_draft.updated" -> if (mine(envelope.string("ticket_id"))) mutable.update { it.copy(sharedDraft = envelope.member("draft", SharedDraft.serializer())) }
            "ticket_link.created" -> {
                if (!mine(envelope.string("ticket_id"))) return
                val link = envelope.member("link", TicketLink.serializer()) ?: return
                mutable.update { s -> if (s.links.any { it.id == link.id }) s else s.copy(links = s.links + link) }
            }
            "ticket_link.deleted" -> {
                if (!mine(envelope.string("ticket_id"))) return
                val id = envelope.string("link_id") ?: return
                mutable.update { s -> s.copy(links = s.links.filter { it.id != id }) }
            }
            "ticket_panel.created", "ticket_panel.updated" -> {
                val panel = envelope.member("panel", TicketPanel.serializer()) ?: return
                mutable.update { s -> s.copy(panels = (s.panels.filter { it.id != panel.id } + panel).sortedBy { it.position }) }
                scope.launch { loadPanel(panel.id) }
            }
            "ticket_panel.deleted" -> {
                val id = envelope.string("panel_id") ?: return
                mutable.update { s -> s.copy(panels = s.panels.filter { it.id != id }, panelData = s.panelData - id) }
            }
        }
    }

    /** Merge by id. A deleted message leaves the thread; a copy that left members out keeps the stored ones and may reload the thread. */
    private fun mergeMessage(message: Message) {
        mutable.update { s ->
            if (message.isHidden) return@update s.copy(messages = s.messages.filter { it.id != message.id })
            val index = s.messages.indexOfFirst { it.id == message.id }
            if (index >= 0) return@update s.copy(messages = s.messages.mapIndexed { i, m -> if (i == index) m.merged(message) else m })
            // Our own send can arrive before its POST answers: it takes the optimistic copy's place.
            val temp = if (message.author.type == "user") s.messages.indexOfFirst {
                it.isLocal && it.kind == message.kind && it.threadId == message.threadId && it.author.user?.id == message.author.user?.id && it.deliveryStatus != "failed"
            } else -1
            if (temp >= 0) {
                outgoing.remove(s.messages[temp].id)
                s.copy(messages = s.messages.mapIndexed { i, m -> if (i == temp) message else m })
            } else {
                s.copy(messages = (s.messages + message).sortedBy { InboxStore.ms(it.createdAt) })
            }
        }
        if (message.isPartial && !message.isHidden) reloadMessagesSoon()
    }

    private fun upsert(thread: SideThread) {
        mutable.update { s ->
            val index = s.threads.indexOfFirst { it.id == thread.id }
            s.copy(threads = if (index >= 0) s.threads.mapIndexed { i, t -> if (i == index) thread else t } else s.threads + thread)
        }
    }

    // MARK: Ticket actions

    /** Applies [change] at once and sends it; the ticket goes back if the server refuses (a 404 makes it gone). */
    suspend fun patch(change: TicketPatch, members: List<Member>, meRef: UserRef?): Ticket? {
        val current = mutable.value.ticket ?: return null
        mutable.update { it.copy(ticket = change.applied(current, meRef, members)) }
        try {
            val saved: Ticket = api.patch("v1/tickets/$ticketId", change.toJson())
            mutable.update { it.copy(ticket = saved) }
            return saved
        } catch (error: Exception) {
            if (error.isNotFound()) markGone() else mutable.update { s -> if (s.ticket == change.applied(current, meRef, members)) s.copy(ticket = current) else s }
            throw error
        }
    }

    /** Moves this conversation into [target]; this ticket closes and points to it. Returns the ticket the server merged into. One key per action. */
    suspend fun merge(target: Ticket, key: String = newKey()): Ticket = try {
        api.post<Ticket>("v1/tickets/$ticketId/merge", jsonBody("into_id" to target.id), idempotencyKey = key)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        // A 404 may be the target's, not this ticket's: this ticket is gone only if reading it says so.
        if (error.isNotFound()) {
            val stillThere = try { api.get<Ticket>("v1/tickets/$ticketId"); true } catch (c: CancellationException) { throw c } catch (e: Exception) { !e.isNotFound() }
            if (!stillThere) markGone()
        }
        throw error
    }

    suspend fun delete() {
        guarded { api.delete("v1/tickets/$ticketId") }
        markRemoved()
    }

    // MARK: Sending

    /** Sends a reply or note: shown at once, replaced by the server's copy; a failure stays in the thread as not delivered, with retry. */
    suspend fun send(message: OutgoingMessage, author: UserRef): Message? = deliver(enqueue(message, author))

    /** Puts the message in the thread as pending and returns its local id; [deliver] sends it. */
    fun enqueue(message: OutgoingMessage, author: UserRef): String {
        val ticket = mutable.value.ticket
        val to = when {
            message.kind != MessageKind.Reply || ticket?.channel != de.swovo.opendesk.core.model.Channel.Email -> emptyList()
            message.to.isNotEmpty() -> message.to
            else -> listOfNotNull(ticket.contact?.email)
        }
        val local = Message(
            id = "tmp-" + UUID.randomUUID(), ticketId = ticketId, kind = message.kind, direction = "outbound",
            author = MessageAuthor(type = "user", user = author), bodyHtml = message.html, bodyText = message.text, to = to, cc = message.cc, bcc = message.bcc,
            attachments = message.attachments, deliveryStatus = if (message.kind == MessageKind.Note) "none" else "pending", createdAt = Instant.now().toString(),
            fromAccount = message.fromAccount,
        )
        outgoing[local.id] = message
        mutable.update { s ->
            val without = if (message.fromNoteId != null) s.messages.filter { it.id != message.fromNoteId } else s.messages
            s.copy(messages = without + local)
        }
        return local.id
    }

    /** Sends a queued message with its local id as the idempotency key (a send that did arrive is not repeated). */
    suspend fun deliver(localId: String): Message? {
        val message = outgoing[localId] ?: return null
        return deliverNow(message, localId)
    }

    /** The message send body (`POST /messages`); the same body is the `reply` of a scheduled send. */
    private fun messageBody(message: OutgoingMessage): JsonObject = jsonBody(
            "kind" to (if (message.kind == MessageKind.Note) "note" else "reply"), "body_html" to message.html,
            "to" to message.to.takeIf { it.isNotEmpty() }?.let { JsonArray(it.map(::JsonPrimitive)) },
            "cc" to message.cc.takeIf { it.isNotEmpty() }?.let { JsonArray(it.map(::JsonPrimitive)) },
            "bcc" to message.bcc.takeIf { it.isNotEmpty() }?.let { JsonArray(it.map(::JsonPrimitive)) },
            "attachment_ids" to message.attachmentIds.takeIf { it.isNotEmpty() }?.let { JsonArray(it.map(::JsonPrimitive)) },
            "status" to message.status?.let { TicketPatch.wire(it) }, "mailbox_id" to message.mailboxId.takeIf { message.fromAccount == null }, "from_note_id" to message.fromNoteId,
            "from_alias" to message.fromAlias.takeIf { message.fromAccount == null },
            "from_account" to message.fromAccount?.let { f -> jsonBody("account_id" to f.accountId, "email" to f.email.ifEmpty { null }, "reply_to" to f.replyTo.ifEmpty { null }) },
            "saved_reply_ids" to message.savedReplyIds.takeIf { it.isNotEmpty() }?.let { JsonArray(it.map(::JsonPrimitive)) },
        )

    private suspend fun deliverNow(message: OutgoingMessage, localId: String): Message? {
        return try {
            val sent: Message = api.post("v1/tickets/$ticketId/messages", messageBody(message), workspace, idempotencyKey = localId)
            outgoing.remove(localId)
            mutable.update { s ->
                val index = s.messages.indexOfFirst { it.id == localId }
                val messages = when {
                    index >= 0 && s.messages.any { it.id == sent.id } -> s.messages.filterIndexed { i, _ -> i != index }
                    index >= 0 -> s.messages.mapIndexed { i, m -> if (i == index) sent else m }
                    s.messages.none { it.id == sent.id } -> s.messages + sent
                    else -> s.messages
                }
                s.copy(
                    messages = messages, ticket = if (message.status != null) s.ticket?.copy(status = message.status) else s.ticket,
                    // A reply sent: a staged draft no longer waits for one.
                    sharedDraft = if (message.kind == MessageKind.Reply) null else s.sharedDraft,
                )
            }
            sent
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (error.isNotFound()) markGone() else markFailed(localId, error.userMessage)
            throw error
        }
    }

    private fun markFailed(localId: String, text: String) {
        mutable.update { s -> s.copy(messages = s.messages.map { if (it.id == localId) it.copy(deliveryStatus = "failed", deliveryError = text) else it }) }
    }

    /** Sends a failed message again: a local one in its place (same key, so a send that did arrive is not repeated), a bounced one as a new message. */
    suspend fun retry(message: Message, author: UserRef) {
        message.threadId?.let { thread -> replyInThread(thread, message.bodyHtml, author, reuse = message); return }
        val pending = outgoing[message.id]
        if (message.isLocal && pending != null) {
            mutable.update { s -> s.copy(messages = s.messages.map { if (it.id == message.id) it.copy(deliveryStatus = "pending", deliveryError = "") else it }) }
            deliverNow(pending, message.id)
            return
        }
        send(OutgoingMessage(message.kind, message.bodyHtml, message.bodyText, message.cc, message.bcc), author)
    }

    fun discardFailed(message: Message) {
        outgoing.remove(message.id)
        mutable.update { s -> s.copy(messages = s.messages.filter { it.id != message.id }) }
    }

    suspend fun editNote(message: Message, html: String) {
        val edited = message.copy(bodyHtml = html)
        mutable.update { s -> s.copy(messages = s.messages.map { if (it.id == message.id) edited else it }) }
        try {
            val saved: Message = guarded { api.patch("v1/tickets/$ticketId/messages/${message.id}", jsonBody("body_html" to html)) }
            mergeMessage(saved)
        } catch (error: Exception) {
            // Only this note goes back, and only if it still shows our edit: whatever arrived meanwhile stays.
            if (!error.isNotFound()) mutable.update { s -> s.copy(messages = s.messages.map { if (it.id == message.id && it == edited) message else it }) }
            throw error
        }
    }

    suspend fun deleteMessage(message: Message) {
        mutable.update { s -> s.copy(messages = s.messages.filter { it.id != message.id }) }
        try {
            guarded { api.delete("v1/tickets/$ticketId/messages/${message.id}") }
        } catch (error: Exception) {
            // Only this message comes back (in its place by time); messages that arrived meanwhile stay.
            if (!error.isNotFound()) mutable.update { s -> if (s.messages.any { it.id == message.id }) s else s.copy(messages = (s.messages + message).sortedBy { InboxStore.ms(it.createdAt) }) }
            throw error
        }
    }

    /** Takes a chat reply back: it becomes an internal note. */
    suspend fun retract(message: Message) {
        val saved: Message = guarded { api.post("v1/tickets/$ticketId/messages/${message.id}/retract") }
        mergeMessage(saved)
    }

    /** The full email as it arrived or was sent, with its quoted history. */
    suspend fun loadOriginal(message: Message) {
        val html = guarded { api.get<HtmlResult>("v1/messages/${message.id}/original").value }
        mutable.update { it.copy(originals = it.originals + (message.id to html)) }
    }

    fun hideOriginal(message: Message) { mutable.update { it.copy(originals = it.originals - message.id) } }

    // MARK: Side conversations

    suspend fun startThread(to: List<String>, cc: List<String>, subject: String, html: String, includeHistory: Boolean, attachmentIds: List<String>, key: String = newKey()): SideThread {
        val body = jsonBody(
            "to" to JsonArray(to.map(::JsonPrimitive)), "cc" to cc.takeIf { it.isNotEmpty() }?.let { JsonArray(it.map(::JsonPrimitive)) },
            "subject" to subject, "body_html" to html, "include_history" to includeHistory,
            "attachment_ids" to attachmentIds.takeIf { it.isNotEmpty() }?.let { JsonArray(it.map(::JsonPrimitive)) },
        )
        val created: SideThreadCreated = guarded { api.post("v1/tickets/$ticketId/threads", body, idempotencyKey = key) }
        upsert(created.thread)
        created.message?.let { mergeMessage(it) }
        return created.thread
    }

    /** A message in a side conversation. A retry of a failed one passes it as [reuse]: the same message and key, replaced in place, never a second copy. */
    suspend fun replyInThread(threadId: String, html: String, author: UserRef, reuse: Message? = null) {
        val local = reuse?.copy(deliveryStatus = "pending", deliveryError = "") ?: Message(
            id = "tmp-" + UUID.randomUUID(), ticketId = ticketId, kind = MessageKind.Reply, direction = "outbound", author = MessageAuthor(type = "user", user = author),
            bodyHtml = html, deliveryStatus = "pending", threadId = threadId, createdAt = Instant.now().toString(),
        )
        mutable.update { s -> if (reuse != null && s.messages.any { it.id == reuse.id }) s.copy(messages = s.messages.map { if (it.id == reuse.id) local else it }) else s.copy(messages = s.messages + local) }
        try {
            val sent: Message = api.post("v1/tickets/$ticketId/threads/$threadId/messages", jsonBody("body_html" to html), idempotencyKey = local.id)
            mutable.update { s ->
                val withoutLocal = s.messages.filter { it.id != local.id }
                s.copy(messages = if (withoutLocal.any { it.id == sent.id }) withoutLocal else withoutLocal + sent)
            }
        } catch (error: Exception) {
            if (error.isNotFound()) markGone() else markFailed(local.id, error.userMessage)
            throw error
        }
    }

    suspend fun setThread(thread: SideThread, status: ThreadStatus) {
        val before = mutable.value.threads
        upsert(thread.copy(status = status))
        try {
            val saved: SideThread = guarded { api.patch("v1/tickets/$ticketId/threads/${thread.id}", jsonBody("status" to if (status == ThreadStatus.Open) "open" else "closed")) }
            upsert(saved)
        } catch (error: Exception) {
            if (!error.isNotFound()) mutable.update { it.copy(threads = before) }
            throw error
        }
    }

    // MARK: Scheduled reply

    /** A refusal the app has plain words for; the detail the server sent is not shown. */
    private class Refused(message: String, cause: Throwable) : Exception(message, cause), UserFacing

    /** The error with the app's own words for its code, when it has them (never for a 404, which is the ticket gone); else as it came. */
    private fun Exception.worded(words: (String?) -> String?): Exception {
        val problem = this as? ApiError.Problem ?: return this
        if (problem.status == 404) return this
        return words(problem.code)?.let { Refused(it, problem) } ?: this
    }

    /** The member's reply draft: only a scheduled one, or one whose send failed, shows on the ticket. A failed read leaves what is shown. */
    suspend fun loadReplyDraft() {
        val answer = runCatching { api.get<ReplyDraftEnvelope>("v1/tickets/$ticketId/reply-draft") }.getOrNull() ?: return
        mutable.update { it.copy(replyDraft = answer.draft) }
    }

    /** Schedules a reply for [at] (`POST /reply-draft/schedule`): the server holds the words and sends them then. A note cannot be scheduled. */
    suspend fun schedule(message: OutgoingMessage, at: Instant): ReplyDraft? {
        require(message.kind == MessageKind.Reply) { "a note cannot be scheduled" }
        return scheduleCall(jsonBody("send_at" to at.toString(), "reply" to messageBody(message)))
    }

    /** Moves the scheduled reply to [at]; leaving the reply out is what moves it. */
    suspend fun reschedule(at: Instant): ReplyDraft? = scheduleCall(jsonBody("send_at" to at.toString()))

    private suspend fun scheduleCall(body: JsonObject): ReplyDraft? = try {
        val saved = api.post<ReplyDraftEnvelope>("v1/tickets/$ticketId/reply-draft/schedule", body, workspace).draft
        mutable.update { it.copy(replyDraft = saved) }
        saved
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        if (error.isNotFound()) markGone()
        throw error.worded(ScheduleError::refusal)
    }

    /** Cancels the schedule: the draft comes back with its words, recipients and files, and nothing is shown on the ticket any more. */
    suspend fun cancelSchedule(): ReplyDraft? = try {
        val back = api.send(ApiRequest("DELETE", "v1/tickets/$ticketId/reply-draft/schedule", workspace = workspace), ReplyDraftEnvelope.serializer()).draft
        mutable.update { it.copy(replyDraft = null) }
        back
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        if (error.isNotFound()) markGone()
        throw error.worded(ScheduleError::refusal)
    }

    /** Sends the scheduled reply now (`POST /reply-draft/send`); the message joins the thread. */
    suspend fun sendScheduledNow(): Message = try {
        val sent: Message = api.post("v1/tickets/$ticketId/reply-draft/send", null, workspace)
        mutable.update { s -> s.copy(replyDraft = null, messages = if (s.messages.any { it.id == sent.id }) s.messages else (s.messages + sent).sortedBy { InboxStore.ms(it.createdAt) }) }
        sent
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        if (error.isNotFound()) markGone()
        throw error.worded(ScheduleError::refusal)
    }

    // MARK: WhatsApp

    private var windowWake: Job? = null

    /** Stops the one timer a WhatsApp ticket keeps (the moment its window closes); called when the ticket leaves the screen. */
    fun close() { windowWake?.cancel() }

    /**
     * A WhatsApp ticket's number and window (`GET /whatsapp`). The window is read again when it can change: a customer's message (see [apply]) and the
     * moment it closes, one timer and no ticking. A ticket on another channel asks nothing.
     */
    suspend fun loadWhatsApp() {
        if (mutable.value.ticket?.channel != de.swovo.opendesk.core.model.Channel.Whatsapp) return
        val state = try {
            api.get<WhatsAppTicketState>("v1/tickets/$ticketId/whatsapp")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (error.isNotFound()) markGone()
            return
        }
        mutable.update { it.copy(whatsApp = state) }
        windowWake?.cancel()
        WhatsAppWindow.wakeAtMs(state, System.currentTimeMillis())?.let { wait -> windowWake = scope.launch { delay(wait); loadWhatsApp() } }
    }

    /** The templates synced for a connection; the caller offers only the approved ones ([WhatsAppTemplates.approved]). */
    suspend fun loadWhatsAppTemplates(connectionId: String): List<WhatsAppTemplate> =
        api.get<Page<WhatsAppTemplate>>("v1/whatsapp/templates", mapOf("connection_id" to connectionId), workspace).data

    /**
     * Sends a template (`POST /whatsapp-template`): at once, whatever the window, and the message joins the thread. A form with a problem is refused here,
     * before any request. The text the customer gets is Meta's own; the message that comes back is the display copy.
     */
    suspend fun sendTemplate(form: WhatsAppTemplates.Form, key: String = newKey()): Message {
        val body = form.body()
        try {
            val sent: Message = api.post("v1/tickets/$ticketId/whatsapp-template", body, workspace, idempotencyKey = key)
            mutable.update { s -> s.copy(messages = if (s.messages.any { it.id == sent.id }) s.messages else (s.messages + sent).sortedBy { InboxStore.ms(it.createdAt) }) }
            scope.launch { loadWhatsApp() }
            return sent
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw error.worded(WhatsAppRefusal::words)
        }
    }

    // MARK: Shared draft, rendering, search

    suspend fun stageDraft(html: String) {
        val saved: SharedDraftEnvelope = guarded { api.send(de.swovo.opendesk.core.net.ApiRequest("PUT", "v1/tickets/$ticketId/draft", body = jsonBody("body_html" to html).toString()), SharedDraftEnvelope.serializer()) }
        mutable.update { it.copy(sharedDraft = saved.draft) }
    }

    suspend fun discardDraft() {
        val before = mutable.value.sharedDraft
        mutable.update { it.copy(sharedDraft = null) }
        try { guarded { api.delete("v1/tickets/$ticketId/draft") } } catch (error: Exception) { if (!error.isNotFound()) mutable.update { it.copy(sharedDraft = before) }; throw error }
    }

    /** The server's own filling of a reply (variables, signature): the preview a person reads. The client never fills `{{ }}`. */
    suspend fun previewReply(html: String, mailboxId: String?, alias: String? = null): TemplatePreview =
        guarded { api.post("v1/templates/preview", jsonBody("kind" to "reply", "body_html" to html, "ticket_id" to ticketId, "mailbox_id" to mailboxId, "alias" to alias.takeIf { mailboxId != null })) }

    suspend fun render(html: String): String = runCatching { api.post<HtmlResult>("v1/tickets/$ticketId/render", jsonBody("body_html" to html)).value }.getOrDefault(html)

    suspend fun searchTickets(query: String): List<Ticket> {
        val text = query.trim()
        if (text.isEmpty()) return emptyList()
        val results: SearchResults = api.get("v1/search", mapOf("q" to text, "limit" to "20"))
        return results.tickets.filter { it.id != ticketId && !it.spam }
    }
}
