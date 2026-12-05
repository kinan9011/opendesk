package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.files.AttachmentPolicy
import de.swovo.opendesk.core.files.AttachmentUploader
import de.swovo.opendesk.core.files.UploadResult
import de.swovo.opendesk.core.model.Attachment
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.ReplyRecipients
import de.swovo.opendesk.core.model.SavedReply
import de.swovo.opendesk.core.model.ReplyDraft
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.support.ComposerSuggestions
import de.swovo.opendesk.core.support.Edited
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.core.support.MentionToken
import de.swovo.opendesk.core.support.RichSpan
import de.swovo.opendesk.core.support.RichText
import de.swovo.opendesk.core.support.SpanKind
import de.swovo.opendesk.core.support.VariableToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/**
 * What lets the bar hold a reply for Undo: the app's [hold], how long this ticket's reply waits ([seconds], 0 sends at once), and where the reply was
 * written (the account and workspace it is sent as, and its client). Without it a reply goes at once.
 */
class HoldConfig(val hold: SendHold, val seconds: () -> Int, val origin: () -> HeldOrigin, val api: () -> ApiClient?, val label: () -> String = { "" })

/** A file on its way to a message: uploading, attached (its server id), or refused with the reason. */
data class AttachmentItem(val localId: String, val name: String, val sizeBytes: Long, val attachment: Attachment? = null, val error: String? = null, val uri: String? = null) {
    val uploading: Boolean get() = attachment == null && error == null
}

data class ComposerState(
    val kind: MessageKind = MessageKind.Reply,
    val text: String = "",
    val cc: List<String> = emptyList(),
    /** Who the reply goes to when the agent chose them; null follows the customer's reply address. */
    val to: List<String>? = null,
    val bcc: List<String> = emptyList(),
    /** The To, Cc and Bcc fields are open. */
    val showCopies: Boolean = false,
    /** The addresses Reply all put in the Cc, so turning it off takes out exactly those. */
    val replyAllAdded: List<String> = emptyList(),
    val attachments: List<AttachmentItem> = emptyList(),
    val savedReplies: List<SavedReply> = emptyList(),
    val mailboxId: String? = null,
    val sending: Boolean = false,
    /** A person-facing line about the last send or upload; never the text itself. */
    val error: String? = null,
    /** The bar is open: a reply is being written. */
    val open: Boolean = false,
    /** What the last AI text replaced, until the message is sent or Undo is used. */
    val undo: ComposerUndo? = null,
    /** Answering from one of the member's own addresses instead of the ticket's reply address; reset when a new bar starts. */
    val fromAccount: de.swovo.opendesk.core.model.MessageFromAccount? = null,
    /** Answering from one of the reply address's aliases (or its own address, which resets the alias); null follows the ticket. Reset when a new bar starts. */
    val fromAlias: String? = null,
    /** [fromAccount] (or its absence, a team address) was chosen for this reply; until then [defaultFrom] applies. Reset when a new bar starts. */
    val fromPicked: Boolean = false,
    /** The personal address the member last answered this ticket from, where a new reply starts; set by the screen, and only where one may be used. */
    val defaultFrom: de.swovo.opendesk.core.model.MessageFromAccount? = null,
    /** The formatting of [text]: marks, links, lists and mentions (`core/support/RichText`). */
    val spans: List<RichSpan> = emptyList(),
    /** Marks turned on or off with no selection, applied to the next typing; dropped when the caret moves. */
    val pending: Map<SpanKind, Boolean> = emptyMap(),
    /** Where the caret goes after the bar changed the text itself (a link, a variable, a mention); null leaves it to the field. */
    val caret: Int? = null,
) {
    /** The personal address this reply goes out from: the one chosen, else the default; null is the ticket's reply address. */
    val personalFrom: de.swovo.opendesk.core.model.MessageFromAccount? get() = if (fromPicked) fromAccount else defaultFrom

    val canSend: Boolean get() = !sending && attachments.none { it.uploading } && (text.isNotBlank() || attachments.any { it.attachment != null })
}

/** The statuses "Send and set status" offers, in the web's order: pending, on hold, solved; never the one the ticket is in. */
fun sendStatuses(current: TicketStatus?): List<TicketStatus> = listOf(TicketStatus.Pending, TicketStatus.OnHold, TicketStatus.Solved).filter { it != current }

