package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.Space
import de.swovo.opendesk.core.model.SpaceRules
import de.swovo.opendesk.core.model.SpacesBody
import de.swovo.opendesk.core.model.SpacesList
import de.swovo.opendesk.core.model.StarterSpace
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.ApiRequest
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class SpacesState(
    val spaces: List<Space> = emptyList(),
    val saved: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val saving: Boolean = false,
    /** The picked Space's id; read from the preferences, an id only. */
    val activeId: String? = null,
) {
    val active: Space? get() = activeId?.let { id -> spaces.firstOrNull { it.id == id } }
}

/** Where the picked Space's id is remembered (identifiers only). */
interface ActiveSpaceMemory {
    suspend fun get(owner: String): String?
    suspend fun set(owner: String, id: String?)
}

/**
 * The person's Spaces (`GET/PUT /v1/me/spaces`, contracts/spaces.md): named sidebars, the same in every workspace and on every device. An
 * edit is applied at once and the whole list is saved; saves go one at a time and the latest wins. The store belongs to the account whose
 * client it was started with: an answer that arrives after another account took over is dropped, and a failed save puts back only the
 * Spaces that edit touched, and only while they are still as the edit left them. The saves run in the container's scope.
 */
class SpacesStore(private val scope: CoroutineScope, private val memory: ActiveSpaceMemory? = null, private val newId: () -> String = { UUID.randomUUID().toString() }) {
    private val mutable = MutableStateFlow(SpacesState())
    val state: StateFlow<SpacesState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var owner: String? = null
    @Volatile private var generation = 0
    private val saveLock = Mutex()
    /** Counts edits: an answer is adopted only if no newer edit was made while it was on its way. */
    @Volatile private var editSeq = 0

    fun start(api: ApiClient, owner: String) {
        stop()
        this.api = api; this.owner = owner
        val gen = generation
        scope.launch {
            val active = memory?.get(owner)?.takeIf(Ids::ok)
            if (gen == generation) mutable.update { it.copy(activeId = active) }
            load(gen)
        }
    }

    fun stop() { generation++; api = null; owner = null; mutable.value = SpacesState() }

    suspend fun load(gen: Int = generation) {
        val client = api ?: return
        try {
            val list = client.get<SpacesList>("v1/me/spaces", workspace = WorkspaceScope.None)
            if (gen != generation || api !== client) return
            mutable.update { it.copy(spaces = list.spaces, saved = list.saved, loaded = true, error = null, activeId = it.activeId?.takeIf { id -> list.spaces.any { s -> s.id == id } }) }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            if (gen == generation) mutable.update { it.copy(loaded = true, error = if (it.loaded) it.error else "Couldn't load your Spaces.") }
        }
    }

    fun pick(id: String?) {
        val chosen = id?.takeIf(Ids::ok)
        mutable.update { it.copy(activeId = chosen) }
        owner?.let { o -> scope.launch { memory?.set(o, chosen) } }
    }

    /** Applies [change] to the list now and saves it. Returns a fixed message when it did not work, else null. */
    suspend fun edit(touched: Set<String>, change: (List<Space>) -> List<Space>): String? {
        val client = api ?: return "Sign in again to save your Spaces."
        val gen = generation
        val before = mutable.value.spaces
        val next = change(before)
        SpaceRules.problem(next)?.let { return messageFor(it) }
        editSeq++
        mutable.update { it.copy(spaces = next, saving = true) }
        return saveLock.withLock {
            // The latest list at this moment is what goes: an earlier edit waiting for the lock is already in it.
            val sending = mutable.value.spaces
            val seq = editSeq
            try {
                val answer = client.send(ApiRequest("PUT", "v1/me/spaces", body = ApiJson.encodeToString(SpacesBody.serializer(), SpacesBody(sending)), workspace = WorkspaceScope.None), SpacesList.serializer())
                if (gen == generation && api === client) mutable.update { if (seq != editSeq) it.copy(saved = answer.saved) else it.copy(spaces = answer.spaces, saved = answer.saved, saving = false, activeId = it.activeId?.takeIf { id -> answer.spaces.any { s -> s.id == id } }) }
                null
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                if (gen == generation && api === client) mutable.update { s ->
                    // Only the Spaces this edit touched go back, and only those still as the edit left them.
                    val after = next.associateBy { it.id }; val old = before.associateBy { it.id }
                    var list = s.spaces
                    for (id in touched) {
                        val now = list.firstOrNull { it.id == id }
                        if (now != null && now == after[id]) list = if (old[id] != null) list.map { if (it.id == id) old[id]!! else it } else list.filter { it.id != id }
                        else if (now == null && old[id] != null && after[id] == null) list = list + old[id]!!
                    }
                    s.copy(spaces = list, saving = false)
                }
                "Couldn't save your Spaces."
            }
        }
    }

