package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.EverywhereList
import de.swovo.opendesk.core.model.MailThread
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class EverywhereRow<T>(val workspaceId: String, val item: T)

data class EverywhereState(
    val tickets: Map<String, List<Ticket>> = emptyMap(),
    val threads: Map<String, List<MailThread>> = emptyMap(),
    val failed: Map<EverywhereList, Set<String>> = emptyMap(),
    val loadedOnce: Set<EverywhereList> = emptySet(),
    val loading: Boolean = false,
) {
    fun mineRows(shown: Set<String>) = tickets.filterKeys { it in shown }.flatMap { (w, l) -> l.map { EverywhereRow(w, it) } }.sortedByDescending { it.item.lastMessageAt }
    fun mailRows(shown: Set<String>) = threads.filterKeys { it in shown }.flatMap { (w, l) -> l.map { EverywhereRow(w, it) } }.sortedByDescending { it.item.lastMessageAt }
}

/**
 * Lists that span the person's workspaces: tickets assigned to them and the mail in their inboxes (iOS `EverywhereStore`). A request goes
 * only to a workspace the person is a member of (the ids come from their memberships, never from an answer); a workspace that answers `403` or
 * `404` loses its rows at once; the server decides what each workspace shows them, private mail included. Memory only.
 */
class EverywhereStore(private val scope: CoroutineScope, private val perWorkspace: Int = 25) {
    private val mutable = MutableStateFlow(EverywhereState())
    val state: StateFlow<EverywhereState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var memberships: Set<String> = emptySet()
    @Volatile private var generation = 0

    fun start(api: ApiClient, memberships: Set<String>) { stop(); this.api = api; this.memberships = memberships.filter(Ids::ok).toSet() }

    fun stop() { generation++; api = null; memberships = emptySet(); mutable.value = EverywhereState() }

    /** Loads one list for [workspaces] (the ones not hidden and, for mail, with Collab); ids outside the memberships are ignored. */
    suspend fun load(list: EverywhereList, workspaces: Collection<String>) {
        val client = api ?: return
        val gen = generation
        val ids = workspaces.filter { it in memberships }
        mutable.update { it.copy(loading = true) }
        val results = try {
            coroutineScope {
                ids.map { id -> async { id to fetch(client, list, id) } }.awaitAll()
            }
        } catch (c: CancellationException) { throw c }
        if (gen != generation) return
        mutable.update { s ->
            var tickets = s.tickets; var threads = s.threads; val failed = (s.failed[list] ?: emptySet()).toMutableSet()
            for ((id, r) in results) when (r) {
                is Fetched.Rows -> { if (list == EverywhereList.Mine) tickets = tickets + (id to r.tickets) else threads = threads + (id to r.threads); failed.remove(id) }
                // Only the list that was asked loses its rows: the other list of that workspace was not in question.
                Fetched.Gone -> { if (list == EverywhereList.Mine) tickets = tickets - id else threads = threads - id; failed.remove(id) }
                Fetched.Failed -> failed += id
            }
            s.copy(tickets = tickets, threads = threads, failed = s.failed + (list to failed), loadedOnce = s.loadedOnce + list, loading = false)
        }
    }

    private sealed interface Fetched {
        data class Rows(val tickets: List<Ticket> = emptyList(), val threads: List<MailThread> = emptyList()) : Fetched
        data object Gone : Fetched
        data object Failed : Fetched
    }

    private suspend fun fetch(client: ApiClient, list: EverywhereList, id: String): Fetched = try {
        val scope = WorkspaceScope.Id(id)
        if (list == EverywhereList.Mine) Fetched.Rows(tickets = client.get<Page<Ticket>>("v1/tickets", mapOf("status" to "open,pending,on_hold", "assignee" to "me", "sort" to "last_message_at", "order" to "desc", "limit" to perWorkspace.toString()), scope).data)
        else Fetched.Rows(threads = client.get<Page<MailThread>>("v1/collab/threads", mapOf("box" to "inbox", "limit" to perWorkspace.toString()), scope).data)
    } catch (c: CancellationException) {
        throw c
    } catch (e: Exception) {
        if (e is ApiError.Problem && (e.status == 403 || e.status == 404)) Fetched.Gone else Fetched.Failed
    }
}
