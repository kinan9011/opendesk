package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.files.AttachmentPolicy
import de.swovo.opendesk.core.files.AttachmentUploader
import de.swovo.opendesk.core.files.UploadResult
import de.swovo.opendesk.core.model.MailAccount
import de.swovo.opendesk.core.model.MailAddress
import de.swovo.opendesk.core.model.MailIdentity
import de.swovo.opendesk.core.model.MailMessage
import de.swovo.opendesk.core.model.MailThreadAccount
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

enum class MailComposeMode(val wire: String) { New("new"), Reply("reply"), ReplyAll("reply_all"), Forward("forward") }

/** An address the composer can send from: an account and one of its addresses. */
data class MailSender(val accountId: String, val accountLabel: String, val color: String, val email: String, val name: String, val signatureHtml: String) {
    val id: String get() = "$accountId/$email"
    val line: String get() = if (name.isEmpty()) email else "$name <$email>"
}

/** Every address the person can send from, account by account, the default address first (iOS `MailStore.senders`). */
fun mailSenders(accounts: List<MailAccount>): List<MailSender> = accounts.flatMap { a ->
    sendersOf(a.id, a.label, a.color, a.email, a.displayName, a.signatureHtml, a.identities, a.defaultFrom)
}

fun mailSenders(account: MailThreadAccount): List<MailSender> = sendersOf(account.id, account.label, account.color, account.email, account.displayName, account.signatureHtml, account.identities, account.defaultFrom)

private fun sendersOf(id: String, label: String, color: String, email: String, displayName: String, signature: String, identities: List<MailIdentity>, defaultFrom: String): List<MailSender> {
    val usable = identities.filter { it.canSend }
    if (usable.isEmpty()) return listOf(MailSender(id, label, color, email.lowercase(), displayName, signature))
    val ordered = usable.sortedWith { a, b ->
        val da = a.email == defaultFrom.lowercase() || a.isDefault; val db = b.email == defaultFrom.lowercase() || b.isDefault
        if (da != db) (if (da) -1 else 1) else if (a.primary != b.primary) (if (a.primary) -1 else 1) else 0
    }
    return ordered.map { i -> MailSender(id, label, color, i.email, i.fromName.ifEmpty { i.displayName.ifEmpty { displayName } }, if (i.primary) i.filledSignatureHtml ?: signature else i.signature) }
}

data class ComposeFile(val localId: String, val name: String, val size: Long, val uploadId: String? = null, val draftIndex: String? = null, val failed: String? = null) {
    val uploading: Boolean get() = uploadId == null && draftIndex == null && failed == null
}

enum class SaveState { Idle, Saving, Saved, Failed }

data class ComposeState(
    val senders: List<MailSender> = emptyList(),
    val sender: MailSender? = null,
    val to: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val subject: String = "",
    val body: String = "",
    val signatureHtml: String = "",
    val signatureRemoved: Boolean = false,
    val forwardAttachments: Boolean = true,
    val files: List<ComposeFile> = emptyList(),
    val draftId: String? = null,
    val saveState: SaveState = SaveState.Idle,
    val sending: Boolean = false,
    val sent: MailMessage? = null,
    val error: String? = null,
) {
    val hasRecipient: Boolean get() = (to + cc + bcc).isNotEmpty()
    val uploading: Boolean get() = files.any { it.uploading }
}

/** Everything a send or a save would carry, taken at one moment (before any reset): its hash decides whether a retry may reuse its key. */
class ComposeSnapshot(
    val mode: MailComposeMode, val sender: MailSender?, val to: List<String>, val cc: List<String>, val bcc: List<String>, val subject: String,
    val bodyHtml: String, val uploadIds: List<String>, val keepIds: List<String>, val forwardAttachments: Boolean, val text: String,
) {
    val hash: Int get() = listOf(mode.wire, sender?.id, to, cc, bcc, subject, bodyHtml, uploadIds, keepIds, forwardAttachments).hashCode()
}

/**
 * One message being written: new mail, a reply, reply all or a forward (iOS `MailComposeStore`). The text is plain; the HTML sent is
 * only ever escaped text plus the account's signature block and, for a forward, the original quoted from escaped fields. The
 * store belongs to the account it was made for ([owner]): its saves, sealed or at the provider, re-check that account when they run, and
 * the sealed copy (`DraftKind.MailCompose`, the only thing kept) is written under it alone. A send runs in the container's scope.
 */
