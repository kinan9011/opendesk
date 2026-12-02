package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeHubTest {
    private val rig = KnowledgeRig()
    @After fun tearDown() = rig.close()

    private fun routes() {
        rig.kbRoutes(articles = "[${KnowledgeRig.article("a1")}]"); rig.wikiRoutes(wiki = "[${KnowledgeRig.node("w1")}]")
        rig.desk.on("GET /v1/changelog/entries") { json(body = """{"data":[]}""") }; rig.desk.on("GET /v1/changelog/categories") { json(body = """{"data":[]}""") }
        rig.desk.on("GET /v1/reports/overview") { json(body = "{}") }; rig.desk.on("GET /v1/reports/agents") { json(body = "{}") }
    }

    @Test fun aWorkspaceThatIsNotAMembershipIsRefusedAndNothingIsRequested() {
        routes()
        assertFalse(rig.start(ws = "w9", memberships = setOf("w1"))); assertFalse(rig.start(ws = "../x", memberships = setOf("../x")))
        rig.desk.settle(150); assertTrue(rig.desk.requests.isEmpty()); assertNull(rig.hub.workspaceId)
    }

    @Test fun nothingOfWorkspaceAAppearsAfterSwitchingToB() {
        routes(); rig.start(); KnowledgeRig.until(rig) { rig.hub.kb.state.value.loadedOnce && rig.hub.wiki.state.value.loadedOnce }
        assertEquals(1, rig.hub.kb.state.value.articles.size)
        val open = rig.hub.article("a1")!!
        rig.kbRoutes(articles = "[]"); rig.wikiRoutes(wiki = "[]")
        rig.start(ws = "w2")
        assertTrue("reset first, so nothing of A is visible while B loads", rig.hub.kb.state.value.articles.isEmpty() || rig.hub.kb.state.value.articles.none { it.id == "a1" })
        KnowledgeRig.until(rig) { rig.hub.kb.state.value.loadedOnce }
        assertTrue(rig.hub.wiki.state.value.nodes.isEmpty()); assertEquals("w2", rig.hub.workspaceId)
        assertTrue("the open record store of A is gone", rig.hub.article("a1") !== open)
        assertTrue(rig.requests("GET /v1/kb/articles").last().headers["OD-Workspace"] == "w2")
    }

    @Test fun aSecondStartForTheSameKeyKeepsWhatIsLoaded() {
        routes(); rig.start(); KnowledgeRig.until(rig) { rig.hub.kb.state.value.loadedOnce }; val n = rig.requests("GET /v1/kb/articles").size
        rig.start(); rig.desk.settle(150); assertEquals(n, rig.requests("GET /v1/kb/articles").size)
    }

    @Test fun anotherAccountIsAFreshStartToo() {
        routes(); rig.start(); KnowledgeRig.until(rig) { rig.hub.kb.state.value.loadedOnce }
        assertTrue(rig.hub.ensure(rig.desk.client, rig.bo, "w1", setOf("w1"), true) { emptySet() }); rig.desk.await { rig.requests("GET /v1/kb/articles").size >= 2 }
    }

    @Test fun eventsOfAnotherWorkspaceAreDropped() {
        routes(); rig.start(); KnowledgeRig.until(rig) { rig.hub.wiki.state.value.loadedOnce }
        rig.hub.handle(RealtimeUpdate.Event(ApiJson.decodeFromString(de.swovo.opendesk.core.model.Envelope.serializer(), """{"id":"e","workspace_id":"w2","type":"wiki_page.deleted","data":{"wiki_page_id":"w1","wiki_page_ids":["w1"]}}""")))
        rig.desk.settle(120); assertNotNull(rig.hub.wiki.node("w1"))
        rig.hub.handle(Desk.event("wiki_page.deleted", """{"wiki_page_id":"w1","wiki_page_ids":["w1"]}""")); rig.desk.await { rig.hub.wiki.node("w1") == null }
    }

    @Test fun resetForgetsEverythingAndStopsRequests() {
        routes(); rig.start(); KnowledgeRig.until(rig) { rig.hub.kb.state.value.loadedOnce }
        rig.hub.reset()
        assertTrue(rig.hub.kb.state.value.articles.isEmpty()); assertNull(rig.hub.article("a1")); assertNull(rig.hub.page("w1")); assertTrue(rig.hub.flushJobs().isEmpty())
        val n = rig.desk.requests.size; rig.hub.handle(RealtimeUpdate.Resync); rig.desk.settle(150); assertEquals(n, rig.desk.requests.size)
    }

    @Test fun dropWorkspaceScopedSealsWhatWasTypedUnderItsAccountThenForgets() {
        routes(); rig.start(); KnowledgeRig.until(rig) { rig.hub.kb.state.value.loadedOnce }
        val form = rig.hub.article("new")!!; form.typed("""{"t":"half written"}""")
        rig.workspace = "w2"
        rig.hub.dropWorkspaceScoped(); rig.desk.settle(300)
        assertEquals("""{"t":"half written"}""", runIo { rig.drafts.load(rig.ada, KnowledgeRecordStore.draftId("new", "w1"), DraftKind.KbArticle) }?.text); assertNull(rig.hub.article("new"))
    }

    @Test fun anEventForAnOpenArticleReplacesItAndADeleteMakesItGone() {
        routes(); rig.desk.on("GET /v1/kb/articles/a1") { json(body = KnowledgeRig.article("a1")) }
        rig.start(); KnowledgeRig.until(rig) { rig.hub.kb.state.value.loadedOnce }
        val store = rig.hub.article("a1")!!; rig.desk.await { store.state.value.record != null }
        rig.hub.handle(Desk.event("kb_article.updated", """{"article":${KnowledgeRig.article("a1", title = "Edited")}}""")); rig.desk.await { store.state.value.record?.title == "Edited" }
        rig.hub.handle(Desk.event("kb_article.deleted", """{"article_id":"a1"}""")); rig.desk.await { store.state.value.gone }
    }

    @Test fun anOpenPageFollowsItsEventsAndGoesWhenDeleted() {
        routes(); rig.desk.on("GET /v1/wiki/pages/w1") { json(body = KnowledgeRig.page("w1")) }; rig.desk.on("GET /v1/wiki/pages/w1/comments") { json(body = """{"data":[],"following":true}""") }
        rig.start(); KnowledgeRig.until(rig) { rig.hub.wiki.state.value.loadedOnce }
        val store = rig.hub.page("w1")!!; rig.desk.await { store.state.value.page != null }; store.loadComments(); rig.desk.await { store.state.value.following }
        rig.hub.handle(Desk.event("wiki_page.deleted", """{"wiki_page_id":"w1","wiki_page_ids":["w1"]}""")); rig.desk.await { store.state.value.gone }
        assertNull(store.state.value.page)
    }

    @Test fun aGonePageKeepsNothingButAMemoryCopyOfTheTyping() {
        routes(); rig.desk.on("GET /v1/wiki/pages/w1") { json(body = KnowledgeRig.page("w1", title = "Old", body = "<p>Hi</p>")) }; rig.desk.on("GET /v1/wiki/pages/w1/comments") { json(404, """{"code":"not_found"}""") }
        rig.start(); KnowledgeRig.until(rig) { rig.hub.wiki.state.value.loadedOnce }
        val store = rig.hub.page("w1")!!; rig.desk.await { store.saver != null }
        store.saver!!.edit(title = "My unsent title"); store.loadComments(); rig.desk.await { store.state.value.gone }
        assertEquals("My unsent title", store.state.value.typedCopy!!.lines().first()); assertNull(store.state.value.page); assertTrue(store.state.value.threads.isEmpty())
        rig.desk.await { runIo { rig.drafts.load(rig.ada, "w1", DraftKind.WikiPage) } == null && rig.hub.wiki.node("w1") == null }
        store.clearTypedCopy(); assertNull(store.state.value.typedCopy)
    }

    @Test fun commentsLoadAndTheFollowingFlagComesWithThem() {
        routes(); rig.desk.on("GET /v1/wiki/pages/w1") { json(body = KnowledgeRig.page("w1")) }
        rig.desk.on("GET /v1/wiki/pages/w1/comments") { json(body = """{"data":[{"id":"t1","page_id":"w1","comments":[{"id":"c1","thread_id":"t1","body_html":"<p>x</p>"}]}],"following":true}""") }
        rig.start(); KnowledgeRig.until(rig) { rig.hub.wiki.state.value.loadedOnce }
        val store = rig.hub.page("w1")!!; store.loadComments(); rig.desk.await { store.state.value.threads.isNotEmpty() }
        assertTrue(store.state.value.following); assertEquals("c1", store.state.value.threads.single().comments.single().id)
        assertTrue(rig.requests("GET /v1/wiki/pages/w1/comments").all { it.headers["OD-Workspace"] == "w1" })
    }

    // Repair round 1

    private fun openForEdit(): WikiPageStore {
        routes(); rig.desk.on("GET /v1/wiki/pages/w1") { json(body = KnowledgeRig.page("w1", title = "Old", body = "<p>Hi</p>")) }; rig.desk.on("GET /v1/wiki/pages/w1/comments") { json(body = """{"data":[],"following":false}""") }
        rig.start(); KnowledgeRig.until(rig) { rig.hub.wiki.state.value.loadedOnce }
        val store = rig.hub.page("w1")!!; rig.desk.await { store.saver != null }; return store
    }

    @Test fun aPageThatTurnedGoneSealsNothingEvenWhenTheScreenIsLeftAfterwards() {
        val store = openForEdit(); store.saver!!.edit(title = "My unsent title")
        rig.desk.on("GET /v1/wiki/pages/w1/comments") { json(404, """{"code":"not_found"}""") }; store.loadComments(); rig.desk.await { store.state.value.gone }
        runIo { store.flushForLeave() }; rig.hub.closePage("w1", store); runIo { rig.hub.flushJobs().forEach { it() } }; rig.desk.settle(1200)
        assertEquals("a gone page's saver never sends again", 0, rig.desk.requests("PATCH /v1/wiki/pages/w1").size)
        assertNull("nothing of a page that may no longer be seen is kept sealed", runIo { rig.drafts.load(rig.ada, "w1", DraftKind.WikiPage) }); assertNull("the saver is dropped", store.saver)
        assertEquals("My unsent title", store.state.value.typedCopy!!.lines().first())
    }

    @Test fun a404OnTheAutosaveRemovesThePageFromTheTreeAndCaches() {
        val store = openForEdit(); rig.desk.on("PATCH /v1/wiki/pages/w1") { json(404, """{"code":"not_found"}""") }
        store.saver!!.edit(title = "New"); rig.desk.await { store.state.value.gone && rig.hub.wiki.node("w1") == null }
        assertNull(rig.hub.wiki.node("w1")); assertNull(store.state.value.page); assertEquals("New", store.state.value.typedCopy!!.lines().first())
        rig.desk.await { runIo { rig.drafts.load(rig.ada, "w1", DraftKind.WikiPage) } == null }
    }

    @Test fun aRestoredEventBringsAnOpenGonePageBackAndOnlyThatPage() {
        val store = openForEdit(); rig.desk.on("GET /v1/wiki/pages/w1/comments") { json(404, """{"code":"not_found"}""") }; store.loadComments(); rig.desk.await { store.state.value.gone }
        rig.desk.on("GET /v1/wiki/pages/w1/comments") { json(body = """{"data":[],"following":false}""") }
        rig.hub.handle(Desk.event("wiki_page.restored", """{"wiki_page_ids":["other"]}""")); rig.desk.settle(300); assertTrue("another page's restore changes nothing", store.state.value.gone)
        rig.hub.handle(Desk.event("wiki_page.restored", """{"wiki_page":{"id":"w1"},"wiki_page_ids":["w1"]}""")); rig.desk.await { !store.state.value.gone && store.state.value.page != null }
    }

    @Test fun aTypedCommentIsSealedAfterThePauseClearedWhenEmptiedAndFlushedOnLeave() {
        val store = openForEdit()
        store.typedComment("half a comment"); runIo { store.flushForLeave() }
        assertEquals("a comment typed just before leaving is not lost", "half a comment", runIo { store.commentDraft() })
        store.typedComment(""); rig.desk.await { runIo { store.commentDraft() } == null }
        store.typedComment("again"); rig.desk.await(3000) { runIo { store.commentDraft() } == "again" }
    }
}
