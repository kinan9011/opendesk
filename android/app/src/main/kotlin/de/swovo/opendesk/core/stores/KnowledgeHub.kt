package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.ChangelogEntry
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Everything the knowledge screens hold for the open account and workspace: the knowledge base, the changelog, the wiki and Pages, the reports, and
 * the records being read or edited (with their unsent text). It is bound to one `(account, workspace)` key: [ensure] with another key (a switch of
 * workspace, which does not end the account) forgets all of it first, so nothing of one workspace shows in another, and a workspace that is not one
 * of the person's memberships is refused, so no request is ever made for it. Events of another workspace are dropped. Memory only; the one thing
 * kept is what was typed and not sent, sealed in the draft store under its own account.
 */
class KnowledgeHub(
    private val scope: CoroutineScope,
    private val drafts: DraftStore,
    private val account: () -> DeviceAccount?,
    private val workspace: () -> String?,
) {
    val kb = KbStore(scope)
    val changelog = ChangelogStore(scope)
    val wiki = WikiStore(scope)
    val reports = ReportsStore(scope)
    private val articles = ConcurrentHashMap<String, KnowledgeRecordStore<KbArticle>>()
    private val entries = ConcurrentHashMap<String, KnowledgeRecordStore<ChangelogEntry>>()
    private val pages = ConcurrentHashMap<String, WikiPageStore>()
    private val databases = ConcurrentHashMap<String, WikiDatabaseStore>()
    /** Moves whenever the hub starts for a new key or is reset: a screen that holds a record store of an earlier key asks for it again (it would otherwise show what belonged to another workspace). */
    val epoch = kotlinx.coroutines.flow.MutableStateFlow(0)
    @Volatile private var key: String? = null
    @Volatile private var api: ApiClient? = null
    @Volatile private var bound: Bound? = null

    init { wiki.onGone = { ids -> ids.forEach { id -> pages[id]?.markGone() } } }

    val workspaceId: String? get() = bound?.workspaceId

    /** Starts for [workspaceId] (once); another workspace or account starts over, empty. False when the workspace is not one of [memberships]. */
    @Synchronized fun ensure(api: ApiClient, owner: DeviceAccount, workspaceId: String, memberships: Set<String>, pagesOn: Boolean, teamIds: () -> Set<String>): Boolean {
        if (workspaceId !in memberships || !Ids.ok(workspaceId)) return false
        val next = "${owner.id}|$workspaceId"
        if (next == key) { wiki.setPagesOn(pagesOn); return true }
        reset()
        key = next
        this.api = api
        val b = Bound(owner, workspaceId, account, workspace)
        bound = b
        kb.start(api, b); changelog.start(api, b); wiki.start(api, b, pagesOn); reports.start(api, b, teamIds)
        epoch.value++
        return true
    }

    /** Forgets everything (an account or a workspace ended). The unsent text of open records is sealed first by [flushJobs]. */
    @Synchronized fun reset() {
        key = null; api = null; bound = null
        kb.stop(); changelog.stop(); wiki.stop(); reports.stop()
        articles.values.forEach { it.cancel() }; entries.values.forEach { it.cancel() }; pages.values.forEach { it.cancel() }; databases.values.forEach { it.cancel() }
        articles.clear(); entries.clear(); pages.clear(); databases.clear()
        epoch.value++
    }

    /** A workspace was left without the account ending: what is open is sealed (each store keeps its own account) and everything is forgotten. */
    fun dropWorkspaceScoped() {
        val jobs = flushJobs()
        scope.launch { jobs.forEach { runCatching { it() } } }
        reset()
    }

    private val articleSpec get() = RecordSpec("v1/kb/articles", KbArticle.serializer(), DraftKind.KbArticle, onSaved = { kb.upsert(it) }, onGone = { kb.remove(it) })
    private val entrySpec get() = RecordSpec("v1/changelog/entries", ChangelogEntry.serializer(), DraftKind.Changelog, onSaved = { changelog.upsert(it) }, onGone = { changelog.remove(it) })

    /** The store of an article ([KnowledgeRecordStore.NEW] for a new one); the id is checked before anything else. */
    fun article(id: String): KnowledgeRecordStore<KbArticle>? {
        val client = api ?: return null
        val b = bound ?: return null
        if (id != KnowledgeRecordStore.NEW) Ids.require(id)
        return articles.getOrPut(id) { KnowledgeRecordStore(id, articleSpec, client, b, drafts, scope).also { it.load() } }
    }

    fun entry(id: String): KnowledgeRecordStore<ChangelogEntry>? {
        val client = api ?: return null
        val b = bound ?: return null
        if (id != KnowledgeRecordStore.NEW) Ids.require(id)
        return entries.getOrPut(id) { KnowledgeRecordStore(id, entrySpec, client, b, drafts, scope).also { it.load() } }
    }

    fun page(id: String): WikiPageStore? {
        val client = api ?: return null
        val b = bound ?: return null
        Ids.require(id)
        return pages.getOrPut(id) { WikiPageStore(id, client, b, drafts, scope, wiki).also { it.load() } }
    }

    fun database(id: String): WikiDatabaseStore? {
        val client = api ?: return null
        val b = bound ?: return null
        Ids.require(id)
        return databases.getOrPut(id) { WikiDatabaseStore(id, client, b, scope).also { it.load() } }
    }

    fun closeDatabase(id: String, store: WikiDatabaseStore) { if (databases.remove(id, store)) store.cancel() }

    /** A record's screen was closed: its store is dropped after its unsent text is sealed; a save in flight finishes in the container's scope. */
    fun closeArticle(id: String, store: KnowledgeRecordStore<KbArticle>) { if (articles.remove(id, store)) closeRecord(store) }
    fun closeEntry(id: String, store: KnowledgeRecordStore<ChangelogEntry>) { if (entries.remove(id, store)) closeRecord(store) }
    fun closePage(id: String, store: WikiPageStore) { if (pages.remove(id, store)) scope.launchFlush { store.flushForLeave() } }

    private fun closeRecord(store: KnowledgeRecordStore<*>) { scope.launchFlush { store.flushForLeave() }; store.cancel() }

    private fun CoroutineScope.launchFlush(block: suspend () -> Unit) { launch { runCatching { block() } } }

    /** Every open record's unsent text, for the one bounded flush when an account or workspace is left. */
    fun flushJobs(): List<suspend () -> Unit> =
        articles.values.map { s -> suspend { s.flushForLeave() } } + entries.values.map { s -> suspend { s.flushForLeave() } } + pages.values.map { s -> suspend { s.flushForLeave() } }

    fun handle(update: RealtimeUpdate) {
        if (api == null) return
        if (update is RealtimeUpdate.Event && eventForOtherWorkspace(update.envelope.workspaceId, workspace())) return
        if (update is RealtimeUpdate.Event && eventForOtherWorkspace(update.envelope.workspaceId, workspaceId)) return
        kb.handle(update); changelog.handle(update); wiki.handle(update)
        pages.values.forEach { it.handle(update) }
        databases.values.forEach { it.handle(update) }
        // An article or entry changed elsewhere replaces the open copy; a deleted one is gone.
        if (update is RealtimeUpdate.Event) {
            val env = update.envelope
            when (env.type) {
                "kb_article.created", "kb_article.updated" -> (env.member("article", KbArticle.serializer()) ?: env.member("kb_article", KbArticle.serializer()))?.let { a -> articles[a.id]?.apply(a) }
                "kb_article.deleted" -> (env.string("article_id") ?: env.string("kb_article_id"))?.takeIf(Ids::ok)?.let { articles[it]?.markGone() }
                "changelog_entry.created", "changelog_entry.updated" -> env.member("changelog_entry", ChangelogEntry.serializer())?.let { e -> entries[e.id]?.apply(e) }
                "changelog_entry.deleted" -> env.string("changelog_entry_id")?.takeIf(Ids::ok)?.let { entries[it]?.markGone() }
            }
        }
    }
}