class MailComposeStore(
    val mode: MailComposeMode,
    val threadId: String?,
    val original: MailMessage?,
    senders: List<MailSender>,
    ownEmails: Set<String>,
    initialTo: List<String> = emptyList(),
    private val api: ApiClient,
    private val owner: DeviceAccount?,
    private val account: () -> DeviceAccount?,
    private val known: (DeviceAccount) -> Boolean,
    private val drafts: DraftStore,
    private val scope: CoroutineScope,
    private val uploader: AttachmentUploader? = null,
    private val newKey: () -> String = { UUID.randomUUID().toString() },
    private val saveDebounceMs: Long = 2000,
    private val onSent: (MailMessage) -> Unit = {},
) {
    private val mutable = MutableStateFlow(ComposeState(senders = senders))
    val state: StateFlow<ComposeState> = mutable.asStateFlow()
    private var saveJob: Job? = null
    private val saveLock = Mutex()
    private var dirty = false
    private var sendKey: String? = null; private var sendHash = 0
    /** Set by the first tap on Send and never by another: the one place that decides a message is being sent. */
    private val sendClaimed = java.util.concurrent.atomic.AtomicBoolean(false)
    private var saveKey: String? = null; private var saveHash = 0
    /**
     * The name of the sealed copy: the mode and the target are part of it, so a reply never comes back as a forward of the same
     * conversation, and a new message never comes back into "write to this contact".
     */
    private val localKey: String = when {
        threadId != null && Ids.ok(threadId) -> mode.wire.replace("_", "") + "-" + threadId
        initialTo.isNotEmpty() -> "newto-" + Integer.toHexString(initialTo.map { it.lowercase() }.hashCode())
        else -> "new"
    }

    init {
        val preferred = preferredSender(senders, original)
        var to = emptyList<String>(); var cc = emptyList<String>(); var subject = ""
        if (original != null) {
            val s = original.subject
            subject = when (mode) {
                MailComposeMode.Reply, MailComposeMode.ReplyAll -> if (s.lowercase().startsWith("re:")) s else "Re: $s"
                MailComposeMode.Forward -> if (s.lowercase().startsWith("fwd:")) s else "Fwd: $s"
                MailComposeMode.New -> ""
            }
            val fromSelf = original.from.email.lowercase() in ownEmails
            val primary = original.replyTo.ifEmpty { if (fromSelf) original.to else listOf(original.from) }
            when (mode) {
                MailComposeMode.Reply -> to = unique(primary.map { it.email }, emptySet())
                MailComposeMode.ReplyAll -> {
                    to = unique(primary.map { it.email }, ownEmails)
                    cc = unique((if (fromSelf) emptyList() else original.to).plus(original.cc).map { it.email }, ownEmails + to.map { it.lowercase() })
                }
                else -> Unit
            }
        }
        if (initialTo.isNotEmpty()) to = initialTo
        mutable.update { it.copy(sender = preferred, signatureHtml = preferred?.signatureHtml.orEmpty(), to = to, cc = cc, subject = subject) }
        dirty = false
    }

    private fun preferredSender(senders: List<MailSender>, original: MailMessage?): MailSender? {
        if (original != null) {
            val own = original.ownAddress?.lowercase()
            senders.firstOrNull { it.accountId == original.accountId && it.email == own }?.let { return it }
            senders.firstOrNull { it.accountId == original.accountId }?.let { return it }
        }
        return senders.firstOrNull()
    }

    private fun unique(emails: List<String>, excluding: Set<String>): List<String> {
        val seen = mutableSetOf<String>()
        return emails.filter { e -> val k = e.lowercase(); k.isNotEmpty() && k !in excluding && seen.add(k) }
    }

    // MARK: Editing

    private fun changed() { dirty = true; saveSoon() }
    fun setTo(v: List<String>) { mutable.update { it.copy(to = v, error = null) }; changed() }
    fun setCc(v: List<String>) { mutable.update { it.copy(cc = v, error = null) }; changed() }
    fun setBcc(v: List<String>) { mutable.update { it.copy(bcc = v, error = null) }; changed() }
    fun setSubject(v: String) { mutable.update { it.copy(subject = v, error = null) }; changed() }
    fun setBody(v: String) { mutable.update { it.copy(body = v, error = null) }; changed() }
    fun setForwardAttachments(v: Boolean) { mutable.update { it.copy(forwardAttachments = v) }; changed() }
    fun setSender(s: MailSender) {
        mutable.update { st -> st.copy(sender = s, signatureHtml = if (st.signatureRemoved) st.signatureHtml else s.signatureHtml) }
        changed()
    }
    fun removeSignature() { mutable.update { it.copy(signatureRemoved = true, signatureHtml = "") }; changed() }

    /** Continues a saved draft of the provider (a draft message opened from the thread). */
    fun continueDraft(draft: MailMessage) {
        val (text, signature) = splitSignature(draft.bodyHtml)
        mutable.update { s ->
            s.copy(
                draftId = draft.draftId ?: draft.id, to = draft.to.map { it.email }, cc = draft.cc.map { it.email }, bcc = draft.bcc.map { it.email }, subject = draft.subject,
                body = text, signatureHtml = signature.orEmpty(), signatureRemoved = signature == null, saveState = SaveState.Saved,
                sender = s.senders.firstOrNull { it.accountId == draft.accountId && it.email == (draft.ownAddress ?: draft.from.email).lowercase() } ?: s.sender,
                files = draft.files.map { ComposeFile("draft-" + it.id, it.filename, it.size.toLong(), draftIndex = it.id) },
            )
        }
        dirty = false
    }

    // MARK: Files

    fun attach(uris: List<String>, source: (String) -> Pair<String, Long?>) {
        val up = uploader ?: return
        for (uri in uris) {
            val (name, size) = source(uri)
            val item = ComposeFile(UUID.randomUUID().toString(), AttachmentPolicy.cleanFilename(name), size ?: 0)
            val counted = mutable.value.files.filter { it.failed == null }
            val done = counted.size; val total = counted.sumOf { it.size }
            mutable.update { it.copy(files = it.files + item, error = null) }
            scope.launch {
                val result: UploadResult? = try { up.upload(uri, done, total) } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
                val updated = when (result) {
                    is UploadResult.Done -> item.copy(uploadId = result.attachment.id)
                    is UploadResult.Refused -> item.copy(failed = result.reason.message)
                    null -> item.copy(failed = "The file couldn't be uploaded.")
                }
                mutable.update { s -> s.copy(files = s.files.map { if (it.localId == item.localId) updated else it }) }
                changed()
            }
        }
    }

    fun removeFile(localId: String) { mutable.update { s -> s.copy(files = s.files.filter { it.localId != localId }) }; changed() }

    // MARK: Snapshot, bodies

    /** What would be sent now, read at once: nothing is read later from a state that may have been reset. */
    fun snapshot(): ComposeSnapshot {
        val s = mutable.value
        return ComposeSnapshot(mode, s.sender, s.to, s.cc, s.bcc, s.subject, html(s), s.files.mapNotNull { it.uploadId }, s.files.mapNotNull { it.draftIndex }, s.forwardAttachments, s.body)
    }

    private fun html(s: ComposeState): String {
        var out = HtmlText.fromPlain(s.body)
        if (!s.signatureRemoved && s.signatureHtml.isNotEmpty()) out += """<div class="od-signature">${s.signatureHtml}</div>"""
        if (mode == MailComposeMode.Forward && original != null) out += forwardBlock(original)
        return out
    }

    private fun draftJson(snap: ComposeSnapshot, forNew: Boolean): JsonElement = jsonBody(
        "account_id" to if (forNew) snap.sender?.accountId else null, "mode" to if (forNew) mode.wire else null, "message_id" to if (forNew) original?.id else null,
        "to" to snap.to.arr(), "cc" to snap.cc.arr(), "bcc" to snap.bcc.arr(), "subject" to snap.subject, "body_html" to snap.bodyHtml,
        "attachment_ids" to snap.uploadIds.takeIf { it.isNotEmpty() }?.arr(), "keep_attachments" to if (forNew) null else snap.keepIds.arr(),
        "forward_attachments" to if (mode == MailComposeMode.Forward) snap.forwardAttachments else null, "from_email" to snap.sender?.email,
    )

    private fun List<String>.arr() = JsonArray(map { JsonPrimitive(it) })

    // MARK: Saving (sealed copy and provider draft)

    private fun saveSoon() {
        val snap = snapshot()
        saveJob?.cancel()
        saveJob = scope.launch { delay(saveDebounceMs); persistLocal(snap, leaving = false); saveDraft(snap) }
    }

    /** The sealed copy: text, recipients and subject as typed, under the account this store was made for, and only while that account is open (or, leaving, still signed in). */
    private suspend fun persistLocal(snap: ComposeSnapshot, leaving: Boolean) {
        // What was sent is not a draft: nothing is written back once the provider accepted it.
        if (mutable.value.sent != null || sendClaimed.get()) return
        val acc = owner ?: return
        if (leaving) { if (!known(acc)) return } else if (account()?.id != acc.id) return
        drafts.save(acc, localKey, DraftKind.MailCompose, Draft(snap.text, cc = snap.cc, to = snap.to, bcc = snap.bcc, subject = snap.subject))
    }

    /** Restores the sealed copy into an empty form (a crash, or leaving and coming back). */
    suspend fun restoreLocal() {
        val acc = owner ?: return
        val stored = drafts.load(acc, localKey, DraftKind.MailCompose) ?: return
        mutable.update { s -> if (s.body.isBlank() && s.draftId == null) s.copy(body = stored.text, cc = s.cc.ifEmpty { stored.cc }, to = s.to.ifEmpty { stored.to }, bcc = s.bcc.ifEmpty { stored.bcc }, subject = s.subject.ifEmpty { stored.subject }) else s }
    }

    suspend fun flushForLeave() { saveJob?.cancel(); persistLocal(snapshot(), leaving = true) }
    fun cancel() { saveJob?.cancel() }

    /** Saves at the provider (single flight: two saves never both create a draft). Nothing when nothing changed, nothing is written, or the account is not the open one. */
    suspend fun saveDraft(snap: ComposeSnapshot = snapshot()) {
        saveLock.withLock {
            val acc = owner
            if (acc != null && account()?.id != acc.id) return
            val s = mutable.value
            if (!dirty || s.sending || s.sent != null || sendClaimed.get() || snap.sender == null) return
            if (s.draftId == null && snap.text.isBlank() && snap.uploadIds.isEmpty() && snap.to.isEmpty() && snap.subject.isBlank()) return
            dirty = false
            mutable.update { it.copy(saveState = SaveState.Saving) }
            try {
                val message: MailMessage = if (s.draftId != null) {
                    api.send(de.swovo.opendesk.core.net.ApiRequest("PUT", "v1/collab/drafts/${Ids.require(s.draftId)}", body = draftJson(snap, false).toString()), MailMessage.serializer())
                } else {
                    if (saveKey == null || snap.hash != saveHash) { saveKey = newKey(); saveHash = snap.hash }
                    api.post("v1/collab/drafts", draftJson(snap, true), idempotencyKey = saveKey)
                }
                val id = message.draftId ?: message.id
                mutable.update { st ->
                    // The uploads are part of the draft now: they are kept by their place in it.
                    st.copy(draftId = id, files = adoptDraftFiles(st.files, message.files), saveState = SaveState.Saved)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                dirty = true
                mutable.update { it.copy(saveState = SaveState.Failed) }
            }
        }
    }

    // MARK: Send, discard

    /**
     * Sends the message (the draft when there is one). One key for what is sent: a retry of the same message reuses it, any change (text,
     * recipients, subject, files, sender) makes a new one. It runs in the container's scope, so leaving the sheet does not cancel it.
     * The result is true once the provider accepted it; a failure keeps everything in the form.
     */
    fun send(): Deferred<Boolean> {
        // One claim, taken here and now (not after waiting for a save): a second tap finds it taken and sends nothing.
        if (!sendClaimed.compareAndSet(false, true)) return kotlinx.coroutines.CompletableDeferred(false)
        val snap = snapshot()
        // The key is made for this message before anything waits, so a second message can never take its place.
        if (sendKey == null || snap.hash != sendHash) { sendKey = newKey(); sendHash = snap.hash }
        val key = sendKey
        return scope.async {
            val s = mutable.value
            if (snap.sender == null) { sendClaimed.set(false); fail("Connect a mail account to send mail."); return@async false }
            if (!s.hasRecipient) { sendClaimed.set(false); fail("Add at least one recipient."); return@async false }
            if (s.uploading) { sendClaimed.set(false); fail("Wait for the uploads to finish."); return@async false }
            saveJob?.cancel()
            saveLock.withLock { }
            mutable.update { it.copy(sending = true, error = null) }
            try {
                val draftId = mutable.value.draftId
                val sent: MailMessage = if (draftId != null) {
                    api.post("v1/collab/drafts/${Ids.require(draftId)}/send", draftJson(snap, false), idempotencyKey = key)
                } else {
                    val body = jsonBody(
                        "account_id" to snap.sender.accountId, "mode" to mode.wire, "message_id" to original?.id, "to" to snap.to.arr(), "cc" to snap.cc.takeIf { it.isNotEmpty() }?.arr(), "bcc" to snap.bcc.takeIf { it.isNotEmpty() }?.arr(),
                        "subject" to snap.subject, "body_html" to snap.bodyHtml, "attachment_ids" to snap.uploadIds.takeIf { it.isNotEmpty() }?.arr(),
                        "forward_attachments" to if (mode == MailComposeMode.Forward) snap.forwardAttachments else null, "from_email" to snap.sender.email,
                    )
                    api.post("v1/collab/messages", body, idempotencyKey = key)
                }
                dirty = false
                mutable.update { it.copy(sending = false, sent = sent) }
                owner?.let { drafts.clear(it, localKey, DraftKind.MailCompose) }
                onSent(sent)
                true
            } catch (c: CancellationException) {
                sendClaimed.set(false)
                throw c
            } catch (e: Exception) {
                // A failed send may be tried again (the same key goes with an unchanged message).
                sendClaimed.set(false)
                fail(if (e is ApiError.Problem && e.status == 403) "You can't send from this account." else "Couldn't send. Try again.")
                false
            }
        }
    }

    private fun fail(message: String) { mutable.update { it.copy(sending = false, error = message) } }

    /** Discards the draft at the provider too, and the sealed copy. */
    suspend fun discard() {
        saveJob?.cancel(); dirty = false
        saveLock.withLock { }
        owner?.let { drafts.clear(it, localKey, DraftKind.MailCompose) }
        val id = mutable.value.draftId ?: return
        api.delete("v1/collab/drafts/${Ids.require(id)}")
        mutable.update { it.copy(draftId = null) }
    }

    /** Closing keeps what was written as a draft. */
    suspend fun close() { saveJob?.cancel(); persistLocal(snapshot(), leaving = false); saveDraft() }

    companion object {
        /** After a draft save: the files that were uploads are the draft's own now, matched one to one to what the provider kept. */
        fun adoptDraftFiles(local: List<ComposeFile>, saved: List<de.swovo.opendesk.core.model.MailAttachment>): List<ComposeFile> =
        run {
            // Each kept file is taken once, in order: two uploads with one name are two files of the draft, never one.
            val taken = mutableSetOf<String>()
            local.map { f ->
                f.uploadId?.let { _ -> saved.firstOrNull { it.filename == f.name && it.id !in taken }?.also { taken += it.id }?.let { m -> f.copy(uploadId = null, draftIndex = m.id) } } ?: f
            }
        }

        /** The original, quoted from escaped fields (the stored HTML of the original goes to the server only, which sanitizes it again). */
        fun forwardBlock(m: MailMessage): String {
            fun list(a: List<MailAddress>) = a.joinToString(", ") { HtmlText.escape(if (it.name.isEmpty()) it.email else "${it.name} <${it.email}>") }
            val header = listOf("---------- Forwarded message ---------", "From: " + list(listOf(m.from)), "Date: " + HtmlText.escape(m.sentAt), "Subject: " + HtmlText.escape(m.subject), "To: " + list(m.to)).joinToString("<br>")
            val body = m.bodyHtml.ifEmpty { HtmlText.fromPlain(m.bodyText) }
            return """<br><div class="od-forward">$header<br><br>$body</div>"""
        }

        /** A draft's text and its signature block. */
        fun splitSignature(html: String): Pair<String, String?> {
            val m = Regex("""(?is)<div class="od-signature">(.*)</div>\s*$""").find(html) ?: return HtmlText.toPlain(html) to null
            return HtmlText.toPlain(html.substring(0, m.range.first)) to m.groupValues[1]
        }
    }
}
