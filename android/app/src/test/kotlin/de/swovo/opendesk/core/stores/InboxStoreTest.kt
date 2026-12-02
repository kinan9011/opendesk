package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxFilters
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.TeamTab
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketSort
import de.swovo.opendesk.core.model.TicketSortKey
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.Ref
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.stores.Desk.Companion.ticketJson
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class InboxStoreTest {
    private lateinit var desk: Desk
    private lateinit var store: InboxStore
    private val memory = object : ListMemory {
        val values = ConcurrentHashMap<String, String>()
        override suspend fun scope(owner: String) = values["s:$owner"]
        override suspend fun setScope(owner: String, key: String) { values["s:$owner"] = key }
        override suspend fun sort(list: String) = values["o:$list"]
        override suspend fun setSort(list: String, saved: String) { values["o:$list"] = saved }
    }
    private val keys = AtomicInteger()
    private val ada = UserRef("me", "Ada")

    @Before fun setUp() {
        desk = Desk()
        store = InboxStore(desk.scope, memory, searchDebounceMs = 40, summaryEveryMs = 60, quietReloadMs = 40, newKey = { "key-${keys.incrementAndGet()}" })
    }

    @After fun tearDown() { store.stop(); desk.close() }

    private fun start(vararg tickets: String) {
        desk.tickets += tickets
        store.start(desk.client, "me", "w1")
        desk.await { store.state.value.loadedOnce }
    }

    private val ids get() = store.state.value.tickets.map { it.id }

    @Test fun startLoadsTheLastScopeAndTheSummary() {
        memory.values["s:${desk.client.instance.apiUrl.host}|w1|me"] = "folder:open"
        start(ticketJson("t1"))
        assertEquals(InboxScope.FolderOf(Folder.Open), store.state.value.scope)
        desk.await { store.state.value.summary != null }
        assertEquals("open", desk.requests("GET /v1/tickets").first().url.queryParameter("status"))
        assertEquals(1, store.state.value.summary?.total)
    }

    @Test fun theFirstListIsMineWithItsQuery() {
        start(ticketJson("t1"))
        val url = desk.requests("GET /v1/tickets").first().url
        assertEquals("open,pending,on_hold", url.queryParameter("status")); assertEquals("me", url.queryParameter("assignee"))
        assertEquals("last_message_at", url.queryParameter("sort")); assertEquals("desc", url.queryParameter("order")); assertEquals("50", url.queryParameter("limit"))
    }

    @Test fun switchingScopeResetsFiltersButANewTabOfTheSameTeamKeepsThem() {
        start(ticketJson("t1"))
        store.setScope(InboxScope.Team("a", TeamTab.Open)); desk.await { store.state.value.loadedOnce }
        store.setFilters(InboxFilters(priorities = setOf(Priority.High))); desk.settle()
        store.setTeamTab(TeamTab.Pending); desk.settle()
        assertEquals(setOf(Priority.High), store.state.value.filters.priorities)
        store.setScope(InboxScope.FolderOf(Folder.Solved)); desk.settle()
        assertTrue(store.state.value.filters.isEmpty)
    }

    @Test fun aTeamInboxQueryDropsTheTeamFilterAndAMailboxQueryDropsTheMailboxFilter() {
        start()
        store.setFilters(InboxFilters(teams = setOf("x"), mailboxId = "mb", tags = setOf("vip")))
        store.setScope(InboxScope.Team("a", TeamTab.All))
        desk.await { desk.requests("GET /v1/tickets").any { it.url.queryParameter("team_id") == "a" } }
        val q = store.filterQuery().toMap()
        assertEquals("a", q["team_id"]); assertNull(q["tag"])
        store.setScope(InboxScope.Mailbox("m1", Folder.Open))
        desk.settle()
        store.setFilters(InboxFilters(mailboxId = "other", priorities = setOf(Priority.Low)))
        assertEquals("m1", store.filterQuery().toMap()["mailbox_id"]); assertEquals("low", store.filterQuery().toMap()["priority"])
    }

    @Test fun aViewIsRequestedByItsId() {
        start()
        store.setScope(InboxScope.View("v9")); desk.await { desk.requests("GET /v1/tickets").any { it.url.queryParameter("view_id") == "v9" } }
    }

    @Test fun pagesAppendDeduplicated() {
        desk.pageSize = 2
        start(ticketJson("t1"), ticketJson("t2"), ticketJson("t3"), ticketJson("t4"))
        assertEquals(listOf("t1", "t2"), ids); assertEquals("c2", store.state.value.nextCursor)
        desk.tickets.add(0, ticketJson("t2")) // a repeated row on the next page
        runBlocking { store.loadMore() }
        assertEquals(listOf("t1", "t2", "t3"), ids.distinct().take(3))
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun anOlderAnswerNeverReplacesANewerOne() {
        start(ticketJson("t1"))
        val slow = AtomicInteger()
        val first = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        desk.on("GET /v1/tickets") { r ->
            if (slow.incrementAndGet() == 1) { first.countDown(); release.await(15, java.util.concurrent.TimeUnit.SECONDS); json(body = """{"data":[${ticketJson("old")}],"next_cursor":null}""") }
            else json(body = """{"data":[${ticketJson("new")}],"next_cursor":null}""")
        }
        store.reload(); assertTrue(first.await(5, java.util.concurrent.TimeUnit.SECONDS)); store.reload()
        desk.await { ids == listOf("new") }
        release.countDown(); desk.settle(500)
        assertEquals(listOf("new"), ids)
    }

    @Test fun staleAnswersAreDropped() {
        // Two loads in flight at once (neither cancelled): the answer of the older one never replaces the newer one's.
        start(ticketJson("t1"))
        val slow = AtomicInteger()
        val firstAt = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        desk.on("GET /v1/tickets") {
            if (slow.incrementAndGet() == 1) { firstAt.countDown(); release.await(15, java.util.concurrent.TimeUnit.SECONDS); json(body = """{"data":[${ticketJson("old")}],"next_cursor":null}""") }
            else json(body = """{"data":[${ticketJson("new")}],"next_cursor":null}""")
        }
        runBlocking {
            val first = async { store.refresh() }
            kotlinx.coroutines.withTimeout(5000) { while (firstAt.count > 0L) kotlinx.coroutines.delay(10) } // the first read is at the server (a yield, not a block: this runs on the test's own event loop)
            val second = async { store.refresh() }
            second.await(); release.countDown(); first.await()
        }
        assertEquals(listOf("new"), ids)
    }

    @Test fun aBurstOfSearchTextIsOneRequest() {
        start(ticketJson("t1"))
        val before = desk.requests("GET /v1/tickets").size
        "refund".forEachIndexed { i, _ -> store.setSearch("refund".take(i + 1)) }
        desk.settle(300)
        val after = desk.requests("GET /v1/tickets").drop(before)
        assertEquals(1, after.size); assertEquals("refund", after[0].url.queryParameter("q"))
        assertNull("a search is not counted", store.state.value.summary)
    }

    @Test fun ticketUpdatedMovesRowsBetweenFolders() {
        start(ticketJson("t1", assignee = "me"))
        assertEquals(listOf("t1"), ids)
        store.handle(Desk.event("ticket.updated", """{"ticket":${ticketJson("t1", assignee = "other")}}"""))
        assertEquals(emptyList<String>(), ids)
        store.handle(Desk.event("ticket.updated", """{"ticket":${ticketJson("t9", assignee = "me")}}"""))
        assertEquals(listOf("t9"), ids)
        store.handle(Desk.event("ticket.updated", """{"ticket":${ticketJson("t9", assignee = "me", status = "solved")}}"""))
        assertEquals(emptyList<String>(), ids)
    }

    @Test fun placeKeepsTheListInTheChosenOrder() {
        start(ticketJson("a", assignee = "me", last = "2026-01-01T10:00:00Z", priority = "low"), ticketJson("b", assignee = "me", last = "2026-01-02T10:00:00Z", priority = "urgent"))
        store.handle(Desk.event("ticket.created", """{"ticket":${ticketJson("c", assignee = "me", last = "2026-01-03T10:00:00Z", priority = "normal")}}"""))
        assertEquals(listOf("c", "b", "a"), ids)
        desk.tickets += ticketJson("c", assignee = "me", last = "2026-01-03T10:00:00Z", priority = "normal")
        store.setSort(TicketSort(TicketSortKey.PriorityKey, true)); desk.settle()
        store.handle(Desk.event("ticket.updated", """{"ticket":${ticketJson("a", assignee = "me", last = "2026-01-01T10:00:00Z", priority = "high")}}"""))
        assertEquals(listOf("b", "a", "c"), ids)
    }

    @Test fun theSortIsRememberedPerList() {
        start(ticketJson("t1"))
        store.setSort(TicketSort(TicketSortKey.Created, false)); desk.settle()
        assertEquals("created_at asc", memory.values.entries.single { it.key.startsWith("o:") }.value)
    }

    @Test fun aViewKeepsItsRowsAndReloadsForNewTickets() {
        start(ticketJson("t1"))
        store.setScope(InboxScope.View("v1")); desk.await { store.state.value.loadedOnce && store.state.value.scope is InboxScope.View }
        desk.settle()
        val before = desk.requests("GET /v1/tickets").size
        store.handle(Desk.event("ticket.created", """{"ticket":${ticketJson("brand-new")}}"""))
        desk.await { desk.requests("GET /v1/tickets").size > before }
    }

    @Test fun hiddenAndDeletedEventsRemoveTheRow() {
        start(ticketJson("t1", assignee = "me"), ticketJson("t2", assignee = "me"))
        store.handle(Desk.event("ticket.hidden", """{"ticket_id":"t1"}""", seq = 2))
        assertEquals(listOf("t2"), ids)
        store.handle(Desk.event("ticket.deleted", """{"ticket_id":"t2"}""", seq = 3))
        assertEquals(emptyList<String>(), ids)
    }

    @Test fun aResyncReloads() {
        start(ticketJson("t1", assignee = "me"))
        desk.tickets += ticketJson("t2", assignee = "me")
        store.handle(RealtimeUpdate.Resync)
        desk.await { ids.size == 2 }
    }

    @Test fun aTicketEventRecountsOnceForABurst() {
        start(ticketJson("t1", assignee = "me"))
        desk.await { store.state.value.summary != null }
        val before = desk.requests("GET /v1/tickets/summary").size
        repeat(5) { store.handle(Desk.event("ticket.updated", """{"ticket":${ticketJson("t1", assignee = "me")}}""", seq = it + 2L)) }
        desk.settle(400)
        assertEquals(1, desk.requests("GET /v1/tickets/summary").size - before)
    }

    // MARK: Changes

    @Test fun aPatchShowsAtOnceAndKeepsTheSavedCopy() {
        start(ticketJson("t1", assignee = "me", priority = "low"))
        desk.on("PATCH /v1/tickets/t1") { json(body = ticketJson("t1", assignee = "me", priority = "urgent")) }
        val saved = runBlocking { store.patch(store.state.value.tickets[0], TicketPatch(priority = Priority.Urgent), emptyList(), ada) }
        assertEquals(Priority.Urgent, saved.priority); assertEquals(Priority.Urgent, store.state.value.tickets[0].priority)
        assertEquals("""{"priority":"urgent"}""", desk.requests("PATCH /v1/tickets/t1").single().bodyText)
    }

    @Test fun aRefusedPatchPutsTheRowBack() {
        start(ticketJson("t1", assignee = "me", priority = "low"))
        desk.on("PATCH /v1/tickets/t1") { json(422, """{"detail":"no"}""") }
        try { runBlocking { store.patch(store.state.value.tickets[0], TicketPatch(priority = Priority.Urgent), emptyList(), ada) }; fail() } catch (_: Exception) { }
        assertEquals(Priority.Low, store.state.value.tickets[0].priority)
    }

    @Test fun a404OnPatchDropsTheRow() {
        start(ticketJson("t1", assignee = "me"))
        desk.on("PATCH /v1/tickets/t1") { json(404, """{"code":"not_found"}""") }
        try { runBlocking { store.patch(store.state.value.tickets[0], TicketPatch(priority = Priority.Urgent), emptyList(), ada) }; fail() } catch (_: Exception) { }
        assertEquals(emptyList<String>(), ids)
    }

    @Test fun anAssignmentToSomeoneElseLeavesMineAndComesBackOnFailure() {
        start(ticketJson("t1", assignee = "me"), ticketJson("t2", assignee = "me"))
        desk.on("POST /v1/tickets/bulk") { json(500, """{"detail":"boom"}""") }
        try { runBlocking { store.bulk(listOf("t1"), TicketPatch.assign("other"), members = emptyList(), meRef = ada) }; fail() } catch (_: Exception) { }
        assertEquals(setOf("t1", "t2"), ids.toSet())
    }

    @Test fun bulkFailureRestoresOnlyTouchedRows() {
        start(ticketJson("t1", assignee = "me", priority = "low"), ticketJson("t2", assignee = "me", priority = "low"), ticketJson("t3", assignee = "me", priority = "low"))
        desk.on("POST /v1/tickets/bulk") { json(500, """{"detail":"boom"}""") }
        try { runBlocking { store.bulk(listOf("t1", "t2"), TicketPatch(priority = Priority.High), members = emptyList(), meRef = ada) }; fail() } catch (_: Exception) { }
        assertEquals(listOf(Priority.Low, Priority.Low, Priority.Low), store.state.value.tickets.map { it.priority })
    }

    @Test fun realtimeDuringFlightIsKept() {
        start(ticketJson("t1", assignee = "me", priority = "low"), ticketJson("t2", assignee = "me", priority = "low"))
        desk.on("POST /v1/tickets/bulk") {
            // A teammate changes t1 while the request is in flight; its event must survive the rollback.
            store.handle(Desk.event("ticket.updated", """{"ticket":${ticketJson("t1", assignee = "me", priority = "urgent")}}"""))
            json(500, """{"detail":"boom"}""")
        }
        try { runBlocking { store.bulk(listOf("t1", "t2"), TicketPatch(priority = Priority.High), members = emptyList(), meRef = ada) }; fail() } catch (_: Exception) { }
        val byId = store.state.value.tickets.associateBy { it.id }
        assertEquals(Priority.Urgent, byId["t1"]!!.priority)
        assertEquals(Priority.Low, byId["t2"]!!.priority)
    }

    @Test fun bulkSendsOneIdempotencyKeyPerAction() {
        start(ticketJson("t1", assignee = "me"), ticketJson("t2", assignee = "me"))
        desk.on("POST /v1/tickets/bulk") { json(204, "") }
        runBlocking {
            store.bulk(listOf("t1"), TicketPatch(status = TicketStatus.Solved), members = emptyList(), meRef = ada)
            store.bulkDelete(listOf("t2"))
        }
        val keys = desk.requests("POST /v1/tickets/bulk").map { it.headers["Idempotency-Key"] }
        assertEquals(listOf("key-1", "key-2"), keys)
    }

    @Test fun bulkBodiesCarryIdsAndPatchOrDelete() {
        start(ticketJson("t1", assignee = "me"))
        desk.on("POST /v1/tickets/bulk") { json(204, "") }
        runBlocking { store.bulk(listOf("t1"), TicketPatch(addTags = listOf("x")), members = emptyList(), meRef = ada); store.bulkDelete(listOf("t1")) }
        val bodies = desk.requests("POST /v1/tickets/bulk").map { it.bodyText }
        assertEquals("""{"ids":["t1"],"patch":{"add_tags":["x"]}}""", bodies[0])
        assertEquals("""{"ids":["t1"],"delete":true}""", bodies[1])
    }

    @Test fun bulkTakesOneToAHundredIds() {
        start()
        try { runBlocking { store.bulk(List(101) { "t$it" }, TicketPatch(spam = true), members = emptyList(), meRef = ada) }; fail() } catch (_: IllegalArgumentException) { }
        try { runBlocking { store.bulkDelete(emptyList()) }; fail() } catch (_: IllegalArgumentException) { }
    }

    @Test fun aRefusedDeleteBringsTheRowsBack() {
        start(ticketJson("t1", assignee = "me"), ticketJson("t2", assignee = "me"))
        desk.on("POST /v1/tickets/bulk") { json(403, """{"code":"forbidden"}""") }
        try { runBlocking { store.bulkDelete(listOf("t1")) }; fail() } catch (_: Exception) { }
        assertEquals(listOf("t1", "t2"), ids)
    }

    @Test fun bulkMatchingSendsTheListQueryAndReloads() {
        start(ticketJson("t1", assignee = "me"))
        store.setFilters(InboxFilters(priorities = setOf(Priority.High, Priority.Urgent), untagged = true, fields = listOf(de.swovo.opendesk.core.model.FieldFilter("plan", "any", "pro"))))
        store.setSearch("refund"); desk.settle(300)
        desk.on("POST /v1/tickets/bulk") { json(body = """{"updated":7}""") }
        val n = runBlocking { store.bulkMatching(TicketPatch(status = TicketStatus.Solved)) }
        assertEquals(7, n)
        val body = desk.requests("POST /v1/tickets/bulk").single().bodyText
        assertTrue(body, """"status":["open","pending","on_hold"]""" in body)
        assertTrue(body, """"assignee":"me"""" in body)
        assertTrue(body, """"priority":["urgent","high"]""" in body)
        assertTrue(body, """"untagged":true""" in body)
        assertTrue(body, """"q":"refund"""" in body)
        assertTrue(body, """"fields":[{"key":"plan","op":"any","value":"pro"}]""" in body)
        assertTrue(body, """"patch":{"status":"solved"}""" in body)
        assertNotNull(desk.requests("POST /v1/tickets/bulk").single().headers["Idempotency-Key"])
    }

    @Test fun stopForgetsEverything() {
        start(ticketJson("t1", assignee = "me"))
        store.stop()
        assertEquals(emptyList<String>(), ids)
        store.handle(Desk.event("ticket.updated", """{"ticket":${ticketJson("t1", assignee = "me")}}"""))
        assertEquals(emptyList<String>(), ids)
    }
}
