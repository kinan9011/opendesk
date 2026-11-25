package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.BulkResult
import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxFilters
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.TagRef
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketListSummary
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketSort
import de.swovo.opendesk.core.model.TicketSortKey
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.TeamTab
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Where the open list and each list's order are remembered (identifiers only, never text). */
interface ListMemory {
    suspend fun scope(owner: String): String?
    suspend fun setScope(owner: String, key: String)
    suspend fun sort(list: String): String?
    suspend fun setSort(list: String, saved: String)

    companion object {
        val None = object : ListMemory {
            override suspend fun scope(owner: String): String? = null
            override suspend fun setScope(owner: String, key: String) = Unit
            override suspend fun sort(list: String): String? = null
            override suspend fun setSort(list: String, saved: String) = Unit
        }
    }
}

data class InboxState(
    val scope: InboxScope = InboxScope.FolderOf(Folder.Mine),
    val filters: InboxFilters = InboxFilters(),
    val sort: TicketSort = TicketSort.Latest,
    val search: String = "",
    val tickets: List<Ticket> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val loadedOnce: Boolean = false,
    /** The whole list counted by the server; null until it answers and for a search. */
    val summary: TicketListSummary? = null,
)

/**
 * The ticket list for one folder, view, team inbox or ticket inbox, with filters, sort and
 * search, patched in place by realtime events (iOS `InboxStore`). A load that a newer one
 * superseded is dropped (`generation`); a change shows at once and goes back, row by row, if the server refuses.
 */
