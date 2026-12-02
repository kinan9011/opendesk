package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The documents of one source: [sourceId] says whose they are (an answer for another source is never shown under this one), [nextCursor] is where the next page starts. */
data class DocsState(
    val sourceId: String? = null, val items: List<JsonObject> = emptyList(), val nextCursor: String? = null, val loading: Boolean = false, val loaded: Boolean = false, val error: String? = null,
)

/**
 * What the agent may answer from (`/v1/ai/knowledge`): websites, snippets and files are three lists over one route (`?kind=`), each with its own form. A source's address is only text here: the app never
 * requests it, the server crawls it. Documents are read page by page (a failed page is an error and keeps the pages before it), and a document is excluded only when the server said so.
 */
class KnowledgeStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, scope: CoroutineScope) : SettingsStore {
    val websites = SpecListStore(api, bound, gate, scope, AgentSpecs.knowledge("website", AgentSpecs.websitePage))
    val snippets = SpecListStore(api, bound, gate, scope, AgentSpecs.knowledge("snippet", AgentSpecs.snippetPage))
    val files = SpecListStore(api, bound, gate, scope, AgentSpecs.knowledge("file", AgentSpecs.filePage))
    val docs = KnowledgeDocsStore(api, bound, gate)
    private val sender = Sender(bound)

    fun canWrite(): Boolean = websites.canWrite()

    suspend fun load() { websites.load(); snippets.load(); files.load() }

    /** The list of one kind (`website`, `snippet`, `file`), or null for anything else. */
    fun listFor(kind: String): SpecListStore? = when (kind) { "website" -> websites; "snippet" -> snippets; "file" -> files; else -> null }

    /** Reads a website or a file again (a snippet is ready at once); the server's answer replaces the row, and a source that is already syncing is a fixed line. */
    suspend fun sync(kind: String, id: String): String? {
        if (!canWrite()) return RefusalText.Write
        val list = listFor(kind)
        if (list == null || !Ids.ok(id)) return SettingsText.GONE
        val result = sender.attempt { api.post<JsonObject>("v1/ai/knowledge/${Ids.require(id)}/sync", null, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { list.forget(id); return SettingsText.GONE }
            gate.refuseFrom(websites.write, failure)
            return AgentText.line(failure, mapOf("knowledge_syncing" to AgentText.KNOWLEDGE_SYNCING, "knowledge_limit" to AgentText.KNOWLEDGE_LIMIT))
        }
        result.getOrNull()?.let { list.adoptRecord(it) }
        return null
    }

    override fun handle(update: RealtimeUpdate) { websites.handle(update); snippets.handle(update); files.handle(update) }
    override fun stop() { websites.stop(); snippets.stop(); files.stop(); docs.stop() }
}

/** The documents of the source that is open. */
class KnowledgeDocsStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate) {
    private val mutable = MutableStateFlow(DocsState())
    val state: StateFlow<DocsState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    @Volatile private var generation = 0

    suspend fun open(sourceId: String) {
        if (!Ids.ok(sourceId)) return
        val gen = ++generation
        mutable.value = DocsState(sourceId = sourceId, loading = true)
        read(gen, sourceId, null, emptyList())
    }

    suspend fun more() {
        val now = mutable.value
        val id = now.sourceId ?: return
        if (now.loading) return
        // A failed first page has no cursor: trying again reads the first page again, so the control is never inert.
        val cursor = now.nextCursor ?: if (now.error != null && now.items.isEmpty()) { open(id); return } else return
        val gen = ++generation
        mutable.value = now.copy(loading = true, error = null)
        read(gen, id, cursor, now.items)
    }

    private suspend fun read(gen: Int, sourceId: String, cursor: String?, before: List<JsonObject>) {
        try {
            val query = buildMap { put("limit", "50"); cursor?.let { put("cursor", it) } }
            val page: Page<JsonObject> = api.get("v1/ai/knowledge/${Ids.require(sourceId)}/docs", query, bound.scope)
            val rows = page.data.filter { (it["id"] as? JsonPrimitive)?.content?.let(Ids::ok) == true }
            if (gen == generation && bound.live()) mutable.value = DocsState(sourceId, before + rows, page.nextCursor, loading = false, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            // A failed page is an error that keeps the pages before it, never a shorter list; the cursor stays so it can be tried again.
            if (gen == generation && bound.live()) mutable.value = mutable.value.copy(loading = false, loaded = true, error = error.userMessage)
        }
    }

    /** Excludes a document from later crawls: it leaves the list only when the server said so (a document that is already gone leaves too). */
    suspend fun exclude(docId: String): String? {
        val source = mutable.value.sourceId ?: return SettingsText.GONE
        if (!gate.offers(de.swovo.opendesk.core.settings.Capability.write(de.swovo.opendesk.core.settings.SettingsPage.Knowledge))) return RefusalText.Write
        if (!Ids.ok(docId)) return SettingsText.GONE
        val result = sender.attempt { api.delete("v1/ai/knowledge/${Ids.require(source)}/docs/${Ids.require(docId)}", workspace = bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) { gate.refuseFrom(de.swovo.opendesk.core.settings.Capability.write(de.swovo.opendesk.core.settings.SettingsPage.Knowledge), failure); return failure.userMessage }
        if (mutable.value.sourceId == source) mutable.value = mutable.value.copy(items = mutable.value.items.filter { (it["id"] as? JsonPrimitive)?.content != docId })
        return null
    }

    fun close() { generation++; mutable.value = DocsState() }
    fun stop() { generation++ }
}
