package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class WorkspaceLookupStoreTest {
    private val desk = Desk()
    private val store = WorkspaceLookupStore(desk.scope, debounceMs = 30)
    private val teamLoads = AtomicInteger()

    @After fun tearDown() { store.stop(); desk.close() }

    private fun routes() {
        desk.on("GET /v1/views") { json(body = """{"data":[{"id":"v1","name":"Late"}]}""") }
        desk.on("GET /v1/teams") { teamLoads.incrementAndGet(); json(body = """{"data":[{"id":"a","name":"A","member_ids":["me"]},{"id":"b","name":"B","member_ids":["x"]}]}""") }
        desk.on("GET /v1/mailboxes") { json(body = """{"data":[{"id":"m1","email":"help@acme.com"}]}""") }
        desk.on("GET /v1/tags") { json(body = """{"data":[{"id":"t1","name":"vip"}],"next_cursor":null}""") }
        desk.on("GET /v1/members") { json(body = """{"data":[{"user":{"id":"u1","name":"Ada"},"role":"agent"}]}""") }
        desk.on("GET /v1/saved-replies") { json(body = """{"data":[{"id":"r1","title":"Hi","body_html":"<p>Hi</p>"}]}""") }
        desk.on("GET /v1/custom-fields") { json(body = """{"data":[{"key":"plan","name":"Plan","type":"select"}]}""") }
    }

    @Test fun loadsEveryListAndKnowsMyTeams() {
        routes(); store.start(desk.client)
        desk.await { store.state.value.loadedOnce }
        val s = store.state.value
        assertEquals(listOf("Late"), s.views.map { it.name }); assertEquals(1, s.mailboxes.size); assertEquals(1, s.tags.size)
        assertEquals(listOf("Ada"), s.members.map { it.user.name }); assertEquals(1, s.savedReplies.size); assertTrue(s.fields.single().isSelect)
        assertEquals(setOf("a"), s.myTeamIds("me"))
        assertEquals(emptySet<String>(), s.myTeamIds(null))
    }

    @Test fun aTeamEventReloadsOnlyTeamsOnceForABurst() {
        routes(); store.start(desk.client); desk.await { store.state.value.loadedOnce }
        val before = teamLoads.get()
        repeat(4) { store.handle(Desk.event("team.updated", seq = it + 1L)) }
        desk.settle(250)
        assertEquals(1, teamLoads.get() - before)
        assertEquals(1, desk.requests("GET /v1/views").size)
    }

    @Test fun aListThatFailsKeepsItsLastCopy() {
        routes(); store.start(desk.client); desk.await { store.state.value.loadedOnce }
        desk.on("GET /v1/views") { json(500, "{}") }
        store.handle(Desk.event("view.updated")); desk.settle(200)
        assertEquals(1, store.state.value.views.size)
    }
}
