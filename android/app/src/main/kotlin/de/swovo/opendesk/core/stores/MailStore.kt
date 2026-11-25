package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.CollabStatus
import de.swovo.opendesk.core.model.MailAccount
import de.swovo.opendesk.core.model.MailAction
import de.swovo.opendesk.core.model.MailBox
import de.swovo.opendesk.core.model.MailCategory
import de.swovo.opendesk.core.model.MailCounts
import de.swovo.opendesk.core.model.MailFolder
import de.swovo.opendesk.core.model.MailFolderRole
import de.swovo.opendesk.core.model.MailProvider
import de.swovo.opendesk.core.model.MailSidebarPrefs
import de.swovo.opendesk.core.model.MailThread
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.util.UUID

/** Where the mail list looks: a box (or one folder or label) across every account or in one, optionally one of the account's addresses, and for a split inbox one of its tabs. */
data class MailScope(
    val box: MailBox = MailBox.Inbox,
    val folderId: String? = null,
    val accountId: String? = null,
    val to: String? = null,
    val category: String? = null,
)

data class MailCategoryTab(val category: MailCategory, val unread: Int)

data class MailState(
    val status: CollabStatus? = null,
    val accounts: List<MailAccount> = emptyList(),
    val accountsLoaded: Boolean = false,
    val folders: Map<String, List<MailFolder>> = emptyMap(),
    val counts: MailCounts = MailCounts(),
    val prefs: MailSidebarPrefs = MailSidebarPrefs(),
    val scope: MailScope = MailScope(),
    val search: String = "",
    val threads: List<MailThread> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val loadedOnce: Boolean = false,
) {
    /** Collab is available for the workspace, as the API said (null until it answered). */
    val enabled: Boolean? get() = status?.enabled
    fun account(id: String?): MailAccount? = id?.let { i -> accounts.firstOrNull { it.id == i } }
    fun folder(id: String?): MailFolder? = id?.let { i -> folders.values.firstNotNullOfOrNull { l -> l.firstOrNull { it.id == i } } }
    fun foldersOf(accountId: String): List<MailFolder> = folders[accountId].orEmpty()
    fun folder(role: MailFolderRole, accountId: String): MailFolder? = foldersOf(accountId).firstOrNull { it.role == role }
    val accountsInView: List<MailAccount> get() = scope.accountId?.let { id -> account(id)?.let(::listOf) } ?: accounts
    /** Every address of every account the person sees: never "the other person". */
    val ownEmails: Set<String> get() = accounts.flatMapTo(mutableSetOf()) { it.addresses }
    val spansAccounts: Boolean get() = scope.accountId == null && accounts.size > 1
    fun thread(id: String): MailThread? = threads.firstOrNull { it.id == id }

    val categoryTabs: List<MailCategoryTab> get() {
        if (scope.box != MailBox.Inbox || scope.folderId != null || search.isNotEmpty()) return emptyList()
        val split = accountsInView.filter { it.inboxCategories.isNotEmpty() }
        if (split.isEmpty()) return emptyList()
        val order = mutableListOf<String>(); val tabs = linkedMapOf<String, MailCategoryTab>()
        for (a in split) for (c in a.inboxCategories) {
            val unread = if (scope.to == null) counts.categories[a.id]?.get(c.key) ?: 0 else 0
            val have = tabs[c.key]
            if (have == null) { order += c.key; tabs[c.key] = MailCategoryTab(c, unread) } else tabs[c.key] = have.copy(unread = have.unread + unread)
        }
        val keys = order.filter { it == MailCategory.PRIMARY } + order.filter { it != MailCategory.PRIMARY }
        return keys.mapNotNull { tabs[it] }
    }

    /** The tab the list shows: the one picked, else Primary; null when the inbox is not split. */
    val activeCategory: String? get() {
        val tabs = categoryTabs
        if (tabs.isEmpty()) return null
        return scope.category?.takeIf { k -> tabs.any { it.category.key == k } } ?: MailCategory.PRIMARY
    }

    fun categoryKey(t: MailThread): String = t.category?.takeIf { k -> account(t.accountId)?.inboxCategories?.any { it.key == k } == true } ?: MailCategory.PRIMARY

    /** Unread conversations for a box, null when it shows no number. */
    fun unread(box: MailBox): Int? = when (box) {
        MailBox.Inbox -> scope.accountId?.let { id -> if (scope.to != null) counts.addresses[id]?.get(scope.to) ?: 0 else counts.accounts[id] ?: account(id)?.unread } ?: counts.boxes["inbox"]
        MailBox.Assigned -> scope.accountId?.let { counts.assigned[it] ?: 0 } ?: counts.boxes["assigned"]
        MailBox.Unread, MailBox.Shared, MailBox.Drafts, MailBox.NeedsAction, MailBox.Mentions, MailBox.Snoozed ->
            if (scope.accountId == null || box.spansAccounts) counts.boxes[box.wire] else null
        else -> null
    }

    /** Whether a conversation still fits the scope, as far as the app can tell. */
    fun belongs(t: MailThread, me: String?): Boolean {
        scope.accountId?.let { if (t.accountId != it && !scope.box.spansAccounts) return false }
        scope.folderId?.let { return it in t.folderIds }
        val roles = t.folderIds.mapNotNull { folder(it)?.role }.toSet()
        val trashOrSpam = MailFolderRole.Trash in roles || MailFolderRole.Spam in roles
        return when (scope.box) {
            MailBox.Inbox -> (activeCategory?.let { categoryKey(t) == it } ?: true) && MailFolderRole.Inbox in roles
            MailBox.Unread -> t.unread && !trashOrSpam
            MailBox.Starred -> t.starred && MailFolderRole.Trash !in roles
            MailBox.Sent -> MailFolderRole.Sent in roles
            MailBox.Drafts -> MailFolderRole.Drafts in roles
            MailBox.Archive -> if (account(t.accountId)?.provider == MailProvider.Google) MailFolderRole.Inbox !in roles && !trashOrSpam && MailFolderRole.Drafts !in roles else MailFolderRole.Archive in roles
            MailBox.Trash -> MailFolderRole.Trash in roles
            MailBox.Spam -> MailFolderRole.Spam in roles
            MailBox.All -> !trashOrSpam
            MailBox.Shared -> t.shared && !trashOrSpam
            MailBox.Assigned -> t.assignees.any { it.id == me } && !trashOrSpam
            MailBox.NeedsAction -> t.needsAction && MailFolderRole.Inbox in roles
            // Mentions and Snoozed are the server's lists: whatever it returned stays until it says otherwise.
            MailBox.Mentions, MailBox.Snoozed -> true
        }
    }

    /** What a conversation looks like after an action, before the server answers. */
    fun applied(action: MailAction, folderId: String?, category: String?, t: MailThread): MailThread {
        val google = account(t.accountId)?.provider == MailProvider.Google
        fun role(r: MailFolderRole) = folder(r, t.accountId)?.id
        var ids = t.folderIds
        fun drop(vararg roles: MailFolderRole) { val rm = roles.mapNotNull(::role).toSet(); ids = ids.filter { it !in rm } }
        fun add(id: String?) { if (id != null && id !in ids) ids = ids + id }
        var next = t
        when (action) {
            MailAction.Read -> next = next.copy(unread = false)
            MailAction.Unread -> next = next.copy(unread = true)
            MailAction.Star -> next = next.copy(starred = true)
            MailAction.Unstar -> next = next.copy(starred = false)
            MailAction.Archive -> { drop(MailFolderRole.Inbox); if (!google) add(role(MailFolderRole.Archive)) }
            MailAction.Inbox, MailAction.NotSpam -> { drop(MailFolderRole.Trash, MailFolderRole.Spam, MailFolderRole.Archive); add(role(MailFolderRole.Inbox)) }
            MailAction.Trash -> { drop(MailFolderRole.Inbox, MailFolderRole.Spam, MailFolderRole.Archive); add(role(MailFolderRole.Trash)) }
            MailAction.Spam -> { drop(MailFolderRole.Inbox, MailFolderRole.Trash, MailFolderRole.Archive); add(role(MailFolderRole.Spam)) }
            MailAction.Move -> if (folderId != null) {
                if (folder(folderId)?.isLabel != true || google) {
                    drop(MailFolderRole.Inbox, MailFolderRole.Archive, MailFolderRole.Trash, MailFolderRole.Spam)
                    if (!google) { val custom = foldersOf(t.accountId).filter { it.isCustom && !it.isLabel }.map { it.id }.toSet(); ids = ids.filter { it !in custom } }
                }
                add(folderId)
            }
            MailAction.Label -> add(folderId)
            MailAction.Unlabel -> ids = ids.filter { it != folderId }
            MailAction.Done -> next = next.copy(needsAction = false)
            MailAction.NeedsAction -> next = next.copy(needsAction = true, snoozedUntil = null)
            MailAction.Snooze -> next = next.copy(needsAction = false)
            MailAction.Categorize -> if (category != null) next = next.copy(category = category)
        }
        return next.copy(folderIds = ids)
    }
}