class InboxStore(
    private val scope: CoroutineScope,
    private val memory: ListMemory = ListMemory.None,
    private val searchDebounceMs: Long = 280,
    private val summaryEveryMs: Long = 2000,
    private val quietReloadMs: Long = 600,
    private val newKey: () -> String = { UUID.randomUUID().toString() },
) {
    private val mutable = MutableStateFlow(InboxState())
    val state: StateFlow<InboxState> = mutable.asStateFlow()

    private var api: ApiClient? = null
    private var me: String? = null
    private var owner: String = ""
    private val generation = AtomicInteger()
    private var reloadJob: Job? = null
    private var searchJob: Job? = null
    private var summaryJob: Job? = null
    private var summaryDirty = false
    private var quietJob: Job? = null
    @Volatile private var myTeamIds: Set<String> = emptySet()
    /** A scope asked for before the store started (a link that opened the app), and whether one was chosen since: both outrank the saved scope. */
    private var requested: InboxScope? = null
    @Volatile private var chosen = false

    fun setMyTeams(ids: Set<String>) { myTeamIds = ids }

    fun start(api: ApiClient, me: String, workspaceId: String) {
        this.api = api
        this.me = me
        owner = listOf(api.instance.apiUrl.host, workspaceId, me).joinToString("|")
        generation.incrementAndGet()
        val wanted = requested
        requested = null
        chosen = wanted != null
        mutable.value = if (wanted != null) InboxState(scope = wanted) else InboxState()
        scope.launch {
            val saved = if (wanted != null) null else memory.scope(owner)?.let(InboxScope::parse)
            if (this@InboxStore.api !== api || (wanted == null && chosen)) return@launch
            val first = wanted ?: saved ?: InboxScope.FolderOf(Folder.Mine)
            val sort = rememberedSort(first)
            if (wanted == null && chosen) return@launch
            mutable.update { it.copy(scope = first, sort = sort) }
            reload()
        }
    }

    fun stop() {
        generation.incrementAndGet()
        reloadJob?.cancel(); searchJob?.cancel(); summaryJob?.cancel(); quietJob?.cancel()
        summaryJob = null; quietJob = null
        api = null
        mutable.value = InboxState()
    }

    private fun sortList(s: InboxScope) = owner + "|" + s.listKey

    private suspend fun rememberedSort(s: InboxScope): TicketSort = memory.sort(sortList(s))?.let(TicketSort::parse) ?: TicketSort.Latest

    // MARK: Scope, filters, sort, search

    fun setScope(next: InboxScope) {
        if (api == null) { requested = next; return }
        val before = mutable.value
        if (next == before.scope) { chosen = true; return }
        chosen = true
        // Whatever is loading belongs to the list being left: its answer must not land under the new one.
        generation.incrementAndGet()
        reloadJob?.cancel()
        // Moving between a team inbox's tabs, or a ticket inbox's folders, keeps the filters, as on the web.
        val sameTeam = next.teamId != null && next.teamId == before.scope.teamId
        val sameMailbox = next.mailboxId != null && next.mailboxId == before.scope.mailboxId
        val keep = sameTeam || sameMailbox
        mutable.update { it.copy(scope = next, tickets = emptyList(), nextCursor = null, loadedOnce = false, filters = if (keep) it.filters else InboxFilters(), summary = null) }
        scope.launch {
            memory.setScope(owner, next.key)
            if (!keep) {
                val sort = rememberedSort(next)
                if (mutable.value.scope == next) mutable.update { it.copy(sort = sort) }
            }
            if (mutable.value.scope == next) reload()
        }
    }

    fun setTeamTab(tab: TeamTab) {
        val current = mutable.value.scope as? InboxScope.Team ?: return
        if (current.tab != tab) setScope(InboxScope.Team(current.id, tab))
    }

    fun setMailboxFolder(folder: Folder) {
        val current = mutable.value.scope as? InboxScope.Mailbox ?: return
        if (current.folder != folder) setScope(InboxScope.Mailbox(current.id, folder))
    }

    fun setFilters(next: InboxFilters) {
        if (next == mutable.value.filters) return
        mutable.update { it.copy(filters = next) }
        reload()
    }

    fun setSort(next: TicketSort) {
        if (next == mutable.value.sort) return
        val list = sortList(mutable.value.scope)
        mutable.update { it.copy(sort = next) }
        scope.launch { memory.setSort(list, next.saved) }
        reload()
    }

    fun setSearch(text: String) {
        val trimmed = text.trim()
        if (trimmed == mutable.value.search) return
        mutable.update { it.copy(search = trimmed) }
        searchJob?.cancel()
        searchJob = scope.launch {
            delay(searchDebounceMs)
            reload()
        }
    }

    // MARK: Queries

    /** The list's filters alone (scope, filters, search): what the summary counts and a bulk change over every match sends. */
    fun filterQuery(s: InboxState = mutable.value): List<Pair<String, String>> {
        val items = mutableListOf<Pair<String, String>>()
        var filters = s.filters
        when (val sc = s.scope) {
            is InboxScope.FolderOf -> items += sc.folder.query.toList()
            is InboxScope.View -> items += "view_id" to sc.id
            is InboxScope.Team -> {
                items += sc.tab.query(sc.id).toList()
                // A team inbox is already one team (or the caller's teams).
                filters = filters.copy(teams = emptySet(), teamsNot = emptySet())
            }
            is InboxScope.Mailbox -> {
                items += sc.folder.query.toList()
                items += "mailbox_id" to sc.id
                filters = filters.copy(mailboxId = null, mailboxesNot = emptySet())
            }
        }
        items += filters.query
        if (s.search.isNotEmpty()) items += "q" to s.search
        return items
    }

    private fun query(s: InboxState): Map<String, String> = LinkedHashMap<String, String>().also { map ->
        filterQuery(s).forEach { map[it.first] = it.second }
        map.putAll(s.sort.query)
        map["limit"] = "50"
    }

    // MARK: Loading

    fun reload() {
        reloadJob?.cancel()
        reloadJob = scope.launch { refresh() }
    }

    suspend fun refresh() {
        val client = api ?: return
        val current = generation.incrementAndGet()
        mutable.update { it.copy(loading = true) }
        val snapshot = mutable.value
        scope.launch { loadSummary(current) }
        try {
            val page: Page<Ticket> = client.get("v1/tickets", query(snapshot))
            if (current != generation.get()) return
            mutable.update { it.copy(tickets = page.data, nextCursor = page.nextCursor, error = null, loadedOnce = true, loading = false) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (current != generation.get()) return
            mutable.update { it.copy(error = error.userMessage, loadedOnce = true, loading = false) }
        }
    }

    suspend fun loadMore() {
        val client = api ?: return
        val before = mutable.value
        val cursor = before.nextCursor ?: return
        if (before.loadingMore || before.loading) return
        mutable.update { it.copy(loadingMore = true) }
        val current = generation.get()
        try {
            val page: Page<Ticket> = client.get("v1/tickets", query(before) + ("cursor" to cursor))
            if (current != generation.get()) return
            mutable.update { s ->
                val known = s.tickets.map { it.id }.toSet()
                s.copy(tickets = s.tickets + page.data.filter { it.id !in known }, nextCursor = page.nextCursor)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The next scroll to the end tries again.
        } finally {
            mutable.update { it.copy(loadingMore = false) }
        }
    }

    private suspend fun loadSummary(forGeneration: Int) {
        val client = api ?: return
        val asked = mutable.value
        if (asked.search.isNotEmpty()) {
            mutable.update { it.copy(summary = null) }
            return
        }
        val answer = try {
            client.get<TicketListSummary>("v1/tickets/summary", filterQuery(asked).toMap())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (forGeneration != generation.get() || filterQuery() != filterQuery(asked)) return
        mutable.update { it.copy(summary = answer?.takeIf { s -> s.complete }) }
    }

    /** Recounts after changes, at most every [summaryEveryMs]; a count already running finishes and the next starts after it. */
    private fun scheduleSummary() {
        if (mutable.value.search.isNotEmpty()) return
        summaryDirty = true
        if (summaryJob != null) return
        summaryJob = scope.launch {
            while (true) {
                delay(summaryEveryMs)
                summaryDirty = false
                loadSummary(generation.get())
                if (!summaryDirty) {
                    summaryJob = null
                    return@launch
                }
            }
        }
    }

    // MARK: Changes

    private class Touched(val before: Ticket, val after: Ticket?, val index: Int)

    /** Applies [transform] to [ids] on screen at once and reports what changed, so it can be undone row by row. A null result removes the row. */
    private fun applyOptimistic(ids: Collection<String>, extraTags: List<TagRef> = emptyList(), transform: (Ticket) -> Ticket?): Map<String, Touched> {
        val touched = LinkedHashMap<String, Touched>()
        mutable.update { s ->
            touched.clear()
            var list = s.tickets
            for (id in ids) {
                val index = list.indexOfFirst { it.id == id }
                if (index < 0) continue
                val before = list[index]
                var after = transform(before)
                if (after != null && extraTags.isNotEmpty()) {
                    val have = after.tags
                    after = after.copy(tags = have + extraTags.filter { t -> have.none { it.name.equals(t.name, true) } })
                }
                val kept = after?.takeIf { belongsHere(it, s) }
                touched[id] = Touched(before, kept, index)
                list = if (kept != null) list.mapIndexed { i, t -> if (i == index) kept else t } else list.filterIndexed { i, _ -> i != index }
            }
            s.copy(tickets = resort(list, s.sort))
        }
        return touched
    }

    /** Puts back what a refused change touched: a row still showing our optimistic copy (or still gone) returns; a row a realtime event changed since is left alone. */
    private fun rollback(touched: Map<String, Touched>) {
        mutable.update { s ->
            var list = s.tickets
            for ((id, t) in touched) {
                val index = list.indexOfFirst { it.id == id }
                if (index < 0) {
                    if (t.after == null && belongsHere(t.before, s)) list = list.toMutableList().also { it.add(minOf(t.index, it.size), t.before) }
                } else if (t.after != null && list[index] == t.after) {
                    list = list.mapIndexed { i, row -> if (i == index) t.before else row }
                }
            }
            s.copy(tickets = resort(list, s.sort))
        }
    }

    private fun dropIfGone(error: Exception, ids: Collection<String>) {
        if (error is ApiError.Problem && error.status == 404) {
            val gone = ids.toSet()
            mutable.update { s -> s.copy(tickets = s.tickets.filter { it.id !in gone }) }
        }
    }

    /** One ticket changed from the list or the ticket view; returns the saved copy. */
    suspend fun patch(ticket: Ticket, change: TicketPatch, members: List<Member>, meRef: UserRef?): Ticket {
        val client = api ?: throw ApiError.SignedOut()
        val touched = applyOptimistic(listOf(ticket.id)) { change.applied(it, meRef, members) }
        return try {
            val saved: Ticket = client.patch("v1/tickets/${ticket.id}", change.toJson())
            place(saved)
            saved
        } catch (cancelled: CancellationException) {
            rollback(touched); throw cancelled
        } catch (error: Exception) {
            if (error is ApiError.Problem && error.status == 404) dropIfGone(error, listOf(ticket.id)) else rollback(touched)
            throw error
        }
    }

    /** `POST /v1/tickets/bulk` over [ids] (1..100): the change shows on every row at once and is undone row by row on failure. */
    suspend fun bulk(ids: List<String>, change: TicketPatch, tags: List<TagRef> = emptyList(), members: List<Member>, meRef: UserRef?, key: String = newKey()) {
        val client = api ?: throw ApiError.SignedOut()
        require(ids.size in 1..MAX_BULK) { "a bulk change takes 1 to $MAX_BULK tickets" }
        val touched = applyOptimistic(ids, tags) { change.applied(it, meRef, members) }
        try {
            client.post<EmptyBody>("v1/tickets/bulk", jsonBody("ids" to JsonArray(ids.map(::JsonPrimitive)), "patch" to change.toJson()), idempotencyKey = key)
        } catch (error: Exception) {
            if (error is ApiError.Problem && error.status == 404) dropIfGone(error, ids) else rollback(touched)
            throw error
        }
    }

    /** Deletes tickets for everyone; they leave the list at once and come back if the server refuses. */
    suspend fun bulkDelete(ids: List<String>, key: String = newKey()) {
        val client = api ?: throw ApiError.SignedOut()
        require(ids.size in 1..MAX_BULK) { "a bulk change takes 1 to $MAX_BULK tickets" }
        val touched = applyOptimistic(ids) { null }
        try {
            client.post<EmptyBody>("v1/tickets/bulk", jsonBody("ids" to JsonArray(ids.map(::JsonPrimitive)), "delete" to true), idempotencyKey = key)
        } catch (error: Exception) {
            rollback(touched)
            throw error
        }
    }

    /** The change on every ticket of this list, loaded or not, that the caller can see. Answers how many changed; the list loads again. */
    suspend fun bulkMatching(change: TicketPatch, key: String = newKey()): Int {
        val client = api ?: throw ApiError.SignedOut()
        val result: BulkResult = client.post("v1/tickets/bulk", jsonBody("query" to bulkQuery(), "patch" to change.toJson()), idempotencyKey = key)
        refresh()
        return result.updated
    }

    /** Deletes every ticket of this list for everyone. Answers how many went. */
    suspend fun bulkDeleteMatching(key: String = newKey()): Int {
        val client = api ?: throw ApiError.SignedOut()
        val result: BulkResult = client.post("v1/tickets/bulk", jsonBody("query" to bulkQuery(), "delete" to true), idempotencyKey = key)
        refresh()
        return result.deleted
    }

    /** The list's filters as the bulk body's `query` (lists as arrays, `untagged` as a boolean, custom fields as `fields`). */
    internal fun bulkQuery(): JsonObject {
        val out = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        val fields = mutableListOf<kotlinx.serialization.json.JsonElement>()
        for ((name, value) in filterQuery()) {
            when {
                name.startsWith("field.") -> {
                    val rest = name.removePrefix("field.")
                    val key = rest.substringBefore('[')
                    val op = if ('[' in rest) rest.substringAfter('[').removeSuffix("]") else "eq"
                    fields += JsonObject(mapOf("key" to JsonPrimitive(key), "op" to JsonPrimitive(op), "value" to JsonPrimitive(value)))
                }
                name in ARRAYS -> out[name] = JsonArray(value.split(',').filter { it.isNotEmpty() }.map(::JsonPrimitive))
                name == "untagged" -> out[name] = JsonPrimitive(value == "true")
                else -> out[name] = JsonPrimitive(value)
            }
        }
        if (fields.isNotEmpty()) out["fields"] = JsonArray(fields)
        return JsonObject(out)
    }

    // MARK: Placement

    /** Puts a fresh copy where it belongs: updated in place, inserted, or dropped when it left this list. */
    fun place(ticket: Ticket) {
        mutable.update { s ->
            val belongs = belongsHere(ticket, s)
            val index = s.tickets.indexOfFirst { it.id == ticket.id }
            when {
                index >= 0 && !belongs -> s.copy(tickets = s.tickets.filterIndexed { i, _ -> i != index })
                index >= 0 -> s.copy(tickets = resort(s.tickets.mapIndexed { i, t -> if (i == index) ticket else t }, s.sort))
                belongs && s.search.isEmpty() && s.scope !is InboxScope.View -> s.copy(tickets = resort(s.tickets + ticket, s.sort))
                else -> s
            }
        }
    }

    fun remove(id: String) { mutable.update { s -> s.copy(tickets = s.tickets.filter { it.id != id }) } }

    /** Whether the scope can say a ticket belongs here; a view cannot, so it keeps its rows and the server decides on reload. */
    private fun belongsHere(ticket: Ticket, s: InboxState): Boolean {
        val teams = myTeamIds
        return when (val sc = s.scope) {
            is InboxScope.FolderOf -> sc.folder.contains(ticket, me) && s.filters.matches(ticket, teams)
            is InboxScope.Team -> {
                val inTeam = if (sc.id == InboxScope.MY_TEAMS) ticket.teamId?.let { it in teams } ?: false else ticket.teamId == sc.id
                inTeam && sc.tab.contains(ticket) && s.filters.copy(teams = emptySet(), teamsNot = emptySet()).matches(ticket, teams)
            }
            is InboxScope.Mailbox -> ticket.mailboxId == sc.id && sc.folder.contains(ticket, me) && s.filters.copy(mailboxId = null, mailboxesNot = emptySet()).matches(ticket, teams)
            is InboxScope.View -> true
        }
    }

    // MARK: Realtime

    fun handle(update: RealtimeUpdate) {
        if (api == null) return
        when (update) {
            RealtimeUpdate.Resync -> reload()
            is RealtimeUpdate.Event -> {
                val envelope = update.envelope
                when (envelope.type) {
                    "ticket.created", "ticket.updated" -> {
                        scheduleSummary()
                        val ticket = envelope.member("ticket", Ticket.serializer()) ?: return
                        val s = mutable.value
                        if (s.scope is InboxScope.View && s.tickets.none { it.id == ticket.id }) scheduleQuietReload() else place(ticket)
                    }
                    "ticket.deleted", "ticket.hidden" -> {
                        scheduleSummary()
                        envelope.string("ticket_id")?.let(::remove)
                    }
                    "tag.merged", "tag.updated", "tag.deleted" -> scheduleQuietReload()
                }
            }
        }
    }

    private fun scheduleQuietReload() {
        if (quietJob != null) return
        quietJob = scope.launch {
            delay(quietReloadMs)
            quietJob = null
            refresh()
        }
    }

    // MARK: Order

    private fun resort(list: List<Ticket>, sort: TicketSort): List<Ticket> {
        val desc = sort.descending
        fun <T : Comparable<T>> cmp(a: T, b: T) = if (desc) b.compareTo(a) else a.compareTo(b)
        return when (val key = sort.key) {
            TicketSortKey.LastMessage -> list.sortedWith { a, b -> cmp(ms(a.lastMessageAt), ms(b.lastMessageAt)) }
            TicketSortKey.Created -> list.sortedWith { a, b -> cmp(ms(a.createdAt), ms(b.createdAt)) }
            TicketSortKey.PriorityKey -> list.sortedWith { a, b -> if (a.priority.rank != b.priority.rank) cmp(a.priority.rank, b.priority.rank) else ms(b.lastMessageAt).compareTo(ms(a.lastMessageAt)) }
            TicketSortKey.SeverityKey -> list.sortedWith { a, b -> if (sevRank(a) != sevRank(b)) cmp(sevRank(a), sevRank(b)) else ms(b.lastMessageAt).compareTo(ms(a.lastMessageAt)) }
            TicketSortKey.Due -> list.sortedWith { a, b -> cmp(dueMs(a), dueMs(b)) }
            // The server orders custom fields; rows that changed stay where they are until the next load.
            is TicketSortKey.Field -> list
        }
    }

    companion object {
        const val MAX_BULK = 100
        private val ARRAYS = setOf("status", "priority", "severity", "channel_not")

        internal fun ms(iso: String?): Long = iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L

        /** sev1 first, none last ("descending" is "highest first"). */
        private fun sevRank(t: Ticket): Int = t.severity?.let { 5 - it.ordinal } ?: 0

        /** When the next SLA step is due; far in the future when none is running. */
        internal fun dueMs(t: Ticket): Long {
            if (t.status == TicketStatus.Solved || t.status == TicketStatus.Closed) return Long.MAX_VALUE
            val sla = t.sla ?: return Long.MAX_VALUE
            val first = if (t.firstRespondedAt == null) sla.firstResponseDueAt else null
            val times = listOfNotNull(first, sla.resolutionDueAt).map { ms(it) }.filter { it > 0 }
            return times.minOrNull() ?: Long.MAX_VALUE
        }
    }
}