    private fun messageFor(problem: String) = when (problem) {
        "too_many_spaces" -> "You can have up to ${SpaceRules.MAX_SPACES} Spaces."
        "bad_name" -> "Give the Space a name of up to ${SpaceRules.MAX_NAME} characters."
        "too_many_sections" -> "A Space can have up to ${SpaceRules.MAX_SECTIONS} sections."
        "too_many_items" -> "A section can hold up to ${SpaceRules.MAX_ITEMS_PER_SECTION} rows, a Space ${SpaceRules.MAX_ITEMS}."
        else -> "Couldn't save your Spaces."
    }

    suspend fun upsert(space: Space): String? = edit(setOf(space.id)) { list -> if (list.any { it.id == space.id }) list.map { if (it.id == space.id) space else it } else list + space }

    suspend fun delete(id: String): String? {
        val failure = edit(setOf(id)) { list -> list.filter { it.id != id } }
        if (failure == null && mutable.value.activeId == id) pick(null)
        return failure
    }

    suspend fun duplicate(id: String): String? {
        val space = mutable.value.spaces.firstOrNull { it.id == id } ?: return null
        val copy = space.copy(id = newId(), name = uniqueName(space.name, mutable.value.spaces))
        return edit(setOf(copy.id)) { it + copy }
    }

    suspend fun move(id: String, by: Int): String? {
        val list = mutable.value.spaces
        val i = list.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return null
        val j = i + by
        if (j !in list.indices) return null
        return edit(setOf(list[i].id, list[j].id)) { l -> l.toMutableList().also { java.util.Collections.swap(it, i, j) } }
    }

    fun newSpace(name: String): Space = Space(id = newId(), name = name.trim().take(SpaceRules.MAX_NAME))

    // MARK: Starter

    suspend fun starter(workspaceId: String): Space? {
        val client = api ?: return null
        return try { client.get<StarterSpace>("v1/sidebar/starter", workspace = WorkspaceScope.Id(workspaceId)).space } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
    }

    /** [starter] that lets a failure through: a read that failed is not "there is none". */
    suspend fun starterChecked(workspaceId: String): Space? {
        val client = api ?: throw IllegalStateException("not started")
        return client.get<StarterSpace>("v1/sidebar/starter", workspace = WorkspaceScope.Id(workspaceId)).space
    }

    /** [removeStarter] that lets a failure through (a `404` is "already gone" and is success). */
    suspend fun removeStarterChecked(workspaceId: String) {
        val client = api ?: throw IllegalStateException("not started")
        try { client.delete("v1/sidebar/starter", workspace = WorkspaceScope.Id(workspaceId)) } catch (e: de.swovo.opendesk.core.net.ApiError.Problem) { if (e.status != 404) throw e }
    }

    /** Admins: publishes a Space as the workspace's starter (the server sets every item's workspace). */
    suspend fun publishStarter(workspaceId: String, space: Space): Boolean {
        val client = api ?: return false
        return try { client.send(ApiRequest("PUT", "v1/sidebar/starter", body = ApiJson.encodeToString(Space.serializer(), space), workspace = WorkspaceScope.Id(workspaceId)), StarterSpaceBody.serializer()); true } catch (c: CancellationException) { throw c } catch (_: Exception) { false }
    }

    suspend fun removeStarter(workspaceId: String): Boolean {
        val client = api ?: return false
        return try { client.delete("v1/sidebar/starter", workspace = WorkspaceScope.Id(workspaceId)); true } catch (c: CancellationException) { throw c } catch (_: Exception) { false }
    }

    companion object {
        fun uniqueName(name: String, spaces: List<Space>): String {
            val taken = spaces.map { it.name }.toSet()
            var n = 2; var candidate = "$name copy".take(SpaceRules.MAX_NAME)
            while (candidate in taken) { candidate = "$name copy $n".take(SpaceRules.MAX_NAME); n++ }
            return candidate
        }
    }
}

@kotlinx.serialization.Serializable
private data class StarterSpaceBody(val space: Space? = null)
