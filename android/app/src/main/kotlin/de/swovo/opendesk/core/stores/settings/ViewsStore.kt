package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.SavedView
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.Need
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class Audience { Personal, Team, Everyone }

data class ViewsState(val views: List<SavedView> = emptyList(), val loaded: Boolean = false, val error: String? = null)

/** What a view form changes: its name, who sees it, and the sidebar heading. The filters are edited on the web and travel untouched. */
data class ViewEdit(val name: String, val audience: Audience, val teamId: String?, val section: String)

/**
 * The person's saved views (`/v1/views`): rename, change who sees them, copy, delete, reorder. Shared and team views are the admins'; a person's
 * own are theirs. A save sends only what changed; a reorder shows at once and puts back only the views it moved, only while they still hold the
 * shown positions. Filters are never rebuilt here: a copy carries the original's filters as the server returned them.
 */
class ViewsStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val scope: CoroutineScope, private val role: () -> de.swovo.opendesk.core.model.Role) : SettingsStore {
    private val mutable = MutableStateFlow(ViewsState())
    val state: StateFlow<ViewsState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val copyKey = AttemptKey()
    val personal = Capability.op("views.write", Need.Agent)
    val everyone = Capability.op("views.shared", Need.Admin)
    @Volatile private var generation = 0

    private fun sorted(list: List<SavedView>) = list.sortedBy { it.position ?: Int.MAX_VALUE }

    /** Shared or team views are the admins'; personal views belong to their creator (the server decides, and a `403` removes the control). */
    fun canEdit(view: SavedView): Boolean = if (view.shared == true || view.teamId != null) gate.offers(everyone) else gate.offers(personal)
    fun canShare(): Boolean = gate.offers(everyone)

