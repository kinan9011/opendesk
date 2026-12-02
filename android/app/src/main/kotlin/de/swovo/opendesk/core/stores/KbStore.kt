package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbBrand
import de.swovo.opendesk.core.model.KbCollection
import de.swovo.opendesk.core.model.KbStatusFilter
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiRequest
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.core.model.jsonBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class KbState(
    val collections: List<KbCollection> = emptyList(),
    val articles: List<KbArticle> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val loadedOnce: Boolean = false,
    val error: String? = null,
    val collectionId: String? = null,
    val status: KbStatusFilter = KbStatusFilter.All,
    /** What was typed in the search field: in memory only (it often names a customer), never saved or logged. */
    val search: String = "",
    /** The help centre's address (the default brand's), when it is on. */
    val helpCenter: HttpUrl? = null,
)

/**
 * The knowledge base of the open workspace: collections, the filtered article list (collection, status and search are the server's filters), and
 * the help centre address. In memory only; [stop] forgets everything. A stale answer (an older filter, a restart) is dropped by a generation, a
 * page in flight is released on every refresh and in `finally`, a refresh replaces the list (rows the server no longer returns go), a `404` or
 * `403` on an article removes it, and events patch a row or ask for one reload of each kind (a second event never drops a kind).
 */
class KbStore(
    private val scope: CoroutineScope,
    private val searchDebounceMs: Long = 250,
    private val eventDebounceMs: Long = 400,
) {
    private val mutable = MutableStateFlow(KbState())
    val state: StateFlow<KbState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var bound: Bound? = null
    /** Moves on every start and stop: an answer that began under another one is dropped. [generation] moves on every list load too (an older filter). */
    @Volatile private var epoch = 0
    @Volatile private var generation = 0
    /** One number per page load: only the latest call may release the in-flight flag. */
    @Volatile private var moreToken = 0
    private var reloadJob: Job? = null
    private var searchJob: Job? = null
    private var eventJob: Job? = null
    private val dirty = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun start(api: ApiClient, bound: Bound) {
        stop()
        this.api = api; this.bound = bound
        reload(); val e = epoch; scope.launch { loadBrands(api, bound, e) }
    }

    fun stop() {
        epoch++; generation++
        reloadJob?.cancel(); searchJob?.cancel(); eventJob?.cancel(); dirty.clear(); running = false
        api = null; bound = null
        mutable.value = KbState()
    }

    fun setCollection(id: String?) { val ok = id?.takeIf(Ids::ok); if (ok != mutable.value.collectionId) { mutable.update { it.copy(collectionId = ok) }; reload() } }
    fun setStatus(status: KbStatusFilter) { if (status != mutable.value.status) { mutable.update { it.copy(status = status) }; reload() } }

    fun setSearch(text: String) {
        val value = text.trim()
        if (value == mutable.value.search) return
        mutable.update { it.copy(search = value) }
        searchJob?.cancel()
        searchJob = scope.launch { delay(searchDebounceMs); reload() }
    }

    private fun query(): Map<String, String> = buildMap {
        put("limit", "50")
        val s = mutable.value
        s.collectionId?.let { put("collection_id", it) }
        s.status.wire?.let { put("status", it) }
        if (s.search.isNotEmpty()) put("q", s.search)
    }

    fun reload() { reloadJob?.cancel(); reloadJob = scope.launch { refresh() } }

    suspend fun refresh() {
        val client = api ?: return
        val b = bound ?: return
        val gen = ++generation
        moreToken++
        mutable.update { it.copy(loading = true, loadingMore = false) }
        try {
            val collections = client.get<Page<KbCollection>>("v1/kb/collections", mapOf("limit" to "100"), b.scope)
            val list = client.get<Page<KbArticle>>("v1/kb/articles", query(), b.scope)
            if (gen != generation) return
            mutable.update {
                it.copy(collections = sorted(collections.data), articles = list.data, nextCursor = list.nextCursor, loading = false, loadedOnce = true, error = null)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (gen == generation) mutable.update { it.copy(loading = false, loadedOnce = true, error = e.userMessage) }
        }
    }

    suspend fun loadMore() {
        val client = api ?: return
        val b = bound ?: return
        val s = mutable.value
        val cursor = s.nextCursor ?: return
        if (s.loadingMore || s.loading) return
        val gen = generation
        val token = ++moreToken
        mutable.update { it.copy(loadingMore = true) }
        try {
            val page = client.get<Page<KbArticle>>("v1/kb/articles", query() + ("cursor" to cursor), b.scope)
            if (gen != generation) return
            mutable.update { cur ->
                val known = cur.articles.map { it.id }.toSet()
                cur.copy(articles = cur.articles + page.data.filter { it.id !in known }, nextCursor = page.nextCursor)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
        } finally {
            // Released by the call that set it: a refresh already reset it, and an older call ending late must not release a newer one's flag.
            if (token == moreToken) mutable.update { it.copy(loadingMore = false) }
        }
    }

    private suspend fun loadBrands(client: ApiClient, b: Bound, e0: Int) {
        try {
            val brands = client.get<Page<KbBrand>>("v1/brands", emptyMap(), b.scope).data
            if (e0 != epoch) return
            val help = (brands.firstOrNull { it.isDefault } ?: brands.firstOrNull())?.helpCenter
            mutable.update { it.copy(helpCenter = help?.takeIf { h -> h.enabled }?.url?.toHttpUrlOrNull()?.takeIf { u -> u.isHttps && u.username.isEmpty() && u.password.isEmpty() }) }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
        }
    }

    /** The article's public page, when it is published, has a valid slug and the help centre is on. */
    fun publicUrl(article: KbArticle): HttpUrl? {
        val base = mutable.value.helpCenter ?: return null
        if (article.status != de.swovo.opendesk.core.model.KbStatus.Published || !de.swovo.opendesk.core.model.KbSlug.ok(article.slug)) return null
        return base.newBuilder().addPathSegment("a").addPathSegment(article.slug).build()
    }

    fun article(id: String?): KbArticle? = id?.let { wanted -> mutable.value.articles.firstOrNull { it.id == wanted } }

    // Cache

    private fun sorted(list: List<KbCollection>) = list.sortedWith(compareBy<KbCollection> { it.position }.thenBy { it.name.lowercase() })

    private fun fits(a: KbArticle, s: KbState) =
        (s.collectionId == null || a.collectionId == s.collectionId) && (s.status == KbStatusFilter.All || a.status.name.lowercase() == s.status.wire) &&
            (s.search.isEmpty() || a.title.contains(s.search, true) || a.excerpt.contains(s.search, true))

    /** A saved or changed article: patched into the list when it fits the filters, else it leaves the list. */
    fun upsert(article: KbArticle) {
        mutable.update { s ->
            val has = s.articles.any { it.id == article.id }
            val next = when {
                has && fits(article, s) -> s.articles.map { if (it.id == article.id) article else it }
                has -> s.articles.filter { it.id != article.id }
                fits(article, s) -> listOf(article) + s.articles
                else -> s.articles
            }
            s.copy(articles = next.sortedByDescending { it.updatedAt })
        }
        scope.launch { refreshCollections() }
    }

    /** Gone (deleted, or a `404` or `403`): out of the list at once. */
    fun remove(articleId: String) { mutable.update { s -> s.copy(articles = s.articles.filter { it.id != articleId }) }; scope.launch { refreshCollections() } }

    private suspend fun refreshCollections() {
        val client = api ?: return
        val b = bound ?: return
        val gen = epoch
        try {
            val page = client.get<Page<KbCollection>>("v1/kb/collections", mapOf("limit" to "100"), b.scope)
            if (gen == epoch) mutable.update { it.copy(collections = sorted(page.data)) }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
        }
    }

    // Collections

    suspend fun createCollection(name: String, description: String): KbCollection? {
        val client = api ?: return null
        val b = bound ?: return null
        val key = java.util.UUID.randomUUID().toString()
        return try {
            val created = client.post<KbCollection>("v1/kb/collections", jsonBody("name" to name.trim(), "description" to description.trim()), b.scope, idempotencyKey = key)
            if (b.live()) mutable.update { it.copy(collections = sorted(it.collections.filter { c -> c.id != created.id } + created)) }
            created
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (b.live()) mutable.update { it.copy(error = e.userMessage) }
            null
        }
    }

    suspend fun updateCollection(id: String, name: String, description: String): Boolean {
        val client = api ?: return false
        val b = bound ?: return false
        Ids.require(id)
        return try {
            val updated = client.send(ApiRequest("PATCH", "v1/kb/collections/$id", body = jsonBody("name" to name.trim(), "description" to description.trim()).toString(), workspace = b.scope), KbCollection.serializer())
            if (b.live()) mutable.update { s -> s.copy(collections = sorted(s.collections.map { if (it.id == id) updated else it })) }
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (b.live()) mutable.update { it.copy(error = e.userMessage) }
            false
        }
    }

    /** Deletes a collection: it leaves the list at once and comes back only if the delete failed and nothing else changed it meanwhile. */
    suspend fun deleteCollection(collection: KbCollection): Boolean {
        val client = api ?: return false
        val b = bound ?: return false
        Ids.require(collection.id)
        // A list read that began before this delete is dropped when it lands (it would bring the collection back): the generation moves with the removal, and its in-flight flags with it.
        val refreshWasRunning = mutable.value.loading
        generation++; moreToken++
        mutable.update { s -> s.copy(collections = s.collections.filter { it.id != collection.id }, collectionId = s.collectionId.takeIf { it != collection.id }, loading = false, loadingMore = false) }
        val optimistic = mutable.value.collections
        return try {
            client.send(ApiRequest("DELETE", "v1/kb/collections/${collection.id}", workspace = b.scope), EmptyBody.serializer())
            if (b.live()) reload()
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (e is de.swovo.opendesk.core.net.ApiError && e.statusOrZero == 404) { if (b.live()) reload(); return true }
            // Only the touched collection is put back, and only while the list is still the optimistic one.
            if (b.live()) mutable.update { s -> if (s.collections == optimistic) s.copy(collections = sorted(s.collections + collection), error = e.userMessage) else s.copy(error = e.userMessage) }
            // The list read this delete invalidated is made again: a failed delete must not leave the list and the filters disagreeing.
            if (refreshWasRunning && b.live()) reload()
            false
        }
    }

    // Ollie's draft

    private val draftKey = AttemptKey()

    /** Ollie's draft from tickets and/or a topic (it is handed to the form, never saved by the server): the draft, or the fixed notice saying why not. Ids are checked first. */
    suspend fun draft(ticketIds: List<String>, topic: String): Pair<de.swovo.opendesk.core.model.KbArticleDraft?, de.swovo.opendesk.core.ai.AiNotice?> {
        val client = api ?: return null to de.swovo.opendesk.core.ai.AiNotice.Offline
        val b = bound ?: return null to de.swovo.opendesk.core.ai.AiNotice.Offline
        val ids = ticketIds.filter(Ids::ok).distinct().take(5)
        val text = topic.trim().take(500)
        if (ids.isEmpty() && text.isEmpty()) return null to null
        val body = buildJsonObject {
            if (ids.isNotEmpty()) put("ticket_ids", kotlinx.serialization.json.buildJsonArray { ids.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
            if (text.isNotEmpty()) put("topic", kotlinx.serialization.json.JsonPrimitive(text))
        }
        return try {
            client.post<de.swovo.opendesk.core.model.KbArticleDraft>("v1/kb/articles/ai/draft", body, b.scope, idempotencyKey = draftKey.forBody(body)).also { draftKey.reset() }.let { if (b.live()) it to null else null to null }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            null to de.swovo.opendesk.core.ai.AiNotice.of(e)
        }
    }

    /** Tickets to draw a draft from, found by the person's words (the words are never kept). */
    suspend fun searchTickets(text: String): List<de.swovo.opendesk.core.model.Ticket> {
        val client = api ?: return emptyList()
        val b = bound ?: return emptyList()
        val query = buildMap { put("limit", "8"); put("spam", "false"); text.trim().takeIf { it.isNotEmpty() }?.let { put("q", it.take(200)) } }
        return try { client.get<Page<de.swovo.opendesk.core.model.Ticket>>("v1/tickets", query, b.scope).data.filter { Ids.ok(it.id) } } catch (c: CancellationException) { throw c } catch (_: Exception) { emptyList() }
    }

    // Realtime (the hub has already dropped events of another workspace)

    fun handle(update: RealtimeUpdate) {
        if (api == null) return
        when (update) {
            RealtimeUpdate.Resync -> { dirty += "articles"; dirty += "collections"; schedule() }
            is RealtimeUpdate.Event -> {
                val type = update.envelope.type
                val data = update.envelope.data
                val obj = data as? kotlinx.serialization.json.JsonObject
                when {
                    type == "kb_article.created" || type == "kb_article.updated" -> {
                        (update.envelope.member("article", KbArticle.serializer()) ?: update.envelope.member("kb_article", KbArticle.serializer()))?.let(::upsertQuiet)
                        dirty += "collections"; schedule()
                    }
                    type == "kb_article.deleted" -> {
                        (obj?.str("article_id") ?: obj?.str("kb_article_id"))?.takeIf(Ids::ok)?.let { id -> mutable.update { s -> s.copy(articles = s.articles.filter { it.id != id }) } }
                        dirty += "collections"; schedule()
                    }
                    type.startsWith("kb_collection.") -> {
                        if (type == "kb_collection.deleted") (obj?.str("collection_id") ?: obj?.str("kb_collection_id"))?.takeIf(Ids::ok)?.let { id ->
                            mutable.update { s -> s.copy(collections = s.collections.filter { it.id != id }, collectionId = s.collectionId.takeIf { it != id }) }
                        }
                        dirty += "collections"; if (type == "kb_collection.deleted") dirty += "articles"; schedule()
                    }
                }
            }
        }
    }

    /** A created or changed article: patched where it is, dropped if it no longer fits the filters, inserted in its place when it newly fits (and when more pages are to come the place is not guessed: the list is asked for again). */
    private fun upsertQuiet(article: KbArticle) {
        if (!Ids.ok(article.id)) return
        mutable.update { s ->
            val has = s.articles.any { it.id == article.id }
            val next = when {
                has && fits(article, s) -> s.articles.map { if (it.id == article.id) article else it }
                has -> s.articles.filter { it.id != article.id }
                fits(article, s) && s.nextCursor == null -> (listOf(article) + s.articles).sortedByDescending { it.updatedAt }
                fits(article, s) -> { dirty += "articles"; s.articles }
                else -> s.articles
            }
            s.copy(articles = next)
        }
    }

    // One round at a time. The wait restarts with the latest event; once a round runs it is never cancelled, and it re-reads the set of kinds
    // asked for after each pass, so a second event never drops one.
    @Volatile private var running = false

    private fun schedule() {
        if (running) return
        eventJob?.cancel()
        eventJob = scope.launch {
            delay(eventDebounceMs)
            running = true
            try {
                while (dirty.isNotEmpty()) {
                    val kinds = dirty.toSet(); dirty.removeAll(kinds)
                    if ("articles" in kinds) refresh()
                    if ("collections" in kinds) refreshCollections()
                }
            } finally {
                running = false
                if (dirty.isNotEmpty() && api != null) schedule()
            }
        }
    }
}
