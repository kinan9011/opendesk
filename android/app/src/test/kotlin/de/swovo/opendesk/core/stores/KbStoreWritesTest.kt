package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.ai.AiNotice
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KbStoreWritesTest {
    private val rig = KnowledgeRig()
    @After fun tearDown() = rig.close()
    private val kb get() = rig.hub.kb
    private fun ready(collections: String = """[{"id":"c1","name":"A","position":0},{"id":"c2","name":"B","position":1}]""") { rig.kbRoutes(collections = collections); rig.start(); KnowledgeRig.until(rig) { kb.state.value.loadedOnce } }

    @Test fun aCollectionIsCreatedWithAKeyAndShownAtOnce() {
        ready(); rig.desk.on("POST /v1/kb/collections") { json(201, """{"id":"c3","name":"New","position":2}""") }
        assertEquals("c3", runIo { kb.createCollection(" New ", " d ") }!!.id)
        assertEquals(listOf("c1", "c2", "c3"), kb.state.value.collections.map { it.id })
        val req = rig.requests("POST /v1/kb/collections").single(); assertNotNull(req.headers["Idempotency-Key"]); assertTrue(req.bodyText, "\"name\":\"New\"" in req.bodyText && "\"description\":\"d\"" in req.bodyText)
    }

    @Test fun aCollectionIsUpdatedAndABadIdNeverReachesTheNetwork() {
        ready(); rig.desk.on("PATCH /v1/kb/collections/c1") { json(body = """{"id":"c1","name":"Renamed","position":0}""") }
        assertTrue(runIo { kb.updateCollection("c1", "Renamed", "") }); assertEquals("Renamed", kb.state.value.collections.first { it.id == "c1" }.name)
        val before = rig.desk.requests.size
        try { runIo { kb.updateCollection("../x", "n", "") }; org.junit.Assert.fail() } catch (_: IllegalArgumentException) { }
        assertEquals(before, rig.desk.requests.size)
    }

    @Test fun aFailedDeleteBringsBackOnlyThatCollectionAndOnlyWhileTheListIsUnchanged() {
        ready(); rig.desk.on("DELETE /v1/kb/collections/c1") { json(500, "{}") }
        assertFalse(runIo { kb.deleteCollection(kb.state.value.collections.first { it.id == "c1" }) })
        assertEquals(listOf("c1", "c2"), kb.state.value.collections.map { it.id }); assertNotNull(kb.state.value.error)
    }

    @Test fun aDeleteThatWasAlreadyDoneIsSuccessAndTheFilterOfTheCollectionIsDropped() {
        ready(); rig.desk.on("DELETE /v1/kb/collections/c1") { json(404, """{"code":"not_found"}""") }; kb.setCollection("c1")
        assertTrue(runIo { kb.deleteCollection(kb.state.value.collections.first { it.id == "c1" }) }); assertNull(kb.state.value.collectionId); assertFalse(kb.state.value.collections.any { it.id == "c1" })
    }

    @Test fun aDraftSendsOnlyValidTicketIdsAndATopicAndNeverSavesAnything() {
        ready(); rig.desk.on("POST /v1/kb/articles/ai/draft") { json(body = """{"title":"T","body_html":"<p>x</p>","excerpt":"e"}""") }
        val (draft, notice) = runIo { kb.draft(listOf("t1", "../x", "t1", "t2"), "  refunds ") }
        assertEquals("T", draft!!.title); assertNull(notice)
        val body = rig.requests("POST /v1/kb/articles/ai/draft").single().bodyText
        assertTrue(body, "\"ticket_ids\":[\"t1\",\"t2\"]" in body && "\"topic\":\"refunds\"" in body); assertTrue(rig.requests("POST /v1/kb/articles").isEmpty())
    }

    @Test fun nothingIsAskedWithoutATopicOrATicket() {
        ready(); val before = rig.desk.requests.size
        val (draft, notice) = runIo { kb.draft(listOf("../x"), "  ") }; assertNull(draft); assertNull(notice); assertEquals(before, rig.desk.requests.size)
    }

    @Test fun aRefusedDraftIsAFixedNoticeNeverTheServersText() {
        ready(); rig.desk.on("POST /v1/kb/articles/ai/draft") { json(402, """{"code":"usage_limit","detail":"Customer Acme owes 42 dollars"}""") }
        val (draft, notice) = runIo { kb.draft(emptyList(), "topic") }; assertNull(draft); assertEquals(AiNotice.UsageLimit, notice); assertFalse(notice!!.message.contains("Acme"))
    }

    @Test fun ticketSearchReturnsOnlyValidIdsAndAsksForTheTextWithoutKeepingIt() {
        ready(); rig.desk.on("GET /v1/tickets") { json(body = """{"data":[${Desk.ticketJson("t1")},${Desk.ticketJson("t2")}]}""") }
        assertEquals(2, runIo { kb.searchTickets("refund") }.size); val q = rig.requests("GET /v1/tickets").single().url
        assertEquals("refund", q.queryParameter("q")); assertEquals("false", q.queryParameter("spam")); assertEquals("8", q.queryParameter("limit"))
    }
}
