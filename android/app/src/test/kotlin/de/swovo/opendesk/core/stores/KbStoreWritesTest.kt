package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.ai.AiNotice
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
        // The server models the delete (c1 is gone for every later read, 404 included) and the read the filter change started is awaited before acting: what is asserted is the settled state, not the instant a reload is in flight.
        val gone = AtomicBoolean(false)
        ready(); rig.desk.on("GET /v1/kb/collections") { json(body = if (gone.get()) """{"data":[{"id":"c2","name":"B","position":1}]}""" else """{"data":[{"id":"c1","name":"A","position":0},{"id":"c2","name":"B","position":1}]}""") }
        rig.desk.on("DELETE /v1/kb/collections/c1") { gone.set(true); json(404, """{"code":"not_found"}""") }
        kb.setCollection("c1"); KnowledgeRig.until(rig) { !kb.state.value.loading && rig.requests("GET /v1/kb/articles").any { it.url.queryParameter("collection_id") == "c1" } }
        assertTrue(runIo { kb.deleteCollection(kb.state.value.collections.first { it.id == "c1" }) }); assertNull(kb.state.value.collectionId)
        KnowledgeRig.until(rig) { !kb.state.value.loading && rig.requests("GET /v1/kb/collections").size >= 3 }
        assertFalse(kb.state.value.collections.any { it.id == "c1" }); assertNull(kb.state.value.collectionId); assertEquals(listOf("c2"), kb.state.value.collections.map { it.id })
    }

    /**
     * The race under the flaky test above, made deterministic: the list read that `setCollection` started is held at the server until the delete request arrives, so its answer (written before the delete)
     * lands after the collection left the list. The server then answers 404 and the reload that follows is held too, so what the list shows right after the call is exactly what the stale read left.
     */
    @Test fun aDeleteWhileTheFilterReloadIsStillInFlightNeverBringsTheCollectionBack() {
        ready()
        val deleteArrived = CountDownLatch(1); val releaseReload = CountDownLatch(1); val staleLanded = CountDownLatch(1)
        val watcher = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { kb.state.first { s -> s.collections.any { it.id == "c1" } && s.loadedOnce && deleteArrived.count == 0L }; staleLanded.countDown() }
        val gone = AtomicBoolean(false); val calls = AtomicInteger()
        fun listed() = json(body = if (gone.get()) """{"data":[{"id":"c2","name":"B","position":1}]}""" else """{"data":[{"id":"c1","name":"A","position":0},{"id":"c2","name":"B","position":1}]}""")
        rig.desk.on("GET /v1/kb/collections") {
            when (calls.incrementAndGet()) {
                1 -> listed().also { deleteArrived.await(5, TimeUnit.SECONDS) } // the read of the filter change: answered from before the delete, delivered after it started
                2 -> { releaseReload.await(5, TimeUnit.SECONDS); listed() } // the reload after the 404
                else -> listed()
            }
        }
        rig.desk.on("DELETE /v1/kb/collections/c1") {
            deleteArrived.countDown()
            // The stale read gets its chance to land: a latch the state collector opens the moment the collection reappears (it never does when the store drops the read, so the wait is bounded and short).
            staleLanded.await(300, TimeUnit.MILLISECONDS)
            gone.set(true); json(404, """{"code":"not_found"}""")
        }
        kb.setCollection("c1"); KnowledgeRig.until(rig) { calls.get() >= 1 }
        assertTrue(runIo { kb.deleteCollection(kb.state.value.collections.first { it.id == "c1" }) })
        assertNull(kb.state.value.collectionId)
        assertFalse("a list read that began before the delete must not bring the collection back", kb.state.value.collections.any { it.id == "c1" })
        releaseReload.countDown()
        KnowledgeRig.until(rig) { !kb.state.value.loading && calls.get() >= 2 }
        assertFalse(kb.state.value.collections.any { it.id == "c1" }); assertNull(kb.state.value.collectionId)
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

    /** A failed delete must not leave a dropped list read behind: the read the delete invalidated is made again. */
    @Test fun aFailedDeleteReadsTheListAgainWhenARefreshWasInFlight() {
        ready()
        val held = rig.desk.hold("GET /v1/kb/collections") { json(body = """{"data":[{"id":"c1","name":"A","position":0},{"id":"c2","name":"B","position":1}]}""") }
        rig.desk.on("DELETE /v1/kb/collections/c1") { json(500, "{}") }
        kb.setCollection("c2"); held.awaitArrived()
        assertFalse(runIo { kb.deleteCollection(kb.state.value.collections.first { it.id == "c1" }) })
        held.release()
        KnowledgeRig.until(rig) { rig.requests("GET /v1/kb/collections").size >= 3 && !kb.state.value.loading }
        assertEquals("the list is the server's again", listOf("c1", "c2"), kb.state.value.collections.map { it.id })
    }
}