@Serializable
private data class ActionAnswer(val threads: List<MailThread> = emptyList())

/**
 * Collab mail: accounts, folders, counts and the conversation list of one scope, patched in place by actions and `collab.*`
 * events (iOS `MailStore`). Everything is in memory: [stop], which runs on every way an account or a workspace ends, forgets it
 * all, and nothing here is ever written to storage or saved state. What a person sees is what the API answered for them; a
 * `404` or `403` on a mail resource is "gone" and `403 feature_disabled` empties the store. Events for another workspace are dropped.
 */
class MailStore(
    private val scope: CoroutineScope,
    private val debounceMs: Long = 450,
    private val newKey: () -> String = { UUID.randomUUID().toString() },
) {
    private val mutable = MutableStateFlow(MailState())
    val state: StateFlow<MailState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var workspaceId: String? = null
    private var me: String? = null
    private var key: String? = null
    /** Bumped by every scope change and by [stop]: an answer for an older one is dropped. */
    @Volatile private var generation = 0
    /** Bumped whenever the list is replaced by the server's: a rollback never reinserts into a list that was refreshed since. */
    @Volatile private var listVersion = 0
    private var reloadJob: Job? = null
    private var searchJob: Job? = null
    private var flushJob: Job? = null
    private val pending = linkedSetOf<Kind>()
    private var pendingScope: MailScope? = null
    /** Called with every status answer, so the shell can show or hide Mail. */
    @Volatile var onStatus: ((CollabStatus) -> Unit)? = null

    private enum class Kind { Folders, Counts, Accounts, Threads }

    /** Starts for the workspace on screen; a second call for the same one keeps what is loaded. [initialScope] (a link, a Space row) survives the restart. */
    fun start(api: ApiClient, workspaceId: String, me: String, initialScope: MailScope? = null) {
        val k = "${System.identityHashCode(api)}/$workspaceId/$me"
        if (k == key) { initialScope?.let(::setScope); return }
        stop()
        key = k; this.api = api; this.workspaceId = workspaceId; this.me = me
        initialScope?.let { mutable.update { s -> s.copy(scope = it) } }
        val gen = generation
        scope.launch { loadAll(gen) }
    }

    fun stop() {
        generation++; listVersion++
        reloadJob?.cancel(); searchJob?.cancel(); flushJob?.cancel()
        synchronized(pending) { pending.clear() }
        key = null; api = null; workspaceId = null; me = null
        mutable.value = MailState()
    }

    private suspend fun loadAll(gen: Int) {
        val client = api ?: return
        val status = try { client.get<CollabStatus>("v1/collab") } catch (c: CancellationException) { throw c } catch (e: Exception) { null }
        if (gen != generation) return
        if (status != null) { mutable.update { it.copy(status = status) }; onStatus?.invoke(status) }
        if (status?.enabled == false) { mutable.update { it.copy(accountsLoaded = true, loadedOnce = true) }; return }
        coroutineScope {
            val prefs = async { runCatching { client.get<MailSidebarPrefs>("v1/collab/sidebar") }.getOrNull() }
            loadAccounts(gen)
            prefs.await()?.let { p -> if (gen == generation) mutable.update { it.copy(prefs = p) } }
        }
        refresh()
        refreshCounts()
    }

    /** `403 feature_disabled`, anywhere: Collab is off, whatever was loaded is forgotten. */
    private fun disabled() {
        generation++; listVersion++
        val status = CollabStatus(enabled = false, reason = mutable.value.status?.reason)
        mutable.value = MailState(status = status, accountsLoaded = true, loadedOnce = true)
        onStatus?.invoke(status)
    }

    /** A mail resource answered `403 feature_disabled`: Collab is off, exactly as when the list says so. */
    fun collabRefused() = disabled()

    private fun isFeatureDisabled(e: Throwable) = e is ApiError.Problem && e.status == 403 && e.code == "feature_disabled"
    private fun isGone(e: Throwable) = e is ApiError.Problem && (e.status == 404 || e.status == 403)

    suspend fun loadAccounts(gen: Int = generation) {
        val client = api ?: return
        try {
            val list = client.get<List<MailAccount>>("v1/collab/accounts")
            if (gen != generation) return
            val before = mutable.value.activeCategory
            val firstTime = !mutable.value.accountsLoaded
            mutable.update { s ->
                val next = s.copy(accounts = list, accountsLoaded = true)
                // An account that is no longer there leaves the scope it was in.
                if (s.scope.accountId != null && list.none { it.id == s.scope.accountId }) next.copy(scope = MailScope(box = s.scope.box)) else next
            }
            if (!firstTime && mutable.value.activeCategory != before) reload()
            loadFolders(gen)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (isFeatureDisabled(e)) disabled() else if (gen == generation) mutable.update { it.copy(accountsLoaded = true) }
        }
    }

    suspend fun loadFolders(gen: Int = generation) {
        val client = api ?: return
        val accounts = mutable.value.accounts
        val next = linkedMapOf<String, List<MailFolder>>()
        val dropped = mutableSetOf<String>()
        coroutineScope {
            accounts.map { a -> a.id to async { try { client.get<List<MailFolder>>("v1/collab/accounts/${Ids.require(a.id)}/folders") } catch (c: CancellationException) { throw c } catch (e: Exception) { if (isGone(e)) dropped += a.id; null } } }
                .forEach { (id, d) -> d.await()?.let { next[id] = it } ?: run { if (id !in dropped) next[id] = mutable.value.folders[id].orEmpty() } }
        }
        if (gen != generation) return
        mutable.update { s -> s.copy(folders = next, accounts = s.accounts.filter { it.id !in dropped }) }
    }

    suspend fun refreshCounts() {
        val client = api ?: return
        val gen = generation
        try { client.get<MailCounts>("v1/collab/counts").let { c -> if (gen == generation) mutable.update { it.copy(counts = c) } } }
        catch (c: CancellationException) { throw c } catch (e: Exception) { if (isFeatureDisabled(e)) disabled() }
    }

    // MARK: Scope and search

    fun setScope(next: MailScope) {
        if (next == mutable.value.scope) return
        mutable.update { it.copy(scope = next, threads = emptyList(), nextCursor = null, loadedOnce = false, error = null, loadingMore = false) }
        reload()
    }

    fun setBox(box: MailBox) {
        val s = mutable.value.scope
        val account = if (box.spansAccounts) null else s.accountId
        setScope(MailScope(box, null, account, if (account == null) null else s.to))
    }

    fun setAccount(id: String?) {
        val s = mutable.value.scope
        setScope(MailScope(if (s.box.spansAccounts) MailBox.Inbox else s.box, null, id?.takeIf(Ids::ok)))
    }

    fun setFolder(folder: MailFolder) {
        if (!Ids.ok(folder.id) || !Ids.ok(folder.accountId)) return
        val s = mutable.value.scope
        setScope(MailScope(s.box, folder.id, folder.accountId, if (folder.accountId == s.accountId) s.to else null))
    }

    fun setCategory(key: String) {
        val s = mutable.value
        if (s.categoryTabs.isEmpty()) return
        setScope(MailScope(MailBox.Inbox, null, s.scope.accountId, s.scope.to, key.takeIf { it != MailCategory.PRIMARY }))
    }

    fun setSearch(text: String) {
        val t = text.trim()
        if (t == mutable.value.search) return
        mutable.update { it.copy(search = t) }
        searchJob?.cancel()
        searchJob = scope.launch { delay(280); reload() }
    }

    private fun query(limit: Int = 50): Map<String, String> = buildMap {
        val s = mutable.value
        if (s.scope.folderId != null) put("folder_id", s.scope.folderId) else put("box", s.scope.box.wire)
        if (s.scope.accountId != null && (s.scope.folderId != null || !s.scope.box.spansAccounts)) put("account_id", s.scope.accountId)
        if (s.scope.to != null && s.scope.accountId != null) put("to", s.scope.to)
        s.activeCategory?.let { put("category", it) }
        if (s.search.isNotEmpty()) put("q", s.search)
        put("limit", limit.toString())
    }

    fun reload() { reloadJob?.cancel(); reloadJob = scope.launch { refresh() } }

    suspend fun refresh() {
        val client = api ?: return
        val gen = ++generation
        mutable.update { it.copy(loading = true, loadingMore = false) }
        try {
            val page = client.get<Page<MailThread>>("v1/collab/threads", query())
            if (gen != generation) return
            listVersion++
            mutable.update { it.copy(threads = page.data, nextCursor = page.nextCursor, error = null, loadedOnce = true, loading = false) }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (isFeatureDisabled(e)) { disabled(); return }
            if (gen == generation) mutable.update { it.copy(error = e.userMessage, loadedOnce = true, loading = false) }
        }
    }

    /** The first page again, as many as are shown, without the loading state (live changes). It replaces the list: a row that no longer qualifies is gone. */
    private suspend fun quietRefresh() {
        val client = api ?: return
        if (!mutable.value.loadedOnce) return
        val gen = generation
        val limit = minOf(100, maxOf(50, mutable.value.threads.size))
        try {
            val page = client.get<Page<MailThread>>("v1/collab/threads", query(limit))
            if (gen != generation) return
            listVersion++
            mutable.update { it.copy(threads = page.data, nextCursor = if (page.data.size >= limit) page.nextCursor else null) }
        } catch (c: CancellationException) { throw c } catch (e: Exception) { if (isFeatureDisabled(e)) disabled() }
    }

    suspend fun loadMore() {
        val client = api ?: return
        val s = mutable.value
        val cursor = s.nextCursor ?: return
        if (s.loadingMore || s.loading) return
        val gen = generation
        mutable.update { it.copy(loadingMore = true) }
        try {
            val page = client.get<Page<MailThread>>("v1/collab/threads", query() + ("cursor" to cursor))
            if (gen != generation) return
            mutable.update { cur -> val known = cur.threads.map { it.id }.toSet(); cur.copy(threads = cur.threads + page.data.filter { it.id !in known }, nextCursor = page.nextCursor) }
        } catch (c: CancellationException) { throw c } catch (e: Exception) { if (isFeatureDisabled(e)) disabled() }
        finally { if (gen == generation) mutable.update { it.copy(loadingMore = false) } }
    }

    // MARK: Gone, fresh copies

    /** A conversation that is a `404`/`403` (deleted, unshared, a private account that is not theirs): out of the list and the counts are read again. */
    fun drop(id: String) {
        val had = mutable.value.threads.any { it.id == id }
        mutable.update { s -> s.copy(threads = s.threads.filter { it.id != id }) }
        if (had) scheduleKind(Kind.Counts)
    }

    /** A fresh copy of a conversation the list shows (comments, shares, assignees changed it). */
    fun update(t: MailThread) { mutable.update { s -> s.copy(threads = s.threads.map { if (it.id == t.id) t else it }) } }

    fun place(t: MailThread) {
        mutable.update { s ->
            val i = s.threads.indexOfFirst { it.id == t.id }
            if (i < 0) s else if (s.belongs(t, me)) s.copy(threads = s.threads.toMutableList().also { it[i] = t }) else s.copy(threads = s.threads.filterIndexed { j, _ -> j != i })
        }
    }

    // MARK: Actions

    /**
     * Applies an action at once and sends it. One key per call; a request carries at most 100 conversations (longer lists go in order,
     * one request per hundred). If the server refuses, only the conversations this call touched go back, and only while they are still
     * as this call left them: a live event that changed one meanwhile wins, and a refreshed list is never reinserted into.
     */
    suspend fun act(ids: List<String>, action: MailAction, folderId: String? = null, category: String? = null, until: String? = null, known: List<MailThread> = emptyList()): List<MailThread> {
        val client = api ?: throw ApiError.SignedOut()
        ids.forEach { Ids.require(it) }
        folderId?.let { Ids.require(it) }
        val gen = generation
        val version = listVersion
        class Touch(val before: MailThread, val after: MailThread, val index: Int)
        val touched = linkedMapOf<String, Touch>()
        for (id in ids) {
            val s = mutable.value
            val t = s.thread(id) ?: known.firstOrNull { it.id == id } ?: continue
            val after = s.applied(action, folderId, category, t)
            touched[id] = Touch(t, after, s.threads.indexOfFirst { it.id == id })
            place(after)
        }
        val key = newKey()
        val chunks = ids.chunked(100)
        try {
            val answers = mutableListOf<MailThread>()
            chunks.forEachIndexed { i, chunk ->
                val body = jsonBody("thread_ids" to kotlinx.serialization.json.JsonArray(chunk.map { kotlinx.serialization.json.JsonPrimitive(it) }), "action" to action.wire, "folder_id" to folderId, "category" to category, "until" to until)
                answers += client.post<ActionAnswer>("v1/collab/threads/actions", body, idempotencyKey = if (chunks.size == 1) key else "$key-$i").threads
            }
            if (gen == generation) answers.forEach(::place)
            scheduleKind(Kind.Counts)
            return answers
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (isFeatureDisabled(e)) { disabled(); throw e }
            if (gen == generation) {
                if (e is ApiError.Problem && e.status == 404) { if (ids.size == 1) drop(ids[0]) else { mark(Kind.Threads); mark(Kind.Counts) } }
                mutable.update { s ->
                    var list = s.threads
                    for ((id, t) in touched) {
                        val i = list.indexOfFirst { it.id == id }
                        if (i >= 0) { if (list[i] == t.after) list = list.toMutableList().also { it[i] = t.before } }
                        else if (listVersion == version && t.index >= 0 && !(e is ApiError.Problem && e.status == 404)) list = list.toMutableList().also { it.add(t.index.coerceAtMost(it.size), t.before) }
                    }
                    s.copy(threads = list)
                }
                scheduleKind(Kind.Counts)
            }
            throw e
        }
    }

    // MARK: Realtime

    fun handle(update: RealtimeUpdate) {
        if (api == null) return
        // While Collab is off only an account change matters (it may have come back); everything else is ignored.
        val off = mutable.value.enabled == false
        if (off && !(update is RealtimeUpdate.Event && update.envelope.type == "collab.accounts")) return
        when (update) {
            RealtimeUpdate.Resync -> { mark(Kind.Accounts); mark(Kind.Folders); mark(Kind.Counts); mark(Kind.Threads) }
            is RealtimeUpdate.Event -> {
                val e = update.envelope
                // Only this workspace's events count, and the hidden stand-in carries nothing to act on.
                if (e.workspaceId.isNotEmpty() && e.workspaceId != workspaceId) return
                if (e.type == "event.hidden" || e.visibility == "hidden") return
                when (e.type) {
                    "collab.changed" -> { if (e.data.let { (it as? kotlinx.serialization.json.JsonObject)?.get("folders") }?.toString() == "true") mark(Kind.Folders); mark(Kind.Threads); mark(Kind.Counts) }
                    "collab.accounts" -> mark(Kind.Accounts)
                }
            }
        }
    }

    private fun scheduleKind(k: Kind) = mark(k)

    /** Kinds that changed wait in a set and one job reloads each once: a second event never drops one, and a cancelled round puts its kind back. */
    private fun mark(kind: Kind) {
        synchronized(pending) { pending += kind }
        flushJob?.cancel()
        val gen = generation
        flushJob = scope.launch {
            delay(debounceMs)
            while (true) {
                val k = synchronized(pending) { pending.firstOrNull()?.also { pending.remove(it) } } ?: break
                try {
                    when (k) {
                        Kind.Folders -> loadFolders(gen)
                        Kind.Counts -> refreshCounts()
                        Kind.Accounts -> {
                            val wasOff = mutable.value.enabled == false
                            api?.let { c -> runCatching { c.get<CollabStatus>("v1/collab") }.getOrNull()?.let { st -> mutable.update { it.copy(status = st) }; onStatus?.invoke(st) } }
                            // Collab came back: everything is loaded again, not only the accounts and folders.
                            if (wasOff && mutable.value.enabled == true) { loadAccounts(gen); refresh(); refreshCounts() } else if (mutable.value.enabled != false) loadAccounts(gen)
                        }
                        Kind.Threads -> quietRefresh()
                    }
                } catch (c: CancellationException) {
                    synchronized(pending) { pending += k }
                    throw c
                }
            }
        }
    }
}
