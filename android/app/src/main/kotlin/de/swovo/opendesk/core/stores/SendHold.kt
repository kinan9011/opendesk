package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.MessageFromAccount
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.SavedReply
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.support.RichSpan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The account and workspace a reply was written in: it is sent there whatever is open by the time it goes. */
data class HeldOrigin(val accountId: String?, val workspaceId: String?)

/** Everything the reply bar held when Send was pressed, so Undo puts the bar back exactly as it was. */
data class Restore(
    val kind: MessageKind,
    val text: String,
    val spans: List<RichSpan>,
    val cc: List<String>,
    /** Null: the customer's reply address. */
    val to: List<String>?,
    val bcc: List<String>,
    val mailboxId: String?,
    val fromAccount: MessageFromAccount?,
    val fromAlias: String?,
    val fromPicked: Boolean,
    val status: TicketStatus?,
    val attachments: List<AttachmentItem>,
    val savedReplies: List<SavedReply>,
)

/** A reply waiting out the undo window: nothing of it has reached the server. [api] is the client of the account it was written in. */
data class HeldSend(
    val id: String,
    val ticketId: String,
    val message: OutgoingMessage,
    val restore: Restore,
    val author: UserRef,
    val origin: HeldOrigin,
    val seconds: Int,
    val releaseAtMs: Long,
    val api: ApiClient? = null,
    /** What the countdown calls it ("Ticket 12"). */
    val label: String = "",
)

/**
 * The app's hold on a reply (contracts/api.md `undo_send_seconds`): the API never delays, so the reply waits here, outside the reply bar and the
 * open ticket, and is posted only when its time ends. A reply with no hold (0 seconds) or a note goes at once. Whoever takes a hold out of the list
 * owns it: a release that has begun cannot be undone, and an undone reply is never posted. [flush] sends holds early (sign-out, another account or
 * workspace). Memory only: a reply lost with the process is still the ticket's sealed draft, which is cleared only once its send succeeded.
 */
class SendHold(
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
    /** Posts the reply as the account and in the workspace it was written in; false when it did not go. */
    private val deliver: suspend (HeldSend) -> Boolean,
    private val onUndone: (HeldSend) -> Unit = {},
    private val onFailed: (HeldSend) -> Unit = {},
) {
    private val mutable = MutableStateFlow<List<HeldSend>>(emptyList())
    val held: StateFlow<List<HeldSend>> = mutable.asStateFlow()
    private val timers = ConcurrentHashMap<String, Job>()
    private val lock = Any()

    /** True when the reply is held; false when it went at once (no hold set, or a note). */
    fun submit(ticketId: String, message: OutgoingMessage, restore: Restore, author: UserRef, origin: HeldOrigin, seconds: Int, api: ApiClient? = null, label: String = ""): Boolean {
        val item = HeldSend(UUID.randomUUID().toString(), ticketId, message, restore, author, origin, seconds, nowMs() + seconds * 1000L, api, label)
        if (seconds <= 0 || message.kind != MessageKind.Reply) {
            scope.launch { run(item) }
            return false
        }
        synchronized(lock) { mutable.value = mutable.value + item }
        timers[item.id] = scope.launch {
            delay(seconds * 1000L)
            // The timer is the one running: it takes its own hold without cancelling itself.
            take(item.id, cancelTimer = false)?.let { run(it) }
        }
        return true
    }

    private fun take(id: String, cancelTimer: Boolean): HeldSend? {
        val taken = synchronized(lock) {
            val h = mutable.value.firstOrNull { it.id == id } ?: return null
            mutable.value = mutable.value - h
            h
        }
        val timer = timers.remove(id)
        if (cancelTimer) timer?.cancel()
        return taken
    }

    private suspend fun run(h: HeldSend) {
        val sent = try { deliver(h) } catch (c: CancellationException) { throw c } catch (_: Exception) { false }
        if (!sent) onFailed(h)
    }

    /** Takes a held reply back: nothing is posted, and its bar state goes to [onUndone]. Null when it was already sent, or undone. */
    fun undo(id: String): HeldSend? = take(id, cancelTimer = true)?.also(onUndone)

    /** Sends every hold that [match] now, each as its own account and workspace; the timers do not send them again. */
    suspend fun flush(match: (HeldSend) -> Boolean) {
        val mine = held.value.filter(match).mapNotNull { take(it.id, cancelTimer = true) }
        coroutineScope { mine.map { async { run(it) } }.awaitAll() }
    }
}
