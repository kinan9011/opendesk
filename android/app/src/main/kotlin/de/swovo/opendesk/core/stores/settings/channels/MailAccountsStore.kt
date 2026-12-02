package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.Need
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.collab.AccountEdit
import de.swovo.opendesk.core.settings.collab.MailAccountRow
import de.swovo.opendesk.core.settings.collab.MailAccountRules
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.PeopleChoices
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.atomic.AtomicBoolean

object MailAccountsText {
    const val MAIL_OFF = "Mail isn't on for this workspace."
    const val INVALID = "That can't be saved. Check the name, the colour and who it is shared with."
    const val PROVIDER = "The provider refused the change. Nothing was saved."
    const val NOT_YOURS = "You can't change this account."
    const val SYNC_STARTED = "Syncing started."
    const val SYNC_UNAVAILABLE = "That account can't be synced from here. The list was read again."
    val LINES = mapOf("validation_failed" to INVALID, "validation_error" to INVALID, "provider_error" to PROVIDER, "forbidden" to NOT_YOURS, "feature_disabled" to MAIL_OFF)
}

/** The list of accounts: [error] is a read that failed (never "no accounts"), [mailOff] is `403 feature_disabled`, [busy] the accounts a write is running for, [note] a one-line result such as "Syncing started". */
data class MailAccountsState(
    val items: List<MailAccountRow> = emptyList(), val loaded: Boolean = false, val error: String? = null, val mailOff: Boolean = false, val busy: Set<String> = emptySet(),
    val open: String? = null, val note: String? = null, val people: PeopleChoices = PeopleChoices(),
)

/**
 * The person's mail accounts (`internal/collab/api_accounts.go`): list 67, change 95, disconnect 327, sync now 362. **Privacy**: a private account and its mail are visible to its owner alone, admins included. The page
 * acts only on what `GET /v1/collab/accounts` answers (the server filters by `AccountVisibleSQL`); `manage=true` is asked only for an admin and only adds the shared accounts whose owner left; a private account of
 * another member is dropped if it ever arrives; no mail, subject or other member's account is asked for. Connecting (the providers sign in on the web) and everything else is the web's.
 */
class MailAccountsStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val scope: CoroutineScope) : SettingsStore {
    private val mutable = MutableStateFlow(MailAccountsState())
    val state: StateFlow<MailAccountsState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val manageOrphans = Capability.op("collab.orphans", Need.Admin)
    private val reloading = AtomicBoolean(false)
    @Volatile private var again = false
    @Volatile private var generation = 0
    private val me get() = bound.owner.userId
    /** The signed-in person's own id (the account the stores are bound to): the page groups and decides by this, never by another store's user. */
    val selfId: String get() = me

