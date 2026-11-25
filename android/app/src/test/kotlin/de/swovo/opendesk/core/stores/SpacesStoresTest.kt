package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.EverywhereList
import de.swovo.opendesk.core.model.Space
import de.swovo.opendesk.core.model.SpaceItem
import de.swovo.opendesk.core.model.SpaceSection
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.realtime.FakeSocket
import de.swovo.opendesk.core.realtime.PhoenixFrame
import de.swovo.opendesk.core.realtime.SocketSignal
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class SpacesStoreTest {
    private val desk = Desk()
    private var n = 0
    private val remembered = mutableMapOf<String, String?>()
    private val store = SpacesStore(desk.scope, object : ActiveSpaceMemory {
        override suspend fun get(owner: String) = remembered[owner]
        override suspend fun set(owner: String, id: String?) { remembered[owner] = id }
    }, { "sp${++n}" })
    @After fun tearDown() { store.stop(); desk.close() }

    private fun spaceJson(id: String, name: String = "S $id") = """{"id":"$id","name":"$name","sections":[]}"""
    private fun start(list: String = "[${spaceJson("a")},${spaceJson("b")}]") {
        desk.on("GET /v1/me/spaces") { json(body = """{"spaces":$list,"saved":true}""") }
        store.start(desk.client, "acct"); desk.await { store.state.value.loaded }
    }

    @Test fun loadsWithoutAWorkspaceHeader() {
        start(); assertEquals(listOf("a", "b"), store.state.value.spaces.map { it.id })
        assertNull(desk.requests("GET /v1/me/spaces").single().headers["OD-Workspace"])
    }

    @Test fun theActiveSpaceIsAnIdRememberedPerAccountAndForgottenWhenItIsGone() {
        remembered["acct"] = "b"; start(); assertEquals("b", store.state.value.active!!.id)
        store.pick("zzz-not-there"); assertNull(store.state.value.active)
        store.pick("../x"); assertNull(store.state.value.activeId)
    }

    @Test fun editingSavesTheWholeListAndKeepsTheAnswer() = runBlocking {
        start(); desk.on("PUT /v1/me/spaces") { r -> json(body = """{"spaces":[${spaceJson("a")},${spaceJson("b")},${spaceJson("c", "Morning")}],"saved":true}""") }
        assertNull(store.upsert(store.newSpace("Morning").copy(id = "c")))
        val body = desk.requests("PUT /v1/me/spaces").single().bodyText
        assertTrue(body.contains(""""id":"c"""")); assertNull(desk.requests("PUT /v1/me/spaces").single().headers["OD-Workspace"])
        assertEquals(listOf("a", "b", "c"), store.state.value.spaces.map { it.id })
    }

    @Test fun limitsAreCheckedBeforeTheNetwork() = runBlocking {
        start(); val tooLong = Space("x", "y".repeat(41))
        assertTrue(store.upsert(tooLong)!!.contains("name")); assertEquals(0, desk.requests("PUT /v1/me/spaces").size)
        val many = Space("m", "Many", sections = listOf(SpaceSection("s", items = List(61) { SpaceItem(kind = "team", id = "t$it") })))
        assertNotNull(store.upsert(many)); assertEquals(0, desk.requests("PUT /v1/me/spaces").size)
    }

    @Test fun aFailedSaveRestoresOnlyTheTouchedSpace() = runBlocking {
        start(); desk.on("PUT /v1/me/spaces") { json(500, "{}") }
        assertEquals("Couldn't save your Spaces.", store.upsert(Space("a", "Renamed")))
        assertEquals("S a", store.state.value.spaces.first { it.id == "a" }.name); assertEquals(listOf("a", "b"), store.state.value.spaces.map { it.id })
    }

    @Test fun aFailedSaveDoesNotUndoALaterEditToAnotherSpace() = runBlocking {
        start(); val gate = java.util.concurrent.CountDownLatch(1)
        desk.on("PUT /v1/me/spaces") { gate.await(2, java.util.concurrent.TimeUnit.SECONDS); json(500, "{}") }
        val first = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { store.upsert(Space("a", "First")) }
        desk.await { store.state.value.saving }
        // A second edit of another Space lands while the first save is in flight (it waits for the lock, the list already has both).
        val second = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { store.upsert(Space("b", "Second")) }
        desk.settle(100); gate.countDown(); first.await(); second.await()
        assertEquals("S a", store.state.value.spaces.first { it.id == "a" }.name)
    }

    @Test fun twoQuickEditsAreBothSavedAndKept() = runBlocking {
        start(); val puts = CopyOnWriteArrayList<String>()
        desk.on("PUT /v1/me/spaces") { r -> puts += r.bodyText; Thread.sleep(250); val arr = r.bodyText.substringAfter("\"spaces\":").dropLast(1); json(body = "{\"spaces\":" + arr + ",\"saved\":true}") }
        val a = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { store.upsert(Space("a", "First")) }
        desk.await { store.state.value.saving && puts.isNotEmpty() }
        val b = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { store.upsert(Space("b", "Second")) }
        assertNull(a.await()); assertNull(b.await())
        val last = puts.last()
        assertTrue("the last list sent has both edits: $last", last.contains("First") && last.contains("Second"))
        assertEquals(listOf("First", "Second"), store.state.value.spaces.map { it.name })
    }

    @Test fun aSaveForAnotherAccountIsDropped() = runBlocking {
        start(); desk.on("PUT /v1/me/spaces") { Thread.sleep(250); json(body = """{"spaces":[${spaceJson("zzz")}],"saved":true}""") }
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { store.upsert(Space("a", "Mine")) }
        desk.await { store.state.value.saving }; store.stop(); job.await()
        assertTrue(store.state.value.spaces.isEmpty())
    }

    @Test fun leavingTheEditorDoesNotCancelTheSave() = runBlocking {
        start(); desk.on("PUT /v1/me/spaces") { Thread.sleep(150); json(body = """{"spaces":[${spaceJson("a")}],"saved":true}""") }
        desk.scope.launch { store.upsert(Space("a", "Kept")) }; desk.await { desk.requests("PUT /v1/me/spaces").isNotEmpty() }
        desk.settle(400); assertEquals(1, desk.requests("PUT /v1/me/spaces").size); assertFalse(store.state.value.saving)
    }

    @Test fun itemIdsAreJustDataAndNeverPaths() = runBlocking {
        start(); desk.on("PUT /v1/me/spaces") { r -> json(body = """{"spaces":[],"saved":true}""") }
        store.upsert(Space("a", "S", sections = listOf(SpaceSection("s", items = listOf(SpaceItem("w", "team", "../../etc"))))))
        assertEquals(1, desk.requests("PUT /v1/me/spaces").size); assertTrue(desk.requests.none { it.url.encodedPath.contains("etc") })
    }

    @Test fun duplicateMoveAndDelete() = runBlocking {
        start(); desk.on("PUT /v1/me/spaces") { json(body = """{"spaces":[${spaceJson("b")},${spaceJson("a")}],"saved":true}""") }
        store.move("a", 1); assertEquals(listOf("b", "a"), JsonList.ids(desk.requests("PUT /v1/me/spaces").last().bodyText))
        assertEquals("S a copy", SpacesStore.uniqueName("S a", listOf(Space("x", "other"))))
        assertEquals("S a copy 2", SpacesStore.uniqueName("S a", listOf(Space("x", "S a copy"))))
    }

    @Test fun starterUsesTheNamedWorkspaceOnly() = runBlocking {
        start(); desk.on("GET /v1/sidebar/starter") { json(body = """{"space":${spaceJson("st")}}""") }
        assertEquals("st", store.starter("w2")!!.id); assertEquals("w2", desk.requests("GET /v1/sidebar/starter").single().headers["OD-Workspace"])
        assertNull("a bad workspace id never reaches a header", store.starter("w2 \r\nX: y"))
    }
}

private object JsonList { fun ids(body: String) = Regex(""""id":"([a-z0-9]+)","name"""").findAll(body).map { it.groupValues[1] }.toList() }

class OverviewStoreTest {
    private val desk = Desk()
    private val sockets = CopyOnWriteArrayList<FakeSocket>()
    private val loads = AtomicInteger()
    private val store = OverviewStore(desk.scope, { e -> FakeSocket(e).also { sockets += it } }, { _, _ -> "wss://g.example/websocket" }, flushMs = 40, idleMs = 80)
    @After fun tearDown() { store.stop(); desk.close() }

    private fun jwt(claims: String) = "h." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(claims.toByteArray()) + ".s"

    private fun start(members: Set<String> = setOf("w1", "w2", "w3")) {
        desk.on("GET /v1/me/overview") { loads.incrementAndGet(); json(body = """{"workspaces":[{"id":"w1","name":"A","ticket_counts":{"mine":1}},{"id":"w2","name":"B","ticket_counts":{"mine":5}}]}""") }
        desk.on("GET /v1/me/workspace-prefs") { json(body = """{"hidden":["w3"]}""") }
        store.start(desk.client, "u1", "w1", members); desk.await { store.state.value.loaded }
    }

    private fun event(ws: String, type: String) = SocketSignal.Message(PhoenixFrame(null, null, "workspace:$ws", "event", kotlinx.serialization.json.Json.parseToJsonElement("""{"id":"e-$ws-$type","seq":1,"workspace_id":"$ws","type":"$type","data":{"secret":"text"}}""")))

    @Test fun loadsOverviewAndPrefsWithoutAWorkspaceHeader() {
        start(); assertEquals(5, store.state.value.overview("w2")!!.ticketCounts!!.mine); assertEquals(setOf("w3"), store.state.value.hidden)
        assertNull(desk.requests("GET /v1/me/overview").single().headers["OD-Workspace"])
    }

    @Test fun noSocketForOneWorkspaceOrWithoutAFollower() {
        start(setOf("w1")); store.follow(); desk.settle(100); assertTrue(sockets.isEmpty())
    }

    @Test fun theSocketAsksForAnAllWorkspacesTokenAndJoinsOnlyMemberships() {
        start(); desk.on("POST /v1/realtime/token") { json(body = """{"token":"${jwt("""{"wid":"w1","workspaces":{"w2":{"teams":["t1","bad id"]},"w9":{"teams":[]}}}""")}"}""") }
        store.follow(); desk.await { sockets.isNotEmpty() }
        runBlocking { sockets.single().endpoint() }
        desk.await { sockets.single().joins.size > 1 }
        val joined = sockets.single().joins.map { it.first }.toSet()
        assertTrue("workspace:w2" in joined && "team:w2:t1" in joined && "user:u1" in joined)
        assertFalse("workspace:w9" in joined); assertFalse("workspace:w1" in joined); assertTrue(joined.none { it.contains("bad id") })
        assertEquals("true", desk.requests("POST /v1/realtime/token").single().url.queryParameter("all_workspaces"))
    }

    @Test fun socketEventsOnlyMarkAndRefetch() {
        start(); store.follow(); desk.await { sockets.isNotEmpty() }
        val before = loads.get(); val changed = CopyOnWriteArrayList<Set<String>>(); store.subscribe(1) { changed += it }
        sockets.single().signal(event("w2", "ticket.updated")); sockets.single().signal(event("w2", "message.created")); sockets.single().signal(event("w3", "collab.changed"))
        desk.await { loads.get() > before && changed.isNotEmpty() }
        assertEquals(1, loads.get() - before); assertEquals(setOf("w2", "w3"), changed.first())
    }

    @Test fun unknownWorkspaceEventsAreDropped() {
        start(); store.follow(); desk.await { sockets.isNotEmpty() }; val before = loads.get()
        sockets.single().signal(event("w9", "ticket.updated")); sockets.single().signal(event("w1", "ticket.updated")); sockets.single().signal(event("w2", "settings.updated"))
        desk.settle(250); assertEquals(before, loads.get())
    }

    @Test fun theSocketClosesAfterTheLastFollowerLeavesAndStopForgets() {
        start(); store.follow(); desk.await { sockets.isNotEmpty() }; store.follow(); store.unfollow(); desk.settle(200); assertFalse(sockets.single().finished)
        store.unfollow(); desk.await { sockets.single().finished }
        store.stop(); assertTrue(store.state.value.workspaces.isEmpty())
    }

    @Test fun coveredReadsClaimsOnlyForJoining() {
        assertEquals(mapOf("w1" to listOf("a"), "w2" to emptyList()), OverviewStore.covered(jwt("""{"wid":"w1","teams":["a"],"workspaces":{"w2":{}}}""")))
        assertTrue(OverviewStore.covered("garbage").isEmpty()); assertEquals("w2", OverviewStore.workspaceOf("team:w2:t")); assertNull(OverviewStore.workspaceOf("user:u"))
    }
}

class EverywhereStoreTest {
    private val desk = Desk()
    private val store = EverywhereStore(desk.scope)
    @After fun tearDown() { store.stop(); desk.close() }

    @Test fun onlyMembershipsAreQueriedAndEachWithItsOwnHeader() = runBlocking {
        desk.on("GET /v1/tickets") { r -> json(body = """{"data":[${Desk.ticketJson("t-${r.headers["OD-Workspace"]}", last = if (r.headers["OD-Workspace"] == "w2") "2026-02-01T00:00:00Z" else "2026-01-01T00:00:00Z")}]}""") }
        store.start(desk.client, setOf("w1", "w2"))
        store.load(EverywhereList.Mine, listOf("w1", "w2", "w9", "w2 \r\nX: y"))
        assertEquals(setOf("w1", "w2"), desk.requests("GET /v1/tickets").map { it.headers["OD-Workspace"] }.toSet())
        assertEquals(listOf("w2", "w1"), store.state.value.mineRows(setOf("w1", "w2")).map { it.workspaceId })
        assertEquals("me", desk.requests("GET /v1/tickets").first().url.queryParameter("assignee"))
    }

    @Test fun aForbiddenWorkspaceClearsItsRows() = runBlocking {
        val deny = java.util.concurrent.atomic.AtomicBoolean(false)
        desk.on("GET /v1/collab/threads") { r -> if (deny.get() && r.headers["OD-Workspace"] == "w2") json(403, """{"code":"feature_disabled"}""") else json(body = """{"data":[{"id":"th-${r.headers["OD-Workspace"]}","subject":"S","last_message_at":"2026-01-01T00:00:00Z"}]}""") }
        store.start(desk.client, setOf("w1", "w2")); store.load(EverywhereList.Mail, listOf("w1", "w2"))
        assertEquals(2, store.state.value.mailRows(setOf("w1", "w2")).size)
        deny.set(true); store.load(EverywhereList.Mail, listOf("w1", "w2"))
        assertEquals(listOf("w1"), store.state.value.mailRows(setOf("w1", "w2")).map { it.workspaceId })
    }

    @Test fun aFailedWorkspaceIsMarkedAndKeepsItsLastRows() = runBlocking {
        val fail = java.util.concurrent.atomic.AtomicBoolean(false)
        desk.on("GET /v1/tickets") { r -> if (fail.get()) json(500, "{}") else json(body = """{"data":[${Desk.ticketJson("t1")}]}""") }
        store.start(desk.client, setOf("w1")); store.load(EverywhereList.Mine, listOf("w1")); fail.set(true); store.load(EverywhereList.Mine, listOf("w1"))
        assertEquals(setOf("w1"), store.state.value.failed[EverywhereList.Mine]); assertEquals(1, store.state.value.tickets["w1"]!!.size)
    }

    @Test fun stopForgetsEveryRow() = runBlocking {
        desk.on("GET /v1/tickets") { json(body = """{"data":[${Desk.ticketJson("t1")}]}""") }
        store.start(desk.client, setOf("w1")); store.load(EverywhereList.Mine, listOf("w1")); store.stop()
        assertTrue(store.state.value.tickets.isEmpty()); runBlocking { store.load(EverywhereList.Mine, listOf("w1")) }; assertTrue(store.state.value.tickets.isEmpty())
    }
}

class RepairEverywhereOverviewTest {
    private val desk = Desk()
    @After fun tearDown() { desk.close() }

    @Test fun aGoneMailListLeavesTheTicketRowsOfThatWorkspaceAlone() = runBlocking {
        val store = EverywhereStore(desk.scope)
        desk.on("GET /v1/tickets") { json(body = """{"data":[${Desk.ticketJson("t1")}]}""") }
        desk.on("GET /v1/collab/threads") { json(403, """{"code":"feature_disabled"}""") }
        store.start(desk.client, setOf("w2"))
        store.load(EverywhereList.Mine, listOf("w2")); store.load(EverywhereList.Mail, listOf("w2"))
        assertEquals(1, store.state.value.tickets["w2"]!!.size); assertTrue(store.state.value.threads["w2"].orEmpty().isEmpty())
        store.stop()
    }

    @Test fun eventsDuringARefreshAreFlushedAfterItAndAWorkspaceSwitchKeepsTheFollowers() {
        val sockets = CopyOnWriteArrayList<FakeSocket>(); val loads = AtomicInteger()
        val store = OverviewStore(desk.scope, { e -> FakeSocket(e).also { sockets += it } }, { _, _ -> "wss://g.example/websocket" }, flushMs = 40, idleMs = 5000)
        desk.on("GET /v1/me/overview") { loads.incrementAndGet(); Thread.sleep(200); json(body = """{"workspaces":[{"id":"w1","name":"A"},{"id":"w2","name":"B"}]}""") }
        desk.on("GET /v1/me/workspace-prefs") { json(body = """{}""") }
        store.start(desk.client, "u1", "w1", setOf("w1", "w2", "w3")); desk.await { store.state.value.loaded }
        store.follow(); desk.await { sockets.isNotEmpty() }
        fun ev(ws: String) = SocketSignal.Message(PhoenixFrame(null, null, "workspace:$ws", "event", kotlinx.serialization.json.Json.parseToJsonElement("""{"id":"e$ws${System.nanoTime()}","seq":1,"workspace_id":"$ws","type":"ticket.updated","data":{}}""")))
        sockets.single().signal(ev("w2"))
        desk.await { loads.get() >= 2 }                       // the refresh the first event caused is running (200 ms)
        val during = loads.get()
        sockets.single().signal(ev("w3"))                      // an event arrives while it runs
        desk.await(6000) { loads.get() > during }              // and is flushed by a refresh of its own, not forgotten
        store.start(desk.client, "u1", "w9", setOf("w1", "w2", "w9"))   // a switch of workspace: the screen is still following
        desk.await { sockets.size >= 2 }
        store.stop()
    }
}
