package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.collab.CategoryRules
import de.swovo.opendesk.core.settings.collab.CategorySet
import de.swovo.opendesk.core.settings.collab.CategorySettings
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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object CategoriesText {
    const val MAIL_OFF = "Mail isn't on for this workspace."
    const val INVALID = "That can't be saved. Use 2 to 10 categories, each with its own name."
    const val TEAM_GONE = "That team isn't here any more."
    val LINES = mapOf("validation_failed" to INVALID, "validation_error" to INVALID, "feature_disabled" to MAIL_OFF)
}

/** [error] is a read that failed (never "no categories"); [mailOff] is `403 feature_disabled`; [busy] is the scope a write runs for (`workspace` or a team id). */
data class CategoriesState(val settings: CategorySettings? = null, val loaded: Boolean = false, val error: String? = null, val mailOff: Boolean = false, val busy: Set<String> = emptySet(), val teams: PeopleChoices = PeopleChoices())

/**
 * The inbox categories (`internal/collab/api_categories.go`): read 140 (every member: a member sees the workspace's set and the teams they own or belong to), and for admins the whole-set writes: workspace 150 and its removal 191,
 * a team's 218 and its removal 260, the team order 293. Every write answers the full settings, which replace the state; there is no event, so the page reads again after a write and on a resync. A set is sent whole from
 * the page's draft; the order is sent whole after the server's own list (a stale order reads again).
 */
class CategoriesStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val scope: CoroutineScope) : SettingsStore {
    private val mutable = MutableStateFlow(CategoriesState())
    val state: StateFlow<CategoriesState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val write = Capability.write(SettingsPage.MailCategories)
    @Volatile private var generation = 0

    fun canWrite(): Boolean = gate.offers(write)

    suspend fun load() {
        val gen = ++generation
        try {
            val raw = api.get<JsonObject>("v1/collab/categories", emptyMap(), bound.scope)
            if (gen == generation && bound.live()) mutable.value = mutable.value.copy(settings = CategoryRules.parse(raw), loaded = true, error = null, mailOff = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation && bound.live()) {
                val off = AgentText.codeOf(error) == "feature_disabled"
                mutable.value = mutable.value.copy(settings = null, loaded = true, mailOff = off, error = if (off) null else error.userMessage)
            }
        }
    }

    suspend fun loadTeams() { PeopleChoices.read(api, bound)?.let { mutable.value = mutable.value.copy(teams = it) } }

    private fun setBusy(scopeId: String, on: Boolean) { if (bound.live()) mutable.value = mutable.value.copy(busy = if (on) mutable.value.busy + scopeId else mutable.value.busy - scopeId) }

    private suspend fun put(scopeId: String, method: String, path: String, body: JsonObject?, mapped: Map<String, String> = CategoriesText.LINES): String? {
        if (!gate.offers(write)) return RefusalText.Write
        setBusy(scopeId, true)
        try {
            val result = sender.attempt {
                when (method) {
                    "PUT" -> api.put<JsonObject>(path, body ?: JsonObject(emptyMap()), bound.scope)
                    else -> api.send(de.swovo.opendesk.core.net.ApiRequest("DELETE", path, workspace = bound.scope), JsonObject.serializer())
                }
            }
            val failure = result.exceptionOrNull()
            if (failure != null) {
                gate.refuseFrom(write, failure)
                if (failure.statusOrZero == 404 && scopeId != "workspace") { scope.launch { load() }; return CategoriesText.TEAM_GONE }
                return AgentText.line(failure, mapped)
            }
            // A read that started before this write must not land after it and put the old settings back.
            generation++
            val answer = result.getOrNull()
            if (answer != null && bound.live()) mutable.value = mutable.value.copy(settings = CategoryRules.parse(answer), loaded = true, error = null)
            else scope.launch { load() }
            return null
        } finally {
            setBusy(scopeId, false)
        }
    }

    /** Saves the workspace's default whole. [locked] is sent only when the admin changed it. Null when saved; otherwise the line to show (the page keeps its draft). */
    suspend fun saveWorkspace(set: CategorySet, locked: Boolean?): String? {
        CategoryRules.problem(set)?.let { return it }
        return put("workspace", "PUT", "v1/collab/categories/workspace", CategoryRules.body(set, locked))
    }

    /** Removes the workspace's default: accounts that followed it go back to one inbox. */
    suspend fun removeWorkspace(): String? = put("workspace", "DELETE", "v1/collab/categories/workspace", null)

    suspend fun saveTeam(teamId: String, set: CategorySet): String? {
        if (!Ids.ok(teamId)) return SettingsText.GONE
        CategoryRules.problem(set)?.let { return it }
        return put(teamId, "PUT", "v1/collab/categories/teams/${Ids.require(teamId)}", CategoryRules.body(set))
    }

    suspend fun removeTeam(teamId: String): String? {
        if (!Ids.ok(teamId)) return SettingsText.GONE
        return put(teamId, "DELETE", "v1/collab/categories/teams/${Ids.require(teamId)}", null)
    }

    /** Moves a team's set by one place and sends every team with its own set, once, in the new order. The server's refusal of a stale list reads the settings again. */
    suspend fun moveTeam(teamId: String, by: Int): String? {
        val teams = mutable.value.settings?.teams ?: return SettingsText.GONE
        val index = teams.indexOfFirst { it.teamId == teamId }
        val to = index + by
        if (index < 0 || to < 0 || to >= teams.size) return null
        val order = teams.map { it.teamId }.toMutableList().also { val t = it.removeAt(index); it.add(to, t) }
        val body = buildJsonObject { put("team_ids", JsonArray(order.map { JsonPrimitive(it) })) }
        val line = put(teamId, "PUT", "v1/collab/categories/team-order", body)
        if (line == CategoriesText.INVALID) { scope.launch { load() }; return SettingsText.REORDER_STALE }
        return line
    }

    override fun handle(update: RealtimeUpdate) { if (update is RealtimeUpdate.Resync) scope.launch { load() } }

    override fun stop() { generation++; mutable.value = CategoriesState() }
}
