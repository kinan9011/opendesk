package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.channels.ConnectOptions
import de.swovo.opendesk.core.settings.channels.MailboxCreateRules
import de.swovo.opendesk.core.settings.channels.MailboxDraft
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.ToolsStore
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.stores.settings.workspaceCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The words for a mailbox create, by code: the server's own text is never shown. */
object MailboxCreateText {
    const val IMAP_OFF = "Receiving over IMAP is off on this server. Forward the address to opendesk instead."
    const val SYSTEM_OFF = "Sending through opendesk is off on this server. Use SMTP."
    const val CONNECTION = "opendesk could not sign in with these settings, so nothing was saved. Check the servers, the ports, the security and the passwords, then try again. The passwords are not kept: type them again."
    const val PLAN = "Your plan has no room for another mailbox. You can change the plan in Billing."
    const val EXISTS = "A mailbox with that address already exists in this workspace."
    const val INVALID = "That can't be saved. Check the address, the servers and the passwords."
    const val RATE = "Too many tries. Wait a moment and try again."
    const val OPTIONS = "Couldn't load what this server offers. Try again."
    val LINES = mapOf(
        "imap_off" to IMAP_OFF, "system_send_off" to SYSTEM_OFF, "mailbox_connection_failed" to CONNECTION, "plan_limit" to PLAN, "conflict" to EXISTS,
        "validation_failed" to INVALID, "validation_error" to INVALID, "rate_limited" to RATE,
    )
}

/** The mailbox that was just made: its name and, for one that receives by forwarding, the address to forward to (not a secret). */
data class CreatedMailbox(val id: String, val name: String, val forwardingAddress: String, val note: String)

/** [error] is a failed read of what the server offers (never "nothing is offered"); [busy] is a create in flight; [created] the last success, until it is dismissed. */
data class MailboxCreateState(
    val options: ConnectOptions? = null, val loaded: Boolean = false, val error: String? = null, val busy: Boolean = false, val created: CreatedMailbox? = null,
)

/**
 * A new mailbox from the app (`POST /v1/mailboxes`, `internal/email/api_mailboxes.go` 221): forwarding or IMAP in, SMTP or opendesk out; Google and Microsoft are connected on the web. What is offered is the server's own
 * answer (`connect-options`). **Passwords** are typed into write-only boxes and handed to [submit] in a map that is blanked before anything waits; they are never in state, in a key (the retry key is a digest of the
 * body under a salt this store made), in a log or in an error. The request always carries `verify: true`, is sent once per tap, and is never retried by the store: a refusal ("could not sign in") keeps what was typed
 * except the passwords.
 */
class MailboxCreateStore(
    private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val stepUp: StepUp, private val mailboxes: SpecListStore,
) {
    private val mutable = MutableStateFlow(MailboxCreateState())
    val state: StateFlow<MailboxCreateState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val createKey = AttemptKey()
    private val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
    @Volatile private var generation = 0

    fun canWrite() = mailboxes.canWrite()

    suspend fun loadOptions() {
        val gen = ++generation
        try {
            val answer: JsonObject = api.get("v1/mailboxes/connect-options", emptyMap(), bound.scope)
            if (gen == generation && bound.live()) mutable.value = mutable.value.copy(options = ConnectOptions.parse(answer), loaded = true, error = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation && bound.live()) mutable.value = mutable.value.copy(options = null, loaded = true, error = MailboxCreateText.OPTIONS)
        }
    }

    fun dismissCreated() { mutable.value = mutable.value.copy(created = null) }

    /**
     * Sends the form. [passwords] holds `imap` and `smtp` as typed; they are read once and blanked here, before any wait. Null when the mailbox was made; otherwise the line to show (and what was typed
     * stays in the form, except the passwords).
     */
    suspend fun submit(draft: MailboxDraft, passwords: MutableMap<String, String>): String? {
        val imap = passwords["imap"].orEmpty(); val smtp = passwords["smtp"].orEmpty()
        for (k in passwords.keys.toList()) passwords[k] = ""
        // A second tap while the first is in flight is turned away BEFORE anything is marked or judged: it must not clear the first one's running mark, nor say the (blank) passwords are missing.
        if (sender.busy) return SettingsText.BUSY
        if (!canWrite()) return RefusalText.Write
        val options = mutable.value.options ?: return MailboxCreateText.OPTIONS
        MailboxCreateRules.problem(draft, options, imap, smtp)?.let { return it }
        val body = MailboxCreateRules.body(draft, imap, smtp)
        val digest = ToolsStore.saltedDigest(salt, body.toString())
        if (bound.live()) mutable.value = mutable.value.copy(busy = true)
        try {
            val result = sender.attempt { stepUp.await(bound.workspaceCheck, createKey) { api.post<JsonObject>("v1/mailboxes", body, bound.scope, idempotencyKey = createKey.forBody(digest)) } }
            val failure = result.exceptionOrNull()
            if (failure != null) {
                if (failure.statusOrZero == 403) gate.refuseFrom(mailboxes.write, failure)
                if (failure.statusOrZero == 402) return MailboxCreateText.PLAN
                return AgentText.codeOf(failure)?.let { MailboxCreateText.LINES[it] } ?: statusLine(failure)
            }
            createKey.reset()
            val answer = result.getOrNull() ?: return null
            mailboxes.addRecord(answer)
            val id = (answer["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            val forwarding = PlainText.clean((answer["forwarding_address"] as? JsonPrimitive)?.takeIf { it.isString }?.content, 254)
            if (bound.live()) mutable.value = mutable.value.copy(created = CreatedMailbox(id, PlainText.clean((answer["name"] as? JsonPrimitive)?.content, 64), forwarding, createdNote(kind(answer, "inbound_kind"), kind(answer, "outbound_kind"))))
            return null
        } finally {
            if (bound.live()) mutable.value = mutable.value.copy(busy = false)
        }
    }

    private fun kind(answer: JsonObject, key: String) = (answer[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

    /** What happened, by kind: a sign-in is claimed only where the server signed in (`verify` covers IMAP in and SMTP out); a mailbox that receives by forwarding gets no mail until it is forwarded. */
    private fun createdNote(inbound: String, outbound: String): String = listOfNotNull(
        if (inbound == "imap") "The IMAP server accepted the sign-in, so mail starts syncing." else "Forward the mailbox's mail to the address below: no mail arrives until you do.",
        if (outbound == "smtp") "The SMTP server accepted the sign-in." else if (outbound == "system") "Replies go out through opendesk." else null,
    ).joinToString(" ")

    /** A failure that has no code of its own: 409 and 429 are said in the app's words, anything else by the app's own wording for the failure. */
    private fun statusLine(failure: Throwable): String = when (failure.statusOrZero) {
        409 -> MailboxCreateText.EXISTS
        429 -> MailboxCreateText.RATE
        else -> failure.userMessage
    }

    fun stop() { generation++; mutable.value = MailboxCreateState() }
}
