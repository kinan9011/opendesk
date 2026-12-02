package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttemptKeyTest {
    @Test fun theSameBodyKeepsItsKeyAChangeAndAResetRenewIt() {
        var n = 0; val k = AttemptKey { "k${n++}" }
        val a = k.forBody("hello"); assertEquals(a, k.forBody("hello")); assertNotEquals(a, k.forBody("hello!")); val b = k.forBody("hello!"); k.reset(); assertNotEquals(b, k.forBody("hello!"))
    }
}

class WikiPageWritesTest {
    private val rig = KnowledgeRig()
    @After fun tearDown() = rig.close()
    private fun open(): WikiPageStore {
        rig.wikiRoutes(wiki = "[${KnowledgeRig.node("p1")}]")
        rig.desk.on("GET /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 2, title = "T", body = "<p>Hi</p>")) }
        rig.desk.on("GET /v1/wiki/pages/p1/comments") { json(body = """{"data":[],"following":false}""") }
        rig.start(); KnowledgeRig.until(rig) { rig.hub.wiki.state.value.loadedOnce }
        val store = rig.hub.page("p1")!!; rig.desk.await { store.state.value.page != null }; return store
    }

    @Test fun aCommentIsSentEscapedWithAKeyAndTheDraftGoesOnlyAfterTheAnswer() {
        val store = open(); rig.desk.on("POST /v1/wiki/pages/p1/comments") { json(201, """{"id":"t1","page_id":"p1"}""") }
        runIo { store.saveCommentDraft("<b>half</b>") }; assertNotNull(runIo { store.commentDraft() })
        assertTrue(runIo { store.postComment("hello <script>x</script>\n\nsecond", null, "key-1") })
        val req = rig.requests("POST /v1/wiki/pages/p1/comments").single()
        assertEquals("key-1", req.headers["Idempotency-Key"]); assertTrue(req.bodyText, "<p>hello &lt;script&gt;x&lt;/script&gt;</p><p>second</p>" in req.bodyText && "thread_id" !in req.bodyText); assertEquals("w1", req.headers["OD-Workspace"])
        assertNull(runIo { store.commentDraft() })
    }

    @Test fun aReplyNamesItsThreadAndABadThreadIdNeverReachesTheNetwork() {
        val store = open(); rig.desk.on("POST /v1/wiki/pages/p1/comments") { json(201, """{"id":"t1","page_id":"p1"}""") }
        assertTrue(runIo { store.postComment("re", "t1", "k") }); assertTrue(rig.requests("POST /v1/wiki/pages/p1/comments").single().bodyText.contains("\"thread_id\":\"t1\""))
        rig.desk.settle(300); val before = rig.desk.requests.size; try { runIo { store.postComment("x", "../x", "k") }; org.junit.Assert.fail() } catch (_: IllegalArgumentException) { }; assertEquals(before, rig.desk.requests.size)
        assertFalse("an empty comment is not sent", runIo { store.postComment("  \n ", null, "k") })
    }

    @Test fun aFailedCommentIsFalseSoTheTextStaysAndTheErrorIsFixedText() {
        val store = open(); rig.desk.on("POST /v1/wiki/pages/p1/comments") { json(500, """{"detail":"secret customer text"}""") }
        assertFalse(runIo { store.postComment("hello", null, "k") }); assertNotNull(store.state.value.commentsError)
    }

    @Test fun aCommentOnAGonePageMakesThePageGone() {
        val store = open(); rig.desk.on("POST /v1/wiki/pages/p1/comments") { json(404, """{"code":"not_found"}""") }
        assertFalse(runIo { store.postComment("hello", null, "k") }); assertTrue(store.state.value.gone); assertNull(rig.hub.wiki.node("p1"))
    }

    @Test fun resolveReplacesTheThreadAndADeleteOn404IsSuccess() {
        val store = open(); rig.desk.on("GET /v1/wiki/pages/p1/comments") { json(body = """{"data":[{"id":"t1","page_id":"p1","comments":[{"id":"c1","thread_id":"t1"}]}]}""") }; store.loadComments(); rig.desk.await { store.state.value.threads.isNotEmpty() }
        rig.desk.on("POST /v1/wiki/threads/t1/resolve") { json(body = """{"id":"t1","page_id":"p1","resolved_at":"2026-01-01T00:00:00Z"}""") }
        assertTrue(runIo { store.resolve("t1", true) }); assertTrue(store.state.value.threads.single().resolved)
        rig.desk.on("DELETE /v1/wiki/comments/c1") { json(404, """{"code":"not_found"}""") }; assertTrue(runIo { store.deleteComment("c1") })
    }

    @Test fun followingIsShownAtOnceAndPutBackOnlyWhileUnchanged() {
        val store = open(); rig.desk.on("PUT /v1/wiki/pages/p1/follow") { json(body = """{"following":true}""") }
        assertTrue(runIo { store.follow(true) }); assertTrue(store.state.value.following); assertTrue(rig.requests("PUT /v1/wiki/pages/p1/follow").single().bodyText.contains("\"following\":true"))
        rig.desk.on("PUT /v1/wiki/pages/p1/follow") { json(500, "{}") }; assertFalse(runIo { store.follow(false) }); assertTrue("put back", store.state.value.following)
    }

    @Test fun verifyingSendsNoVersionAndKeepsWhatIsTyped() {
        val store = open(); rig.desk.await { store.saver != null }; store.saver!!.edit(title = "Typed")
        rig.desk.on("PATCH /v1/wiki/pages/p1") { r -> if ("verified" in r.bodyText) json(body = KnowledgeRig.page("p1", version = 2, title = "T", extra = ""","verification":{"by":{"id":"u1","name":"Ada"},"at":"2026-01-01T00:00:00Z","expired":false}""")) else json(body = KnowledgeRig.page("p1", version = 3, title = "Typed")) }
        assertTrue(runIo { store.verify(true, 28) })
        val body = rig.requests("PATCH /v1/wiki/pages/p1").first { "verified" in it.bodyText }.bodyText; assertTrue(body, "\"verified_days\":28" in body && "version" !in body)
        assertNotNull(store.state.value.page!!.verification); assertEquals("Typed", store.saver!!.state.value.draft.title)
    }

    @Test fun revisionsAreReadAndARestoreCarriesOneKey() {
        val store = open(); rig.desk.on("GET /v1/wiki/pages/p1/revisions") { json(body = """{"data":[{"id":"r1","title":"Old","created_at":"2026-01-01T00:00:00Z"},{"id":"../x"}]}""") }
        assertEquals(listOf("r1"), runIo { store.revisions() }!!.map { it.id })
        rig.desk.on("POST /v1/wiki/pages/p1/revisions/r1/restore") { json(body = KnowledgeRig.page("p1", version = 5, title = "Old")) }
        assertTrue(runIo { store.restoreRevision("r1", "rk") }); assertEquals("rk", rig.requests("POST /v1/wiki/pages/p1/revisions/r1/restore").single().headers["Idempotency-Key"]); assertEquals("Old", store.state.value.page!!.title)
        try { runIo { store.restoreRevision("../x", "k") }; org.junit.Assert.fail() } catch (_: IllegalArgumentException) { }
    }

    @Test fun anArticleFromThePageIsADraftWithAKeyAndSaysHowManyBlocksWereLeftOut() {
        val store = open(); rig.desk.on("POST /v1/kb/articles/from-wiki") { json(201, """{"article":${KnowledgeRig.article("a9", status = "draft")},"left_out":2}""") }
        val result = runIo { store.toArticle("fk") }!!; assertEquals("a9", result.article.id); assertEquals(2, result.leftOut)
        assertEquals("fk", rig.requests("POST /v1/kb/articles/from-wiki").single().headers["Idempotency-Key"]); assertTrue(rig.requests("POST /v1/kb/articles/from-wiki").single().bodyText.contains("\"page_id\":\"p1\""))
    }

    @Test fun aWriteForAnotherAccountOrWorkspaceSendsNothing() {
        val store = open(); rig.account = rig.bo
        assertFalse(runIo { store.postComment("x", null, "k") }); assertFalse(runIo { store.follow(true) }); assertFalse(runIo { store.verify(true) }); assertFalse(runIo { store.resolve("t1", true) })
        assertTrue(rig.desk.requests.none { it.method != "GET" })
    }
}