    suspend fun load() {
        val gen = ++generation
        try {
            val page: Page<SavedView> = api.get("v1/views", mapOf("limit" to "100"), bound.scope)
            if (gen == generation && bound.live()) mutable.value = ViewsState(sorted(page.data.filter { Ids.ok(it.id) }), loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    override fun handle(update: RealtimeUpdate) {
        when (update) {
            RealtimeUpdate.Resync -> scope.launch { load() }
            is RealtimeUpdate.Event -> if (update.envelope.type.startsWith("view.")) scope.launch { load() }
        }
    }

    private fun audienceOf(v: SavedView) = if (v.teamId != null) Audience.Team else if (v.shared == true) Audience.Everyone else Audience.Personal

    suspend fun save(view: SavedView, edit: ViewEdit): String? {
        if (!canEdit(view)) return RefusalText.Write
        val name = edit.name.trim()
        if (name.isEmpty()) return "Give the view a name."
        val section = edit.section.trim()
        if (section.length > 60 || '<' in section || '>' in section) return "Section names can't contain < or > and run to 60 characters."
        if (edit.audience == Audience.Team && edit.teamId == null) return "Pick a team."
        if (edit.audience != Audience.Personal && !canShare()) return RefusalText.Write
        val body = buildJsonObject {
            if (name != view.name) put("name", name)
            if (edit.audience != audienceOf(view) || edit.teamId != view.teamId) {
                // The server's rules (PATCH /v1/views): `shared` counts only when no `team_id` is sent, a team's view is sent `shared: false` with its
                // `team_id`, and leaving a team is an empty `team_id` with the `shared` it becomes. Personal and everyone is `shared` alone.
                when {
                    edit.audience == Audience.Team -> { put("team_id", edit.teamId.orEmpty()); put("shared", false) }
                    audienceOf(view) == Audience.Team -> { put("team_id", ""); put("shared", edit.audience == Audience.Everyone) }
                    else -> put("shared", edit.audience == Audience.Everyone)
                }
            }
            if (section != view.section.orEmpty()) { if (section.isEmpty()) put("section", JsonNull) else put("section", section) }
        }
        if (body.isEmpty()) return null
        val result = sender.attempt { api.patch<SavedView>("v1/views/${Ids.require(view.id)}", body, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) return refused(view.id, failure)
        val saved = result.getOrNull() ?: return null
        if (bound.live()) mutable.value = mutable.value.copy(views = sorted(mutable.value.views.map { if (it.id == saved.id) saved else it }))
        return null
    }

    /** A copy of [view], filters as the server returned them, named "<name> (copy)"; the person's own when they may not write it for others. */
    suspend fun copy(view: SavedView): String? {
        if (!gate.offers(personal)) return RefusalText.Write
        val shareOk = canShare()
        val body = buildJsonObject {
            put("name", (view.name.take(60) + " (copy)"))
            view.filters?.let { put("filters", ApiJson.encodeToJsonElement(de.swovo.opendesk.core.model.TicketFilters.serializer(), it)) }
            put("shared", shareOk && view.shared == true && view.teamId == null)
            if (shareOk && view.teamId != null) put("team_id", view.teamId)
            view.section?.let { put("section", it) }
            view.position?.let { put("position", it + 1) }
        }
        val result = sender.attempt { api.post<SavedView>("v1/views", body, bound.scope, idempotencyKey = copyKey.forBody(body.toString())).also { copyKey.reset() } }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(personal, failure); return failure.userMessage }
        result.getOrNull()?.let { saved -> if (bound.live() && Ids.ok(saved.id)) mutable.value = mutable.value.copy(views = sorted(mutable.value.views + saved)) }
        return null
    }

    suspend fun delete(view: SavedView): String? {
        if (!canEdit(view)) return RefusalText.Write
        val result = sender.attempt { api.delete("v1/views/${Ids.require(view.id)}", workspace = bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) return refused(view.id, failure)
        if (bound.live()) mutable.value = mutable.value.copy(views = mutable.value.views.filter { it.id != view.id })
        return null
    }

    /**
     * Swaps a view with its neighbour and renumbers the list 0..n (the server keeps the positions of views that are not sent, so two views
     * written with list indices would collide with the rest): every view whose position changes is saved. When one of them is not the person's to
     * edit it cannot be renumbered, so the two views swap the positions they hold instead (the rest of the list is untouched and cannot collide).
     * What is shown is only what the server accepted: a failure part way keeps the views it already took at their new places and the list is read
     * again, so what is shown is what the server has.
     */
    suspend fun move(id: String, up: Boolean): String? {
        val list = mutable.value.views
        val i = list.indexOfFirst { it.id == id }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in list.indices) return null
        if (!canEdit(list[i]) || !canEdit(list[j])) return RefusalText.Write
        val order = list.toMutableList().also { java.util.Collections.swap(it, i, j) }
        val renumbered = order.mapIndexed { index, view -> view.copy(position = index) }
        val changed = renumbered.filterIndexed { index, view -> list.first { it.id == view.id }.position != index }
        val plan: List<SavedView> = if (changed.all { canEdit(it) }) changed else {
            // Someone else's view would have to move too: swap the two positions instead, and only when they are two different places.
            val pa = list[i].position; val pb = list[j].position
            if (pa == null || pb == null || pa == pb) return RefusalText.Write
            listOf(list[i].copy(position = pb), list[j].copy(position = pa))
        }
        val shown = if (plan === changed) renumbered else list.map { v -> plan.firstOrNull { it.id == v.id } ?: v }
        mutable.value = mutable.value.copy(views = sorted(shown))
        val accepted = mutableSetOf<String>()
        val failure = sender.attempt {
            for (view in plan) {
                api.patch<JsonObject>("v1/views/${Ids.require(view.id)}", buildJsonObject { put("position", view.position!!) }, bound.scope)
                accepted += view.id
            }
        }.exceptionOrNull() ?: return null
        // Only what the server took stays moved; then the list is read again so that what is shown is what the server has.
        val acceptedNow = plan.filter { it.id in accepted }.associateBy { it.id }
        if (bound.live()) mutable.value = mutable.value.copy(views = sorted(list.map { v -> acceptedNow[v.id] ?: v }))
        load()
        return refused(list[i].id, failure)
    }

    private fun refused(id: String, failure: Throwable): String {
        if (failure.statusOrZero == 404) { mutable.value = mutable.value.copy(views = mutable.value.views.filter { it.id != id }); return SettingsText.GONE }
        val view = mutable.value.views.firstOrNull { it.id == id }
        if (view != null) gate.refuseFrom(if (view.shared == true || view.teamId != null) everyone else personal, failure)
        return failure.userMessage
    }

    override fun stop() { generation++ }
}