/** What an AI text replaced: the composer as it was (kind and text) and the target kind's own text, so Undo puts back both. */
data class ComposerUndo(
    val beforeKind: MessageKind, val beforeText: String, val targetKind: MessageKind, val targetText: String,
    val beforeSpans: List<RichSpan> = emptyList(), val targetSpans: List<RichSpan> = emptyList(),
)

/**
 * The reply bar's state for one ticket: what is typed (kept as a sealed draft per ticket and kind, restored when the ticket opens
 * again), the files attached, the saved replies used, and the send. It holds the text as typed and its formatting as spans; the HTML sent
 * is [RichText.toHtml] of them, so it is only ever escaped text and the few tags the API keeps, and `{{ }}` stays as typed for the
 * server to fill (contracts/templates.md).
 */
class TicketComposer(
    private val ticketId: String,
    private val drafts: DraftStore,
    private val account: () -> DeviceAccount?,
    private val store: TicketStore,
    private val uploader: AttachmentUploader?,
    private val scope: CoroutineScope,
    private val author: () -> UserRef?,
    private val onTyping: () -> Unit = {},
    private val saveDebounceMs: Long = 600,
    /** Whether an account is still signed in on this phone: a draft is kept for it when the person only switches away. */
    private val known: (DeviceAccount) -> Boolean = { true },
    /** Holds a reply for Undo before it is posted; null sends at once. */
    private val holding: HoldConfig? = null,
) {
    private val mutable = MutableStateFlow(ComposerState())
    val state: StateFlow<ComposerState> = mutable.asStateFlow()
    private var saveJob: Job? = null

    /** The account this composer belongs to, fixed when it is created: a draft is only ever written under it. */
    private val owner: DeviceAccount? = account()

    /** The kinds whose stored draft has been read: a save never overwrites, or deletes, a stored draft that was not read first. */
    private val synced = java.util.Collections.synchronizedSet(mutableSetOf<DraftKind>())

    private fun draftKind(kind: MessageKind) = if (kind == MessageKind.Note) DraftKind.Note else DraftKind.Reply

    /** Reads the sealed draft of the current kind into the bar (merged with what was typed meanwhile); called when the ticket opens. */
    suspend fun restore() {
        val kind = draftKind(mutable.value.kind)
        val merged = sync(kind, mutable.value.let { Draft(it.text, it.cc, it.attachments.mapNotNull { a -> a.attachment?.id }, to = it.to.orEmpty(), bcc = it.bcc, spans = it.spans) }, force = true)
        if (merged.text.isNotBlank()) saveSoon()
    }

    /** Reads the stored draft of [kind] once, and returns what should be saved: the stored text and what was typed, without losing either. */
    private suspend fun sync(kind: DraftKind, typed: Draft, force: Boolean = false): Draft {
        val acc = owner ?: return typed
        if (!force && kind in synced) return typed
        val stored = drafts.load(acc, ticketId, kind)
        synced += kind
        if (stored == null || stored.text.isBlank()) return typed
        val merged = if (typed.text.isBlank()) stored else if (stored.text in typed.text) typed else RichText.concat(stored.text, stored.spans, typed.text, typed.spans).let { joined ->
            typed.copy(text = joined.text, spans = joined.spans, cc = typed.cc.ifEmpty { stored.cc }, to = typed.to.ifEmpty { stored.to }, bcc = typed.bcc.ifEmpty { stored.bcc })
        }
        mutable.update {
            if (draftKind(it.kind) == kind && (it.text == typed.text)) it.copy(
                text = merged.text, spans = merged.spans, pending = emptyMap(), cc = merged.cc, to = merged.to.ifEmpty { null }, bcc = merged.bcc, open = merged.text.isNotBlank() || it.open,
                showCopies = it.showCopies || merged.cc.isNotEmpty() || merged.bcc.isNotEmpty() || merged.to.isNotEmpty(),
            ) else it
        }
        return merged
    }

    private class Snapshot(val kind: DraftKind, val draft: Draft)

    private fun snapshot(): Snapshot {
        val s = mutable.value
        return Snapshot(draftKind(s.kind), Draft(s.text, s.cc, s.attachments.mapNotNull { it.attachment?.id }, to = s.to.orEmpty(), bcc = s.bcc, spans = s.spans))
    }

    /** Writes a snapshot (taken when the save was asked for, not when it runs) under the account this composer was made for. */
    private suspend fun persist(snap: Snapshot, leaving: Boolean) {
        val acc = owner ?: return
        if (leaving) { if (!known(acc)) return } else if (account()?.id != acc.id) return
        // A reply on hold is gone from the bar but not sent: its sealed draft stays until the send succeeds, so nothing is lost with the process.
        if (snap.kind == DraftKind.Reply && snap.draft.text.isBlank() && onHold()) return
        val draft = sync(snap.kind, snap.draft)
        drafts.save(acc, ticketId, snap.kind, draft)
    }

    /** Saves what is typed now, under the captured account, before the composer is dropped (a switch of account, a sign-out is checked by [known]). */
    suspend fun flushForLeave() {
        saveJob?.cancel()
        persist(snapshot(), leaving = true)
    }

    /** Drops any save still waiting. */
    fun cancel() { saveJob?.cancel() }

    fun open() { mutable.update { it.copy(open = true) } }

    fun close() { mutable.update { it.copy(open = it.text.isNotBlank() || it.attachments.isNotEmpty()) } }

    /** Reply and note each have their own draft; the one being left is saved first, from a snapshot taken now. */
    fun setKind(kind: MessageKind) {
        if (kind == mutable.value.kind) return
        flush()
        mutable.update { it.copy(kind = kind, text = "", spans = emptyList(), pending = emptyMap(), caret = null, cc = emptyList(), to = null, bcc = emptyList(), showCopies = false, replyAllAdded = emptyList(), attachments = emptyList(), savedReplies = emptyList(), error = null) }
        scope.launch { restore() }
    }

    /** The field's new text: the formatting follows it (see [RichText.edit]), and pasted line breaks are one kind. */
    fun edit(text: String) {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n')
        mutable.update { s -> RichText.edit(s.text, s.spans, clean, s.pending).let { e -> s.copy(text = e.text, spans = e.spans, pending = emptyMap(), caret = e.caret, error = null, open = true) } }
        onTyping()
        saveSoon()
    }

    /** Turns a mark or a list on or off over the selection; with no selection a mark waits for the next typing ([ComposerState.pending]). A link goes through [link]. */
    fun format(kind: SpanKind, start: Int, end: Int) {
        if (kind == SpanKind.Link || kind == SpanKind.Mention) return
        val from = minOf(start, end); val to = maxOf(start, end)
        mutable.update { s ->
            if (RichText.needsPending(s.text, s.spans, kind, from, to)) s.copy(pending = s.pending + (kind to (kind !in RichText.active(s.spans, from, to, s.pending))), open = true)
            else s.copy(spans = RichText.toggle(s.text, s.spans, kind, from, to), open = true)
        }
        saveSoon()
    }

    /** Links the selection (with none, the address is written as the link); false, and nothing changes, when the address is not https, http or mailto. */
    fun link(start: Int, end: Int, href: String): Boolean = change { s -> RichText.link(s.text, s.spans, start, end, href) }

    fun unlink(start: Int, end: Int) {
        mutable.update { it.copy(spans = RichText.unlink(it.spans, start, end)) }
        saveSoon()
    }

    /** The caret moved without typing: a mark waiting for the next typing is dropped. */
    fun moved() { mutable.update { if (it.pending.isEmpty()) it else it.copy(pending = emptyMap()) } }

    /** Replaces what was typed after `{{` with the chosen variable's tag; only in a reply. False when the token is gone from the text. */
    fun insertVariable(token: VariableToken, key: String): Boolean = change { s -> if (s.kind == MessageKind.Reply) ComposerSuggestions.insertVariable(s.text, s.spans, token, key) else null }

    /** Replaces what was typed after `@` with the teammate, by the id the member list gave; only in a note, never for a viewer. */
    fun insertMention(token: MentionToken, member: Member): Boolean = change { s -> if (s.kind == MessageKind.Note) ComposerSuggestions.insertMention(s.text, s.spans, token, member) else null }

    private fun change(make: (ComposerState) -> Edited?): Boolean {
        var done = false
        mutable.update { s ->
            done = false
            make(s)?.let { e -> done = true; s.copy(text = e.text, spans = e.spans, pending = emptyMap(), caret = e.caret, error = null, open = true) } ?: s
        }
        if (done) { onTyping(); saveSoon() }
        return done
    }

    fun setCc(cc: List<String>) { mutable.update { it.copy(cc = cc) }; saveSoon() }
    fun setBcc(bcc: List<String>) { mutable.update { it.copy(bcc = bcc) }; saveSoon() }

    /** Who the reply goes to; none, or only the [default] (the customer's reply address), is no choice and follows the ticket. */
    fun setTo(to: List<String>, default: String?) {
        val follows = to.isEmpty() || (to.size == 1 && default != null && to[0].equals(default, ignoreCase = true))
        mutable.update { it.copy(to = if (follows) null else to) }
        saveSoon()
    }

    fun setCopies(open: Boolean) { mutable.update { it.copy(showCopies = open) } }

    /** Reply all on puts [extras] (the others on the latest email) in the Cc after what is there; off takes out exactly what it put in. */
    fun setReplyAll(on: Boolean, extras: List<String>) {
        mutable.update { s ->
            if (on) {
                val (cc, added) = ReplyRecipients.addReplyAll(s.cc, extras)
                s.copy(cc = cc, replyAllAdded = s.replyAllAdded + added, showCopies = true)
            } else s.copy(cc = ReplyRecipients.removeReplyAll(s.cc, s.replyAllAdded), replyAllAdded = emptyList())
        }
        saveSoon()
    }
    fun setMailbox(id: String?) { mutable.update { it.copy(mailboxId = id) } }
    /** Answer from one of the member's own addresses (null: the ticket's reply address). Never persisted: it is a choice for the reply being written. */
    fun setFromAccount(from: de.swovo.opendesk.core.model.MessageFromAccount?) { mutable.update { it.copy(fromAccount = from, fromPicked = true, fromAlias = if (from != null) null else it.fromAlias) } }

    /** Answer from another of the member's own addresses; where answers go stays as it was chosen. */
    fun pickPersonal(accountId: String, email: String) = setFromAccount(de.swovo.opendesk.core.model.MessageFromAccount(accountId, email, mutable.value.personalFrom?.replyTo.orEmpty()))

    /** Sets where a new reply starts (null: the ticket's reply address); a pick made for the reply being written is left alone. */
    fun setDefaultFrom(from: de.swovo.opendesk.core.model.MessageFromAccount?) { mutable.update { if (it.defaultFrom == from) it else it.copy(defaultFrom = from) } }

    /**
     * Where the customer's answers go when the reply is sent from a personal address: "address", "mailbox" or an email address; [default] (the
     * rule of the reply address or workspace) is stored as "" so it keeps following the rule. False, and nothing changes, without a personal
     * address or when [value] is none of those.
     */
    fun setReplyTo(value: String, default: String): Boolean {
        val v = value.trim().lowercase()
        val from = mutable.value.personalFrom ?: return false
        if (v != "address" && v != "mailbox" && (v.length > ReplyRecipients.MAX_LENGTH || !ReplyRecipients.isEmail(v))) return false
        mutable.update { it.copy(fromAccount = from.copy(replyTo = if (v == default) "" else v), fromPicked = true, fromAlias = null) }
        return true
    }

    /**
     * Answer from a ticket address: [mailboxId] only when it is not the ticket's own (null keeps it), [alias] an alias of it, or its own address
     * to go back to the main address. Either replaces a personal address. Never persisted, like [setFromAccount].
     */
    fun setFrom(mailboxId: String?, alias: String?) { mutable.update { it.copy(mailboxId = mailboxId, fromAlias = alias, fromAccount = null, fromPicked = true) } }

    /** Inserts a saved reply's text as typed text, `{{ }}` untouched; its id goes with the message so the server applies its actions. */
    fun useSavedReply(reply: SavedReply) {
        val text = HtmlText.toPlain(reply.bodyHtml)
        mutable.update { s -> RichText.concat(s.text, s.spans, text, emptyList()).let { e -> s.copy(text = e.text, spans = e.spans, pending = emptyMap(), caret = null, savedReplies = s.savedReplies + reply, open = true, error = null) } }
        saveSoon()
    }

    /** Puts a shared draft (a teammate's or the AI's) into the field. */
    /** Switches to [kind] and waits until that kind's stored draft has been read into the bar (so what is put in next is not merged or lost). */
    private suspend fun switchTo(kind: MessageKind) {
        if (kind == mutable.value.kind) return
        flush()
        mutable.update { it.copy(kind = kind, text = "", spans = emptyList(), pending = emptyMap(), caret = null, cc = emptyList(), to = null, bcc = emptyList(), showCopies = false, replyAllAdded = emptyList(), attachments = emptyList(), savedReplies = emptyList(), error = null) }
        restore()
    }

    /**
     * Puts an AI text in the bar as the given [kind]. Nothing typed or stored is lost: the text goes after what the kind's own draft already
     * holds, and [undoAi] puts back both the kind and the text the bar had, and the kind's own text.
     */
    suspend fun applyAi(kind: MessageKind, text: String): ComposerUndo {
        val before = mutable.value
        switchTo(kind)
        val target = mutable.value
        val sameKind = before.kind == kind
        val u = ComposerUndo(before.kind, before.text, kind, if (sameKind) before.text else target.text, before.spans, if (sameKind) before.spans else target.spans)
        // The AI text goes after what is already there (formatting kept), never over it.
        val base = if (target.text.isBlank() || sameKind && target.text == before.text) before.takeIf { sameKind && it.text.isNotBlank() } else target
        val joined = if (base == null) Edited(text, emptyList()) else RichText.concat(base.text, base.spans, text, emptyList())
        takeText(joined.text, joined.spans)
        mutable.update { it.copy(undo = u) }
        return u
    }

    /** Rewrite and translate replace the bar's own text (as plain text); Undo puts the old text and its formatting back. */
    fun replaceWithAi(text: String) {
        val s = mutable.value
        mutable.update { it.copy(undo = ComposerUndo(s.kind, s.text, s.kind, s.text, s.spans, s.spans)) }
        takeText(text)
    }

    suspend fun undoAi() {
        val u = mutable.value.undo ?: return
        // The target kind gets its own text back first, then the bar returns to what it was.
        if (u.targetKind != u.beforeKind) { takeText(u.targetText, u.targetSpans); flush(); switchTo(u.beforeKind) }
        takeText(u.beforeText, u.beforeSpans)
        mutable.update { s -> s.copy(undo = null, kind = u.beforeKind) }
    }

    /** Puts a text in the bar as it is (line breaks made one kind), with [spans] when it has formatting of its own; none by default. */
    fun takeText(text: String, spans: List<RichSpan> = emptyList()) {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n')
        mutable.update { it.copy(text = clean, spans = if (clean.length == text.length) RichText.normalize(clean, spans) else emptyList(), pending = emptyMap(), caret = null, open = true) }
        saveSoon()
    }

    private fun saveSoon() {
        saveJob?.cancel()
        saveJob = scope.launch { delay(saveDebounceMs); persist(snapshot(), leaving = false) }
    }

    fun flush() {
        saveJob?.cancel()
        val snap = snapshot()
        scope.launch { persist(snap, leaving = false) }
    }

    // MARK: Files

    /** Uploads picked files one by one; the limits count every file already in the bar, uploading or done, so a multi-pick cannot pass them. */
    fun attach(uris: List<String>, source: (String) -> Pair<String, Long?>) {
        val up = uploader ?: return
        for (uri in uris) {
            val (name, size) = source(uri)
            val item = AttachmentItem(UUID.randomUUID().toString(), AttachmentPolicy.cleanFilename(name), size ?: 0, uri = uri)
            val counted = mutable.value.attachments.filter { it.error == null }
            val done = counted.size
            val total = counted.sumOf { it.attachment?.sizeBytes?.toLong() ?: it.sizeBytes }
            mutable.update { it.copy(attachments = it.attachments + item, error = null) }
            scope.launch {
                val result: UploadResult? = try { up.upload(uri, done, total) } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
                val updated = when (result) {
                    is UploadResult.Done -> item.copy(attachment = result.attachment)
                    is UploadResult.Refused -> item.copy(error = result.reason.message)
                    null -> item.copy(error = "The file couldn't be uploaded.")
                }
                mutable.update { s -> s.copy(attachments = s.attachments.map { if (it.localId == item.localId) updated else it }) }
                saveSoon()
            }
        }
    }

    fun removeAttachment(localId: String) { mutable.update { s -> s.copy(attachments = s.attachments.filter { it.localId != localId }) }; saveSoon() }

    // MARK: Send

    /** The HTML of what is typed, as it would be sent (the preview shows the server's filling of it). */
    fun html(): String = mutable.value.let { RichText.toHtml(it.text, it.spans) }

    /**
     * The message as it would be sent now; the HTML is only what [RichText.toHtml] builds (escaped text and the tags the API keeps), and `text` the
     * plain rendering of the same content. A reply takes [status] once it is sent; a note never does.
     */
    fun outgoing(status: TicketStatus? = null): OutgoingMessage? {
        val s = mutable.value
        if (!s.canSend) return null
        val personal = s.personalFrom
        return OutgoingMessage(
            kind = s.kind, html = RichText.toHtml(s.text, s.spans), text = RichText.plain(s.text, s.spans), cc = if (s.kind == MessageKind.Reply) s.cc else emptyList(),
            to = if (s.kind == MessageKind.Reply) s.to.orEmpty() else emptyList(), bcc = if (s.kind == MessageKind.Reply) s.bcc else emptyList(),
            attachments = s.attachments.mapNotNull { it.attachment }, status = status.takeIf { s.kind == MessageKind.Reply },
            mailboxId = s.mailboxId.takeIf { s.kind == MessageKind.Reply && personal == null }, fromAccount = personal.takeIf { s.kind == MessageKind.Reply },
            fromAlias = s.fromAlias.takeIf { s.kind == MessageKind.Reply && personal == null }, savedReplyIds = s.savedReplies.map { it.id }.distinct().takeIf { s.kind == MessageKind.Reply }.orEmpty(),
        )
    }

    /** The bar emptied for the next message: what is typed, the recipients, the files and the From choice. The sealed draft is the caller's to clear. */
    private fun clearBar() {
        mutable.update { it.copy(text = "", spans = emptyList(), pending = emptyMap(), caret = null, cc = emptyList(), to = null, bcc = emptyList(), showCopies = false, replyAllAdded = emptyList(), attachments = emptyList(), savedReplies = emptyList(), sending = false, open = false, error = null, fromAccount = null, fromAlias = null, fromPicked = false, mailboxId = null, undo = null) }
    }

    /** A reply of this ticket is waiting out its undo hold. */
    private fun onHold(): Boolean = holding?.hold?.held?.value?.any { it.ticketId == ticketId } == true

    /** What the bar holds now, for Undo to put back. */
    private fun restoreState(status: TicketStatus?): Restore = mutable.value.let { s ->
        Restore(s.kind, s.text, s.spans, s.cc, s.to, s.bcc, s.mailboxId, s.fromAccount, s.fromAlias, s.fromPicked, status, s.attachments, s.savedReplies)
    }

    /**
     * Sends the message. A reply waits out the workspace's undo hold first ([HoldConfig]): the bar clears at once, nothing is posted until the hold ends, and its sealed
     * draft stays until then; Undo ([takeBack]) puts the whole bar back. With no hold (0 seconds, no hold given, or a note) it is queued in the thread and clears the
     * bar and its draft at once (as iOS does): from then on the thread's own "not delivered, Retry" is the only way to send it again. The delivery runs in this
     * composer's scope, so leaving the screen does not cancel it. True when the message was queued or held.
     */
    suspend fun send(status: TicketStatus? = null): Boolean {
        val message = outgoing(status) ?: return false
        val me = author() ?: return false
        val h = holding
        val seconds = if (h != null && message.kind == MessageKind.Reply) h.seconds() else 0
        if (h != null && seconds > 0) {
            val restore = restoreState(status)
            saveJob?.cancel()
            // The sealed draft is written before the bar clears, so a reply that is only held is never kept in memory alone.
            owner?.let { acc -> if (account()?.id == acc.id) drafts.save(acc, ticketId, DraftKind.Reply, Draft(restore.text, restore.cc, restore.attachments.mapNotNull { it.attachment?.id }, to = restore.to.orEmpty(), bcc = restore.bcc, spans = restore.spans)) }
            clearBar()
            h.hold.submit(ticketId, message, restore, me, h.origin(), seconds, h.api(), h.label())
            return true
        }
        val localId = store.enqueue(message, me)
        saveJob?.cancel()
        val kind = draftKind(message.kind)
        owner?.let { acc -> scope.launch { drafts.clear(acc, ticketId, kind) } }
        clearBar()
        scope.launch {
            try {
                store.deliver(localId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The thread shows the failed message with Retry and the reason; nothing else to do here.
            }
        }
        return true
    }

    /** Runs [change] on the bar as a reply: a bar that is a note first switches to the reply (its own draft read in), so a reply never lands in a note. */
    private fun intoReply(change: (ComposerState) -> ComposerState) {
        if (mutable.value.kind == MessageKind.Reply) { mutable.update(change); saveSoon() }
        else scope.launch { switchTo(MessageKind.Reply); mutable.update(change); saveSoon() }
    }

    /** Undo: a held reply goes back into the bar as it was; what was typed since stays after it, and the recipients and From choice are kept as typed since. */
    fun takeBack(r: Restore) = intoReply { s ->
        val blank = s.text.isBlank()
        val joined = if (blank) Edited(r.text, r.spans) else RichText.concat(r.text, r.spans, s.text, s.spans)
        s.copy(
            text = joined.text, spans = joined.spans, pending = emptyMap(), caret = null, open = true, error = null,
            cc = if (blank) r.cc else s.cc, to = if (blank) r.to else s.to, bcc = if (blank) r.bcc else s.bcc,
            showCopies = s.showCopies || (blank && (r.cc.isNotEmpty() || r.bcc.isNotEmpty() || !r.to.isNullOrEmpty())),
            attachments = s.attachments + r.attachments.filter { a -> s.attachments.none { it.localId == a.localId } },
            savedReplies = (r.savedReplies + s.savedReplies).distinctBy { it.id },
            mailboxId = if (blank) r.mailboxId else s.mailboxId, fromAccount = if (blank) r.fromAccount else s.fromAccount,
            fromAlias = if (blank) r.fromAlias else s.fromAlias, fromPicked = if (blank) r.fromPicked else s.fromPicked,
        )
    }

    /**
     * Schedules the reply in the bar for [at]: the server holds it and sends it then (`POST /reply-draft/schedule`). A note cannot be scheduled. The bar clears
     * only once the server took it; a refusal is thrown and the bar stays as it was. False, and nothing asked, for a note or an empty bar.
     */
    suspend fun schedule(at: Instant, status: TicketStatus? = null): Boolean {
        if (mutable.value.kind != MessageKind.Reply) return false
        val message = outgoing(status) ?: return false
        store.schedule(message, at)
        saveJob?.cancel()
        owner?.let { acc -> scope.launch { drafts.clear(acc, ticketId, DraftKind.Reply) } }
        clearBar()
        return true
    }

    /** A cancelled schedule's words, recipients, From address and files go back into the bar (as plain text: the server keeps the sanitized HTML). */
    fun takeSchedule(d: ReplyDraft) = intoReply { s ->
        val text = HtmlText.toPlain(d.bodyHtml).trim()
        val blank = s.text.isBlank()
        val joined = if (blank) Edited(text, emptyList()) else RichText.concat(text, emptyList(), s.text, s.spans)
        s.copy(
            text = joined.text, spans = joined.spans, pending = emptyMap(), caret = null, open = true, error = null,
            cc = if (blank) d.cc else s.cc, to = if (blank) d.to else s.to, bcc = if (blank) d.bcc else s.bcc,
            showCopies = s.showCopies || (blank && (d.cc.isNotEmpty() || d.bcc.isNotEmpty() || !d.to.isNullOrEmpty())),
            attachments = s.attachments + d.attachments.filter { a -> s.attachments.none { it.localId == a.id } }.map { AttachmentItem(it.id, it.filename, it.sizeBytes.toLong(), attachment = it) },
            mailboxId = if (blank) d.mailboxId else s.mailboxId,
            fromAccount = if (blank && d.fromAccount != null) d.fromAccount else s.fromAccount, fromPicked = s.fromPicked || (blank && d.fromAccount != null),
        )
    }
}
