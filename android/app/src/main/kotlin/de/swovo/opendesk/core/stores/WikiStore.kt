package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.WikiArea
import de.swovo.opendesk.core.model.WikiDuplicate
import de.swovo.opendesk.core.model.WikiMove
import de.swovo.opendesk.core.model.WikiNode
import de.swovo.opendesk.core.model.WikiPage
import de.swovo.opendesk.core.model.WikiPageCreate
import de.swovo.opendesk.core.model.WikiSearchHit
import de.swovo.opendesk.core.model.WikiTrashedPage
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.ApiRequest
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.util.concurrent.ConcurrentHashMap

/** What Undo restores: exactly the page that was moved to the trash, bound to the account and workspace it happened in. */
data class UndoToken(val pageId: String, val area: WikiArea, val ownerId: String, val workspaceId: String)

sealed interface TrashResult {
    data class Done(val token: UndoToken) : TrashResult
    /** The page is gone already (`404`): removed everywhere, nothing to undo. */
    data object Gone : TrashResult
    data class Failed(val message: String) : TrashResult
    /** A second tap while the first is still in flight. */
    data object Ignored : TrashResult
}

/** What a person is told after an Undo or a Restore that did not simply work: the same lines everywhere (banner and trash list); null when nothing needs saying. */
fun undoMessage(result: UndoResult, needsParent: String): String? = when (result) {
    UndoResult.NeedsParent -> needsParent
    is UndoResult.Failed -> result.message
    else -> null
}

sealed interface UndoResult {
    data object Restored : UndoResult
    /** The token belongs to another account or workspace, or is not a valid id: nothing is sent. */
    data object Dropped : UndoResult
    data object NeedsParent : UndoResult
    data object Gone : UndoResult
    data class Failed(val message: String) : UndoResult
}

data class WikiState(
    /** Every page of both areas, without bodies, as the API returned them (a page the person cannot see is never here). */
    val nodes: List<WikiNode> = emptyList(),
    /** The person's favorite pages, in their order. */
    val favorites: List<String> = emptyList(),
    val expanded: Set<String> = emptySet(),
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val error: String? = null,
    val pagesOn: Boolean = true,
    /** The last page moved to the trash, until it is restored, replaced by another or dismissed. */
    val undo: UndoToken? = null,
    /** Moves on `wiki_comment.changed`, by page: an open page fetches its comments again. */
    val commentChanges: Map<String, Int> = emptyMap(),
    val message: String? = null,
)

/**
 * The wiki and Pages of the open workspace: both trees, favorites, and the writes that change the tree (create, move, trash and Undo, delete for
 * good, favorites, templates, the daily note). In memory only; [stop] forgets everything. Writes are bound to the hub's account and workspace. A
 * failed trash leaves the page where it is; trash and restore carry one `Idempotency-Key` per action (the same key for a retry of that action); a
 * `404` removes the page and everything under it from the tree, favorites and the open stores; a refresh replaces the tree.
 */
