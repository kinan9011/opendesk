package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.channels.Destination
import de.swovo.opendesk.core.settings.channels.DestinationDraft
import de.swovo.opendesk.core.settings.channels.DestinationEdit
import de.swovo.opendesk.core.settings.channels.DestinationRules
import de.swovo.opendesk.core.settings.channels.FoundChannel
import de.swovo.opendesk.core.stores.AttemptKey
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

/** The words for a destination's answers, by code (the server's own text is never shown where a code or a known sentence names the case). */
object DestinationText {
    const val DISCOVERY = "Couldn't load the channels from the provider. Try again."
    const val INVALID = "That can't be saved. Check the team, the people and the personality."
    const val CHANNEL_USED = "That channel already has a destination."
    const val ROUTE_USED = "Another route on this connection already has that team and priority."
    const val NOT_ALLOWED = "Only an admin signed in as a person can change destinations."
    const val NO_ONE = "No one chosen is still an agent or admin of this workspace. Choose someone else."
    const val NOT_STAFF = "Everyone chosen must be an agent or admin of this workspace."
    const val BOTH = "Choose admins only or a list of people, not both."
    val LINES = mapOf("support_channel_discovery_failed" to DISCOVERY, "validation_failed" to INVALID, "validation_error" to INVALID, "forbidden" to NOT_ALLOWED)
}

/** The channels one connection offers: its own read (a failed one is [error], never "no channels"). */
data class Discovery(val loading: Boolean = false, val loaded: Boolean = false, val items: List<FoundChannel> = emptyList(), val error: String? = null)

/** [error] is a read of the list that failed (never "no destinations"); [busy] holds the ids a write runs for and `new:<connection>` for a create; [open] the destination whose form is open. */
data class DestinationsState(
    val items: List<Destination> = emptyList(), val loaded: Boolean = false, val error: String? = null, val busy: Set<String> = emptySet(),
    val open: String? = null, val people: PeopleChoices = PeopleChoices(), val discovery: Map<String, Discovery> = emptyMap(),
)

/**
 * The destinations of the workspace's support channel connections (`internal/supportchannels/api.go` list 368, create 533, delete 630; `ollie.go` 219 change; discovery 288): where a team's tickets are mirrored. Admins signed in as a
 * person only. A create sends only what was chosen; a change only what differs and NEVER the conditions (the server replaces them whole). Discovery runs at the server with the sealed credentials: nothing secret is read here.
 */
class SupportDestinationsStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val scope: CoroutineScope) : SettingsStore {
    private val mutable = MutableStateFlow(DestinationsState())
    val state: StateFlow<DestinationsState> = mutable.asStateFlow()
    private val write = Capability.write(SettingsPage.SupportChannels)
    private val sender = Sender(bound)
    private val createKey = AttemptKey()
    private val reloading = AtomicBoolean(false)
    @Volatile private var again = false
    @Volatile private var generation = 0
    private val discoveryGeneration = java.util.concurrent.ConcurrentHashMap<String, Int>()

    fun canWrite() = gate.offers(write)

