package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.files.AttachmentPolicy
import de.swovo.opendesk.core.files.AttachmentUploader
import de.swovo.opendesk.core.files.UploadResult
import de.swovo.opendesk.core.model.Attachment
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.ReplyRecipients
import de.swovo.opendesk.core.model.SavedReply
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.session.DeviceAccount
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
import java.util.UUID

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
) {
    /** The personal address this reply goes out from: the one chosen, else the default; null is the ticket's reply address. */
    val personalFrom: de.swovo.opendesk.core.model.MessageFromAccount? get() = if (fromPicked) fromAccount else defaultFrom

    val canSend: Boolean get() = !sending && attachments.none { it.uploading } && (text.isNotBlank() || attachments.any { it.attachment != null })
}

/** The statuses "Send and set status" offers, in the web's order: pending, on hold, solved; never the one the ticket is in. */
fun sendStatuses(current: TicketStatus?): List<TicketStatus> = listOf(TicketStatus.Pending, TicketStatus.OnHold, TicketStatus.Solved).filter { it != current }

/** What an AI text replaced: the composer as it was (kind and text) and the target kind's own text, so Undo puts back both. */
data class ComposerUndo(val beforeKind: MessageKind, val beforeText: String, val targetKind: MessageKind, val targetText: String)

/**
 * The reply bar's state for one ticket: what is typed (kept as a sealed draft per ticket and kind, restored when the ticket opens
 * again), the files attached, the saved replies used, and the send. It holds the text as typed; the HTML sent is [HtmlText.fromPlain]
 * of it, so it is only ever escaped text, and `{{ }}` stays as typed for the server to fill (contracts/templates.md).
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
        val merged = sync(kind, mutable.value.let { Draft(it.text, it.cc, it.attachments.mapNotNull { a -> a.attachment?.id }, to = it.to.orEmpty(), bcc = it.bcc) }, force = true)
        if (merged.text.isNotBlank()) saveSoon()
    }

    /** Reads the stored draft of [kind] once, and returns what should be saved: the stored text and what was typed, without losing either. */
    private suspend fun sync(kind: DraftKind, typed: Draft, force: Boolean = false): Draft {
        val acc = owner ?: return typed
        if (!force && kind in synced) return typed
        val stored = drafts.load(acc, ticketId, kind)
        synced += kind
        if (stored == null || stored.text.isBlank()) return typed
        val merged = if (typed.text.isBlank()) stored else if (stored.text in typed.text) typed else typed.copy(text = stored.text.trimEnd() + "\n\n" + typed.text, cc = typed.cc.ifEmpty { stored.cc }, to = typed.to.ifEmpty { stored.to }, bcc = typed.bcc.ifEmpty { stored.bcc })
        mutable.update {
            if (draftKind(it.kind) == kind && (it.text == typed.text)) it.copy(
                text = merged.text, cc = merged.cc, to = merged.to.ifEmpty { null }, bcc = merged.bcc, open = merged.text.isNotBlank() || it.open,
                showCopies = it.showCopies || merged.cc.isNotEmpty() || merged.bcc.isNotEmpty() || merged.to.isNotEmpty(),
            ) else it
        }
        return merged
    }

    private class Snapshot(val kind: DraftKind, val draft: Draft)

    private fun snapshot(): Snapshot {
        val s = mutable.value
        return Snapshot(draftKind(s.kind), Draft(s.text, s.cc, s.attachments.mapNotNull { it.attachment?.id }, to = s.to.orEmpty(), bcc = s.bcc))
    }

    /** Writes a snapshot (taken when the save was asked for, not when it runs) under the account this composer was made for. */
    private suspend fun persist(snap: Snapshot, leaving: Boolean) {
        val acc = owner ?: return
        if (leaving) { if (!known(acc)) return } else if (account()?.id != acc.id) return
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
        mutable.update { it.copy(kind = kind, text = "", cc = emptyList(), to = null, bcc = emptyList(), showCopies = false, replyAllAdded = emptyList(), attachments = emptyList(), savedReplies = emptyList(), error = null) }
        scope.launch { restore() }
    }

    fun edit(text: String) {
        mutable.update { it.copy(text = text, error = null, open = true) }
        onTyping()
        saveSoon()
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
        mutable.update { it.copy(text = if (it.text.isBlank()) text else it.text.trimEnd() + "\n\n" + text, savedReplies = it.savedReplies + reply, open = true, error = null) }
        saveSoon()
    }

    /** Puts a shared draft (a teammate's or the AI's) into the field. */
    /** Switches to [kind] and waits until that kind's stored draft has been read into the bar (so what is put in next is not merged or lost). */
    private suspend fun switchTo(kind: MessageKind) {
        if (kind == mutable.value.kind) return
        flush()
        mutable.update { it.copy(kind = kind, text = "", cc = emptyList(), to = null, bcc = emptyList(), showCopies = false, replyAllAdded = emptyList(), attachments = emptyList(), savedReplies = emptyList(), error = null) }
        restore()
    }

    /**
     * Puts an AI text in the bar as the given [kind]. Nothing typed or stored is lost: the text goes after what the kind's own draft already
     * holds, and [undoAi] puts back both the kind and the text the bar had, and the kind's own text.
     */
    suspend fun applyAi(kind: MessageKind, text: String): ComposerUndo {
        val before = mutable.value
        switchTo(kind)
        val target = mutable.value.text
        val u = ComposerUndo(before.kind, before.text, kind, if (before.kind == kind) before.text else target)
        takeText(if (target.isBlank() || before.kind == kind && target == before.text) text.let { if (before.kind == kind && before.text.isNotBlank()) before.text.trimEnd() + "\n\n" + it else it } else target.trimEnd() + "\n\n" + text)
        mutable.update { it.copy(undo = u) }
        return u
    }

    /** Rewrite and translate replace the bar's own text; Undo puts the old text back. */
    fun replaceWithAi(text: String) {
        val s = mutable.value
        mutable.update { it.copy(undo = ComposerUndo(s.kind, s.text, s.kind, s.text)) }
        takeText(text)
    }

    suspend fun undoAi() {
        val u = mutable.value.undo ?: return
        // The target kind gets its own text back first, then the bar returns to what it was.
        if (u.targetKind != u.beforeKind) { takeText(u.targetText); flush(); switchTo(u.beforeKind) }
        takeText(u.beforeText)
        mutable.update { s -> s.copy(undo = null, kind = u.beforeKind) }
    }

    fun takeText(text: String) { mutable.update { it.copy(text = text, open = true) }; saveSoon() }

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

    /** The message as it would be sent now; the HTML is only ever the escaped text. A reply takes [status] once it is sent; a note never does. */
    fun outgoing(status: TicketStatus? = null): OutgoingMessage? {
        val s = mutable.value
        if (!s.canSend) return null
        val personal = s.personalFrom
        return OutgoingMessage(
            kind = s.kind, html = HtmlText.fromPlain(s.text), text = s.text, cc = if (s.kind == MessageKind.Reply) s.cc else emptyList(),
            to = if (s.kind == MessageKind.Reply) s.to.orEmpty() else emptyList(), bcc = if (s.kind == MessageKind.Reply) s.bcc else emptyList(),
            attachments = s.attachments.mapNotNull { it.attachment }, status = status.takeIf { s.kind == MessageKind.Reply },
            mailboxId = s.mailboxId.takeIf { s.kind == MessageKind.Reply && personal == null }, fromAccount = personal.takeIf { s.kind == MessageKind.Reply },
            fromAlias = s.fromAlias.takeIf { s.kind == MessageKind.Reply && personal == null }, savedReplyIds = s.savedReplies.map { it.id }.distinct().takeIf { s.kind == MessageKind.Reply }.orEmpty(),
        )
    }

    /**
     * Queues the message in the thread and clears the bar and its draft at once (as iOS does): from then on the thread's own
     * "not delivered, Retry" is the only way to send it again. The delivery runs in this composer's scope, so leaving the screen
     * does not cancel it. True when the message was queued.
     */
    suspend fun send(status: TicketStatus? = null): Boolean {
        val message = outgoing(status) ?: return false
        val me = author() ?: return false
        val localId = store.enqueue(message, me)
        saveJob?.cancel()
        val kind = draftKind(message.kind)
        owner?.let { acc -> scope.launch { drafts.clear(acc, ticketId, kind) } }
        mutable.update { it.copy(text = "", cc = emptyList(), to = null, bcc = emptyList(), showCopies = false, replyAllAdded = emptyList(), attachments = emptyList(), savedReplies = emptyList(), sending = false, open = false, error = null, fromAccount = null, fromAlias = null, fromPicked = false, mailboxId = null, undo = null) }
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
}