class WikiStore(
    private val scope: CoroutineScope,
    private val eventDebounceMs: Long = 400,
    private val newKey: () -> String = { java.util.UUID.randomUUID().toString() },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutable = MutableStateFlow(WikiState())
    val state: StateFlow<WikiState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var bound: Bound? = null
    @Volatile private var generation = 0
    private var loadJob: Job? = null
    private var eventJob: Job? = null
    @Volatile private var running = false
    private val dirty = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val trashing = ConcurrentHashMap.newKeySet<String>()
    /** One idempotency key per action: a retry of the same action inside [KEY_WINDOW_MS] reuses it, a later one (or one after the page changed state) gets a new one. */
    private class KeyedAction(val key: String, val at: Long)
    private val trashKeys = ConcurrentHashMap<String, KeyedAction>()
    private val restoreKeys = ConcurrentHashMap<String, KeyedAction>()

    private fun keyFor(map: ConcurrentHashMap<String, KeyedAction>, id: String): String {
        val t = now()
        val existing = map[id]
        if (existing != null && t - existing.at in 0 until KEY_WINDOW_MS) return existing.key
        return KeyedAction(newKey(), t).also { map[id] = it }.key
    }

    /** Called with the ids of pages that are gone, so an open page store closes and a saver stops (the hub wires it). */
    var onGone: (List<String>) -> Unit = {}

    fun start(api: ApiClient, bound: Bound, pagesOn: Boolean) {
        stop()
        this.api = api; this.bound = bound
        mutable.value = WikiState(pagesOn = pagesOn)
        reload()
    }

    fun stop() {
        generation++
        loadJob?.cancel(); eventJob?.cancel(); dirty.clear(); running = false; trashing.clear(); trashKeys.clear(); restoreKeys.clear()
        api = null; bound = null
        mutable.value = WikiState()
    }

    fun setPagesOn(on: Boolean) { if (on != mutable.value.pagesOn) { mutable.update { it.copy(pagesOn = on) }; reload() } }

    // Loading

    fun reload() { loadJob?.cancel(); loadJob = scope.launch { refresh() } }

    suspend fun refresh() {
        val client = api ?: return
        val b = bound ?: return
        val gen = ++generation
        val pagesOn = mutable.value.pagesOn
        mutable.update { it.copy(loading = true) }
        try {
            val wiki = tree(client, b, WikiArea.Wiki)
            val pages = if (pagesOn) try { tree(client, b, WikiArea.Pages) } catch (c: CancellationException) { throw c } catch (_: Exception) { null } else emptyList()
            val favored = try { client.get<Page<WikiNode>>("v1/wiki/favorites", emptyMap(), b.scope).data.map { it.id }.filter(Ids::ok) } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
            if (gen != generation) return
            mutable.update { s ->
                // Pages' tree that could not be read this time stays as it was; a refresh otherwise replaces the tree whole.
                val ownPages = pages ?: s.nodes.filter { it.area == WikiArea.Pages }
                val nodes = wiki + ownPages
                val ids = nodes.map { it.id }.toSet()
                s.copy(nodes = nodes, favorites = (favored ?: s.favorites).filter { it in ids || favored == null }, expanded = s.expanded.filter { it in ids }.toSet(), loading = false, loadedOnce = true, error = null)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (gen == generation) mutable.update { it.copy(loading = false, loadedOnce = true, error = e.userMessage) }
        }
    }

    /** One area's tree; a page that says no area is the wiki's, so an older server answering the wiki's tree to `area=pages` adds nothing to Pages. */
    private suspend fun tree(client: ApiClient, b: Bound, area: WikiArea): List<WikiNode> =
        client.get<Page<WikiNode>>("v1/wiki/pages", mapOf("area" to area.wire), b.scope).data.filter { it.area == area && Ids.ok(it.id) }

    // Tree (reads)

    fun node(id: String?): WikiNode? = WikiTree.node(mutable.value.nodes, id)
    fun isFavorite(id: String): Boolean = id in mutable.value.favorites
    fun expand(ids: Collection<String>) { mutable.update { it.copy(expanded = it.expanded + ids) } }
    fun toggle(id: String) { mutable.update { it.copy(expanded = if (id in it.expanded) it.expanded - id else it.expanded + id) } }
    fun dismissUndo() { mutable.update { it.copy(undo = null) } }
    fun clearMessage() { mutable.update { it.copy(message = null) } }

    // Cache

    fun upsert(node: WikiNode) {
        if (!Ids.ok(node.id)) return
        mutable.update { s ->
            val has = s.nodes.any { it.id == node.id }
            if (!has) return@update s.copy(nodes = s.nodes + node)
            val old = s.nodes.first { it.id == node.id }
            var next = s.nodes.map { if (it.id == node.id) node else it }
            if (old.parentId != node.parentId) next = WikiTree.renumber(next, old.parentId)
            s.copy(nodes = next)
        }
    }

    /** Pages that are gone (deleted, trashed, a `404` or `403` on one): they and everything of theirs leave the tree, favorites and the open stores. */
    fun remove(ids: Collection<String>) {
        val gone = ids.toSet()
        if (gone.isEmpty()) return
        mutable.update { s ->
            val parents = s.nodes.filter { it.id in gone }.map { it.parentId }.toSet()
            var next = s.nodes.filter { it.id !in gone }
            for (p in parents) next = WikiTree.renumber(next, p)
            s.copy(nodes = next, favorites = s.favorites.filter { it !in gone }, expanded = s.expanded - gone)
        }
        onGone(gone.toList())
    }

    /** A page read answered `404` or `403`: it and its subpages are gone. */
    fun gone(id: String) { if (Ids.ok(id)) remove(listOf(id) + WikiTree.descendants(mutable.value.nodes, id).map { it.id }) }

    // Writes

    suspend fun create(body: WikiPageCreate, key: String): WikiPage? {
        val client = api ?: return null
        val b = bound ?: return null
        body.parentId?.let { Ids.require(it) }
        return try {
            val page = client.post<WikiPage>("v1/wiki/pages", body.json(), b.scope, idempotencyKey = key)
            if (!b.live()) return null
            upsert(page.node)
            page.parentId?.let { parent -> expand(listOf(parent) + WikiTree.ancestors(mutable.value.nodes, parent).map { it.id }) }
            page
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (b.live()) mutable.update { it.copy(message = e.userMessage) }
            null
        }
    }

    /** Puts the page last under [parentId] (null: the top level), with its subpages; shown at once and put back, only what it touched and only while unchanged, if refused. */
    suspend fun move(id: String, parentId: String?, area: WikiArea? = null): Boolean {
        val client = api ?: return false
        val b = bound ?: return false
        Ids.require(id); parentId?.let { Ids.require(it) }
        val before = mutable.value.nodes
        val position = WikiTree.children(before, parentId).count { it.id != id }
        val optimistic = WikiTree.applyMove(before, id, parentId, position, area)
        val touched = optimistic.filter { n -> before.firstOrNull { it.id == n.id } != n }
        mutable.update { it.copy(nodes = optimistic) }
        return try {
            client.post<WikiPage>("v1/wiki/pages/$id/move", WikiMove(parentId, position, area).json(), b.scope)
            if (b.live()) parentId?.let { expand(listOf(it)) }
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (b.live()) {
                if (e.isGoneOnWrite) gone(id)
                else mutable.update { s ->
                    // Only the touched pages go back, and each only while it is still the optimistic copy (an event may have changed it).
                    val restored = s.nodes.map { n -> val t = touched.firstOrNull { it.id == n.id }; if (t != null && t == n) before.first { it.id == n.id } else n }
                    s.copy(nodes = restored, message = e.userMessage)
                }
            }
            false
        }
    }

    /** Adds the page last to the favorites, or takes it out; shown at once, put back only while the list is still the optimistic one. */
    suspend fun setFavorite(id: String, on: Boolean): Boolean {
        val client = api ?: return false
        val b = bound ?: return false
        Ids.require(id)
        val before = mutable.value.favorites
        val next = before.filter { it != id } + if (on) listOf(id) else emptyList()
        mutable.update { it.copy(favorites = next) }
        return try {
            val body = buildJsonObject { put("page_ids", buildJsonArray { next.forEach { add(JsonPrimitive(it)) } }) }
            val saved = client.send(ApiRequest("PUT", "v1/wiki/favorites", body = body.toString(), workspace = b.scope), de.swovo.opendesk.core.model.PageSerializer(WikiNode.serializer()))
            if (b.live()) mutable.update { it.copy(favorites = saved.data.map { n -> n.id }) }
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (b.live()) {
                // A vanished page in a list sent whole means "reload", not "drop the ids".
                if (e.isGoneOnWrite) reload()
                mutable.update { s -> if (s.favorites == next) s.copy(favorites = before, message = e.userMessage) else s.copy(message = e.userMessage) }
            }
            false
        }
    }

    /** Moves the page and its subpages to the trash. Nothing leaves the tree before the answer: a failed trash leaves the page where it was. */
    suspend fun trash(id: String): TrashResult {
        val client = api ?: return TrashResult.Failed("Not signed in.")
        val b = bound ?: return TrashResult.Failed("Not signed in.")
        Ids.require(id)
        if (!b.live()) return TrashResult.Failed("Your account changed. Open the page again.")
        if (!trashing.add(id)) return TrashResult.Ignored
        // The pages that go with it are those in the tree now, taken before the request.
        val snapshot = listOf(id) + WikiTree.descendants(mutable.value.nodes, id).map { it.id }
        val area = node(id)?.area ?: WikiArea.Wiki
        val key = keyFor(trashKeys, id)
        return try {
            client.post<WikiPage>("v1/wiki/pages/$id/trash", null, b.scope, idempotencyKey = key)
            trashKeys.remove(id); restoreKeys.remove(id)
            if (!b.live()) return TrashResult.Failed("Your account changed.")
            val token = UndoToken(id, area, b.owner.id, b.workspaceId)
            remove(snapshot)
            mutable.update { it.copy(undo = token) }
            TrashResult.Done(token)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (e.isGoneOnWrite) { trashKeys.remove(id); if (b.live()) remove(snapshot); TrashResult.Gone } else TrashResult.Failed(e.userMessage)
        } finally {
            trashing.remove(id)
        }
    }

    /** Puts back exactly the page the token names (with what went with it, as the server restores it), then reads the tree again. */
    suspend fun undo(token: UndoToken): UndoResult {
        val client = api ?: return UndoResult.Dropped
        val b = bound ?: return UndoResult.Dropped
        if (!Ids.ok(token.pageId) || token.ownerId != b.owner.id || token.workspaceId != b.workspaceId || !b.live()) return UndoResult.Dropped
        val key = keyFor(restoreKeys, token.pageId)
        return try {
            val page = client.post<WikiPage>("v1/wiki/pages/${token.pageId}/restore", null, b.scope, idempotencyKey = key)
            restoreKeys.remove(token.pageId); trashKeys.remove(token.pageId)
            if (!b.live()) return UndoResult.Dropped
            upsert(page.node)
            reload()
            page.parentId?.let { parent -> expand(listOf(parent) + WikiTree.ancestors(mutable.value.nodes, parent).map { it.id }) }
            mutable.update { s -> s.copy(undo = s.undo.takeIf { it != token }) }
            UndoResult.Restored
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            val code = (e as? ApiError.Problem)?.code
            when {
                code == "not_in_trash" -> { restoreKeys.remove(token.pageId); if (b.live()) { reload(); mutable.update { s -> s.copy(undo = s.undo.takeIf { it != token }) } }; UndoResult.Restored }
                code == "trashed_with_parent" -> UndoResult.NeedsParent
                e.isGoneOnWrite -> { restoreKeys.remove(token.pageId); mutable.update { s -> s.copy(undo = s.undo.takeIf { it != token }) }; UndoResult.Gone }
                else -> UndoResult.Failed(e.userMessage)
            }
        }
    }

    /** Deletes a page in the trash (or the tree) for good, with everything under it; a `404` is already gone, which is the same outcome. */
    suspend fun deleteForever(id: String): Boolean {
        val client = api ?: return false
        val b = bound ?: return false
        Ids.require(id)
        return try {
            client.send(ApiRequest("DELETE", "v1/wiki/pages/$id", workspace = b.scope), EmptyBody.serializer())
            if (b.live()) gone(id)
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (e.isGoneOnWrite) { if (b.live()) gone(id); true } else { if (b.live()) mutable.update { it.copy(message = e.userMessage) }; false }
        }
    }

    /** The pages in an area's trash, last trashed first (read from the server each time, never kept). */
    suspend fun trashed(area: WikiArea): List<WikiTrashedPage>? {
        val client = api ?: return null
        val b = bound ?: return null
        return try { client.get<Page<WikiTrashedPage>>("v1/wiki/trash", mapOf("area" to area.wire), b.scope).data.filter { Ids.ok(it.id) } } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
    }

    /** The templates the person may use, in either area. */
    suspend fun templates(): List<WikiNode>? {
        val client = api ?: return null
        val b = bound ?: return null
        return try { client.get<Page<WikiNode>>("v1/wiki/templates", emptyMap(), b.scope).data.filter { Ids.ok(it.id) } } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
    }

    /** A new page copied from a template (or a duplicate of a page) with its subpages; the tree is read again for them. */
    suspend fun duplicate(id: String, body: WikiDuplicate, key: String): WikiPage? {
        val client = api ?: return null
        val b = bound ?: return null
        Ids.require(id)
        return try {
            val page = client.post<WikiPage>("v1/wiki/pages/$id/duplicate", body.json(), b.scope, idempotencyKey = key)
            if (!b.live()) return null
            if (!page.template) upsert(page.node)
            reload()
            page
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (b.live()) mutable.update { it.copy(message = e.userMessage) }
            null
        }
    }

    /** Opens the person's note of [date] (`yyyy-MM-dd`) in [area], making it (and their journal) when there is none. */
    suspend fun daily(date: String, title: String, journalTitle: String, area: WikiArea): WikiPage? {
        val client = api ?: return null
        val b = bound ?: return null
        return try {
            val page = client.post<WikiPage>("v1/wiki/daily", buildJsonObject {
                put("date", JsonPrimitive(date)); put("title", JsonPrimitive(title)); put("journal_title", JsonPrimitive(journalTitle)); put("area", JsonPrimitive(area.wire))
            }, b.scope)
            if (!b.live()) return null
            if (page.parentId != null && node(page.parentId) == null) refresh() else upsert(page.node)
            page.parentId?.let { expand(listOf(it)) }
            page
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (b.live()) mutable.update { it.copy(message = e.userMessage) }
            null
        }
    }

    /** Pages of both areas matching [text] (each hit says its area), or of [area] alone. The text is never kept. */
    suspend fun search(text: String, area: WikiArea? = null): List<WikiSearchHit>? {
        val client = api ?: return null
        val b = bound ?: return null
        val query = buildMap { put("q", text); put("limit", "30"); area?.let { put("area", it.wire) } }
        return try { client.get<Page<WikiSearchHit>>("v1/wiki/search", query, b.scope).data.filter { Ids.ok(it.id) } } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
    }

    fun deleteRule(id: String, role: Role, me: String?): WikiDeleteRule = WikiTree.deleteRule(mutable.value.nodes, id, role, me)

    // Realtime (the hub has already dropped events of another workspace)

    fun handle(update: RealtimeUpdate) {
        if (api == null) return
        when (update) {
            RealtimeUpdate.Resync -> { dirty += "tree"; schedule() }
            is RealtimeUpdate.Event -> {
                val env = update.envelope
                if (env.type.startsWith("wiki_page.")) {
                    // The page changed state: an earlier attempt's key must not be replayed for a new action.
                    val obj = env.data as? kotlinx.serialization.json.JsonObject
                    val ids = buildList { obj?.str("wiki_page_id")?.let(::add); ((obj?.get("wiki_page") as? kotlinx.serialization.json.JsonObject)?.str("id"))?.let(::add); (obj?.get("wiki_page_ids") as? kotlinx.serialization.json.JsonArray)?.forEach { it.stringOrNull()?.let(::add) } }
                    ids.forEach { trashKeys.remove(it); restoreKeys.remove(it) }
                }
                when (env.type) {
                    "wiki_page.created", "wiki_page.updated" -> env.member("wiki_page", WikiNode.serializer())?.takeIf { Ids.ok(it.id) }?.let(::upsert)
                    "wiki_page.moved", "wiki_page.restored" -> { dirty += "tree"; schedule() }
                    "wiki_page.deleted" -> {
                        val data = env.data as? kotlinx.serialization.json.JsonObject
                        val ids = (data?.get("wiki_page_ids") as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.stringOrNull() }.orEmpty().toMutableList()
                        data?.str("wiki_page_id")?.let { if (it !in ids) ids += it }
                        remove(ids.filter(Ids::ok))
                    }
                    "wiki_comment.changed" -> data(env)?.str("page_id")?.takeIf(Ids::ok)?.let { page -> mutable.update { it.copy(commentChanges = it.commentChanges + (page to ((it.commentChanges[page] ?: 0) + 1))) } }
                }
            }
        }
    }

    private fun data(env: de.swovo.opendesk.core.model.Envelope) = env.data as? kotlinx.serialization.json.JsonObject

    private fun schedule() {
        if (running) return
        eventJob?.cancel()
        eventJob = scope.launch {
            delay(eventDebounceMs)
            running = true
            try {
                while (dirty.isNotEmpty()) { dirty.clear(); refresh() }
            } finally {
                running = false
                if (dirty.isNotEmpty() && api != null) schedule()
            }
        }
    }

    private companion object { const val KEY_WINDOW_MS = 60_000L }
}