    suspend fun load() {
        val gen = ++generation
        try {
            val answer: JsonObject = api.get("v1/support-channels/destinations", emptyMap(), bound.scope)
            val rows = (answer["data"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull(DestinationRules::parse).take(500)
            if (gen == generation && bound.live()) mutable.value = mutable.value.copy(items = rows, loaded = true, error = null, open = mutable.value.open?.takeIf { o -> rows.any { it.id == o } })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation && bound.live()) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    suspend fun loadPeople() { PeopleChoices.read(api, bound)?.let { mutable.value = mutable.value.copy(people = it) } }

    fun open(id: String?) { mutable.value = mutable.value.copy(open = id?.takeIf { x -> mutable.value.items.any { it.id == x } }) }

    private fun setBusy(key: String, on: Boolean) { if (bound.live()) mutable.value = mutable.value.copy(busy = if (on) mutable.value.busy + key else mutable.value.busy - key) }
    private fun row(id: String) = mutable.value.items.firstOrNull { it.id == id }
    private fun drop(id: String) { if (bound.live()) mutable.value = mutable.value.copy(items = mutable.value.items.filter { it.id != id }, open = mutable.value.open?.takeIf { it != id }) }
    private fun put(d: Destination) { if (bound.live()) mutable.value = mutable.value.copy(items = if (mutable.value.items.any { it.id == d.id }) mutable.value.items.map { if (it.id == d.id) d else it } else mutable.value.items + d) }

    /** What the provider offers for one connection (admin only; the server calls the provider). A late answer for an earlier ask of the same connection is dropped. */
    suspend fun discover(connectionId: String) {
        if (!Ids.ok(connectionId)) return
        val gen = (discoveryGeneration[connectionId] ?: 0) + 1
        discoveryGeneration[connectionId] = gen
        if (bound.live()) mutable.value = mutable.value.copy(discovery = mutable.value.discovery + (connectionId to Discovery(loading = true)))
        val result = try {
            val answer: JsonObject = api.get("v1/support-channels/connections/${Ids.require(connectionId)}/destinations", emptyMap(), bound.scope)
            Discovery(loaded = true, items = (answer["data"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull(DestinationRules::parseFound).distinctBy { it.id }.take(500))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (error.statusOrZero == 403) gate.refuseFrom(write, error)
            Discovery(loaded = true, error = AgentText.line(error, DestinationText.LINES))
        }
        if (bound.live() && discoveryGeneration[connectionId] == gen) mutable.value = mutable.value.copy(discovery = mutable.value.discovery + (connectionId to result))
    }

    /** Makes a destination from [draft]: only the choices go out, the answer is added to the list. One attempt per body (a retry of a lost answer replays, a refusal runs again under a new key: the transport). */
    suspend fun create(draft: DestinationDraft): String? {
        if (!canWrite()) return RefusalText.Write
        if (!bound.live()) return SettingsText.ENDED
        if (!Ids.ok(draft.connectionId)) return SettingsText.GONE
        val now = mutable.value
        DestinationRules.createProblem(draft, now.items, now.people.teams.filter { !it.private }.map { it.id }.toSet())?.let { return it }
        val body = DestinationRules.createBody(draft)
        if (sender.busy) return SettingsText.BUSY
        val key = "new:${draft.connectionId}"
        setBusy(key, true)
        try {
            val result = sender.attempt { api.post<JsonObject>("v1/support-channels/destinations", body, bound.scope, idempotencyKey = createKey.forBody(body)) }
            val failure = result.exceptionOrNull() ?: run {
                createKey.reset()
                result.getOrNull()?.let(DestinationRules::parse)?.let { put(it) }
                return null
            }
            return fail(null, failure)
        } finally {
            setBusy(key, false)
        }
    }

    /** Saves what changed on one destination: only the differing keys go out (never the conditions). Null when it was saved or nothing changed. */
    suspend fun save(id: String, edit: DestinationEdit, base: Destination? = null): String? {
        if (!canWrite()) return RefusalText.Write
        if (!bound.live()) return SettingsText.ENDED
        if (!Ids.ok(id)) return SettingsText.GONE
        val d = row(id) ?: return SettingsText.GONE
        // What the admin changed is judged against the row his form opened from, not the one read again meanwhile.
        val opened = base ?: d
        DestinationRules.problem(d, edit)?.let { return it }
        if (edit.mode != opened.mode && DestinationRules.routeTaken(mutable.value.items, d.connectionId, d.teamId, d.priority, edit.mode, d.id, ownConditions = d.conditions)) return DestinationText.ROUTE_USED
        val body = DestinationRules.body(opened, edit, d)
        if (body.isEmpty()) return null
        if (sender.busy) return SettingsText.BUSY
        setBusy(id, true)
        try {
            val result = sender.attempt { api.patch<JsonObject>("v1/support-channels/destinations/${Ids.require(id)}", body, bound.scope) }
            val failure = result.exceptionOrNull() ?: run { result.getOrNull()?.let(DestinationRules::parse)?.let { put(it) }; return null }
            return fail(id, failure)
        } finally {
            setBusy(id, false)
        }
    }

    /** Removes a destination: it leaves the list only after the server answered (or said it is gone). Its thread links in opendesk go with it; nothing is deleted at the provider. */
    suspend fun delete(id: String): String? {
        if (!canWrite()) return RefusalText.Write
        if (!bound.live()) return SettingsText.ENDED
        if (!Ids.ok(id)) return SettingsText.GONE
        if (row(id) == null) return SettingsText.GONE
        if (sender.busy) return SettingsText.BUSY
        setBusy(id, true)
        try {
            val result = sender.attempt { api.delete("v1/support-channels/destinations/${Ids.require(id)}", workspace = bound.scope) }
            val failure = result.exceptionOrNull() ?: run { drop(id); return null }
            if (failure.statusOrZero == 404) { drop(id); return null }
            return fail(id, failure)
        } finally {
            setBusy(id, false)
        }
    }

    /** One failure as the line to show: a gone destination leaves the list, a refusal of the role takes the controls away, a conflict or a known 422 is said in the app's words. */
    private fun fail(id: String?, failure: Throwable): String {
        when (failure.statusOrZero) {
            404 -> { if (id != null) drop(id); scope.launch { load() }; return SettingsText.GONE }
            403 -> { gate.refuseFrom(write, failure); return DestinationText.NOT_ALLOWED }
            409 -> return if ((failure as? ApiError.Problem)?.detail.orEmpty().startsWith("That provider channel")) DestinationText.CHANNEL_USED else DestinationText.ROUTE_USED
            422 -> {
                val detail = (failure as? ApiError.Problem)?.detail.orEmpty()
                return when {
                    detail.startsWith("No one chosen") -> DestinationText.NO_ONE
                    detail.startsWith("Everyone allowed") -> DestinationText.NOT_STAFF
                    detail.startsWith("Choose admins only") -> DestinationText.BOTH
                    else -> DestinationText.INVALID
                }
            }
        }
        return AgentText.line(failure, DestinationText.LINES)
    }

    override fun handle(update: RealtimeUpdate) {
        val relevant = update is RealtimeUpdate.Resync || (update is RealtimeUpdate.Event && update.envelope.type.let { it.startsWith("support_channel_destination.") || it == "support_channel_connection.deleted" })
        if (!relevant) return
        if (!reloading.compareAndSet(false, true)) { again = true; return }
        scope.launch { try { do { again = false; load() } while (again) } finally { reloading.set(false) } }
    }

    override fun stop() { generation++; discoveryGeneration.clear(); mutable.value = DestinationsState() }
}