    suspend fun load() {
        val gen = ++generation
        try {
            val query = if (gate.offers(manageOrphans)) mapOf("manage" to "true") else emptyMap()
            val raw = api.get<JsonArray>("v1/collab/accounts", query, bound.scope)
            val rows = raw.filterIsInstance<JsonObject>().mapNotNull(MailAccountRow::parse).filter { MailAccountRules.visibleTo(it, me) }.take(200)
            if (gen == generation && bound.live()) mutable.value = mutable.value.copy(items = rows, loaded = true, error = null, mailOff = false, open = mutable.value.open?.takeIf { o -> rows.any { it.id == o } })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation && bound.live()) {
                val off = AgentText.codeOf(error) == "feature_disabled"
                mutable.value = mutable.value.copy(items = emptyList(), loaded = true, mailOff = off, error = if (off) null else error.userMessage, open = null)
            }
        }
    }

    suspend fun loadPeople() { PeopleChoices.read(api, bound)?.let { mutable.value = mutable.value.copy(people = it) } }

    fun open(id: String?) { mutable.value = mutable.value.copy(open = id?.takeIf { x -> mutable.value.items.any { it.id == x } }, note = null) }

    private fun setBusy(id: String, on: Boolean) { if (bound.live()) mutable.value = mutable.value.copy(busy = if (on) mutable.value.busy + id else mutable.value.busy - id) }
    private fun drop(id: String) { if (bound.live()) mutable.value = mutable.value.copy(items = mutable.value.items.filter { it.id != id }, open = mutable.value.open?.takeIf { it != id }) }
    private fun row(id: String) = mutable.value.items.firstOrNull { it.id == id }

    /** Saves what changed on one account: only the differing keys are sent. Null when it was saved (or nothing changed); otherwise the line to show. */
    suspend fun save(id: String, edit: AccountEdit): String? {
        if (!Ids.ok(id)) return SettingsText.GONE
        val account = row(id) ?: return SettingsText.GONE
        if (!account.canManage) return MailAccountsText.NOT_YOURS
        MailAccountRules.problem(account, edit, me)?.let { return it }
        val body = MailAccountRules.body(account, edit)
        if (body.isEmpty()) return null
        setBusy(id, true)
        try {
            val result = sender.attempt { api.patch<JsonObject>("v1/collab/accounts/${Ids.require(id)}", body, bound.scope) }
            val failure = result.exceptionOrNull()
            if (failure != null) return fail(id, failure)
            val fresh = result.getOrNull()?.let(MailAccountRow::parse)?.takeIf { MailAccountRules.visibleTo(it, me) } ?: return SettingsText.GONE
            if (bound.live()) mutable.value = mutable.value.copy(items = mutable.value.items.map { if (it.id == id) fresh else it })
            return null
        } finally {
            setBusy(id, false)
        }
    }

    private fun fail(id: String, failure: Throwable): String {
        when (failure.statusOrZero) {
            404 -> { drop(id); return SettingsText.GONE }
            403 -> scope.launch { load() }
        }
        return AgentText.line(failure, MailAccountsText.LINES)
    }

    /** Asks the server to sync now (`202`); the status changes through the account's event. */
    suspend fun sync(id: String): String? {
        val account = row(id)
        if (!Ids.ok(id) || account == null) return SettingsText.GONE
        if (!MailAccountRules.canSync(account, me)) return MailAccountsText.SYNC_UNAVAILABLE
        setBusy(id, true)
        try {
            val result = sender.attempt { api.post<EmptyBody>("v1/collab/accounts/${Ids.require(id)}/sync", null, bound.scope) }
            val failure = result.exceptionOrNull() ?: run { if (bound.live()) mutable.value = mutable.value.copy(note = MailAccountsText.SYNC_STARTED); scope.launch { load() }; return null }
            // A sync the server answers with 404 is an account this person cannot see (an admin listed it as one whose owner left): the row stays, the list is read again.
            if (failure.statusOrZero == 404) { scope.launch { load() }; return MailAccountsText.SYNC_UNAVAILABLE }
            return fail(id, failure)
        } finally {
            setBusy(id, false)
        }
    }

    /** Disconnects an account the person manages: its mail leaves opendesk, nothing is deleted at the provider. A `404` leaves the list as well. A failure leaves the row and says so. */
    suspend fun disconnect(id: String): String? {
        if (!Ids.ok(id)) return SettingsText.GONE
        val account = row(id) ?: return SettingsText.GONE
        if (!account.canManage) return MailAccountsText.NOT_YOURS
        setBusy(id, true)
        try {
            val result = sender.attempt { api.delete("v1/collab/accounts/${Ids.require(id)}", workspace = bound.scope) }
            val failure = result.exceptionOrNull()
            if (failure == null) { drop(id); return null }
            return fail(id, failure).also { if (failure.statusOrZero == 404) return null }
        } finally {
            setBusy(id, false)
        }
    }

    override fun handle(update: RealtimeUpdate) {
        val relevant = update is RealtimeUpdate.Resync || (update is RealtimeUpdate.Event && update.envelope.type == "collab.accounts")
        if (!relevant) return
        if (!reloading.compareAndSet(false, true)) { again = true; return }
        scope.launch { try { do { again = false; load() } while (again) } finally { reloading.set(false) } }
    }

    override fun stop() { generation++; mutable.value = MailAccountsState() }
}
