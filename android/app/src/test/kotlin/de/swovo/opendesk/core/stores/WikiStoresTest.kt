package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.WikiArea
import de.swovo.opendesk.core.model.WikiNode
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class WikiTreeTest {
    private fun n(id: String, parent: String? = null, pos: Int = 0, creator: String? = null, kind: String = "page", priv: Boolean = false, team: String? = null, area: WikiArea = WikiArea.Wiki, template: Boolean = false) =
        WikiNode(id, parent, "T$id", position = pos, createdById = creator, kind = kind, isPrivate = priv, teamId = team, area = area, template = template)

    private val tree = listOf(n("a"), n("b", pos = 1), n("a1", "a"), n("a2", "a", 1), n("a11", "a1"), n("tpl", template = true, pos = 2), n("db", kind = "database", pos = 3), n("row", "db"))

    @Test fun outlineFollowsTheExpandedSetAndHidesTemplatesAndDatabaseRows() {
        assertEquals(listOf("a", "b", "db"), WikiTree.outline(tree, emptySet()).map { it.node.id })
        assertEquals(listOf("a", "a1", "a2", "b", "db"), WikiTree.outline(tree, setOf("a")).map { it.node.id })
        assertEquals(listOf("a", "a1", "a11", "a2", "b", "db"), WikiTree.outline(tree, emptySet(), all = true).map { it.node.id })
        assertEquals(listOf(0, 1, 2), WikiTree.outline(tree, emptySet(), all = true).take(3).map { it.level })
    }

    @Test fun ancestorsAndDescendantsAreCycleSafe() {
        val cyc = listOf(n("x", "y"), n("y", "x"))
        assertEquals(listOf("y"), WikiTree.ancestors(cyc, "x").map { it.id }); assertEquals(listOf("y"), WikiTree.descendants(cyc, "x").map { it.id })
        assertEquals(listOf("a", "a1"), WikiTree.ancestors(tree, "a11").map { it.id }); assertEquals(setOf("a1", "a2", "a11"), WikiTree.descendants(tree, "a").map { it.id }.toSet())
    }

    @Test fun moveTargetsExcludeTheDescendantsAndRespectTheDepthLimit() {
        assertEquals(listOf("b", "db"), WikiTree.moveTargets(tree, "a").map { it.node.id })
        val deep = (1..9).map { n("d$it", if (it == 1) null else "d${it - 1}") } + n("s") + n("s1", "s") + n("s2", "s1")
        // s has height 3; under d9 (depth 9) it would reach depth 12.
        assertFalse("d9" in WikiTree.moveTargets(deep, "s").map { it.node.id }); assertTrue("d7" in WikiTree.moveTargets(deep, "s").map { it.node.id })
        assertEquals(3, WikiTree.height(deep, "s")); assertEquals(9, WikiTree.depth(deep, "d9"))
    }

    @Test fun deleteFollowsTheServersRule() {
        val t = listOf(n("p", creator = "me"), n("c", "p", creator = "me"), n("q", creator = "me"), n("k", "q", creator = "other"), n("o", creator = "other"))
        assertEquals(WikiDeleteRule.Yes, WikiTree.deleteRule(t, "p", Role.Agent, "me"))
        assertEquals(WikiDeleteRule.Subpages, WikiTree.deleteRule(t, "q", Role.Agent, "me")); assertNotNull(WikiDeleteRule.Subpages.reason)
        assertEquals(WikiDeleteRule.Page, WikiTree.deleteRule(t, "o", Role.Agent, "me"))
        assertEquals(WikiDeleteRule.Yes, WikiTree.deleteRule(t, "o", Role.Admin, "me")); assertEquals(WikiDeleteRule.No, WikiTree.deleteRule(t, "p", Role.Viewer, "me"))
        assertEquals(WikiDeleteRule.Page, WikiTree.purgeRule("other", Role.Agent, "me")); assertEquals(WikiDeleteRule.Yes, WikiTree.purgeRule("me", Role.Agent, "me"))
    }


    @Test fun sectionsAndTeamspaces() {
        val t = listOf(n("w"), n("p", priv = true), n("t1", team = "tm1", pos = 1), n("t2", team = "tm1", pos = 2), n("t3", team = "tm2", pos = 3), n("pg", area = WikiArea.Pages, team = "tm9"))
        assertEquals(listOf("w"), WikiTree.roots(t, de.swovo.opendesk.core.model.WikiSection.Workspace, WikiArea.Wiki).map { it.id })
        assertEquals(listOf("p"), WikiTree.roots(t, de.swovo.opendesk.core.model.WikiSection.Personal).map { it.id })
        assertEquals(listOf("tm1", "tm2"), WikiTree.teamspaces(t, WikiArea.Wiki)); assertEquals(listOf("tm9"), WikiTree.teamspaces(t, WikiArea.Pages))
    }

    @Test fun aMoveRenumbersTheOldAndNewSiblings() {
        val t = listOf(n("a"), n("b", pos = 1), n("c", pos = 2), n("k", "a"))
        val moved = WikiTree.applyMove(t, "b", "a", 1)
        assertEquals(listOf("a", "c"), WikiTree.children(moved, null).map { it.id }); assertEquals(listOf(0, 1), WikiTree.children(moved, null).map { it.position })
        assertEquals(listOf("k", "b"), WikiTree.children(moved, "a").map { it.id })
        val area = WikiTree.applyMove(listOf(n("a"), n("k", "a")), "a", null, 0, WikiArea.Pages)
        assertEquals(setOf(WikiArea.Pages), area.map { it.area }.toSet())
    }
}

class WikiStoreTest {
    private val rig = KnowledgeRig()
    @After fun tearDown() = rig.close()
    private val wiki get() = rig.hub.wiki
    private fun ready(pagesOn: Boolean = true) { rig.start(pagesOn = pagesOn); KnowledgeRig.until(rig) { wiki.state.value.loadedOnce } }
    private fun n(id: String, parent: String? = null, pos: Int = 0, area: String = "wiki", title: String = "Page $id") = KnowledgeRig.node(id, parent, pos, area, title)

    @Test fun bothTreesLoadAndAPageThatSaysNoAreaIsTheWikisNotPages() {
        rig.wikiRoutes(wiki = "[${n("w1")}]", pages = "[${n("w1")},${n("p1", area = "pages")}]", favorites = "[${n("w1")}]")
        ready()
        assertEquals(listOf("w1", "p1"), wiki.state.value.nodes.map { it.id }); assertEquals(WikiArea.Wiki, wiki.node("w1")!!.area); assertEquals(listOf("w1"), wiki.state.value.favorites)
    }

    @Test fun serverNodesWithAMalformedIdAreNeverInTheTree() {
        rig.wikiRoutes(wiki = "[${n("a")},${n("../x")},${n("b c")}]", favorites = "[${n("../x")}]"); ready()
        assertEquals(listOf("a"), wiki.state.value.nodes.map { it.id }); assertTrue(wiki.state.value.favorites.isEmpty())
    }

    @Test fun pagesOffReadsOnlyTheWikisTree() {
        rig.wikiRoutes(wiki = "[${n("w1")}]", pages = "[${n("p1", area = "pages")}]"); ready(pagesOn = false)
        assertEquals(listOf("w1"), wiki.state.value.nodes.map { it.id }); assertTrue(rig.requests("GET /v1/wiki/pages").none { it.url.queryParameter("area") == "pages" })
    }

    @Test fun resyncReplacesTheTreeWholeAndEveryRequestCarriesTheWorkspace() {
        var list = "[${n("a")},${n("b")}]"
        rig.desk.on("GET /v1/wiki/pages") { r -> json(body = """{"data":${if (r.url.queryParameter("area") == "pages") "[]" else list}}""") }; rig.desk.on("GET /v1/wiki/favorites") { json(body = """{"data":[]}""") }
        ready(); list = "[${n("b")}]"; rig.hub.handle(RealtimeUpdate.Resync); rig.desk.await { wiki.state.value.nodes.map { it.id } == listOf("b") }
        assertTrue(rig.desk.requests.filter { it.url.encodedPath.startsWith("/v1/wiki") }.all { it.headers["OD-Workspace"] == "w1" })
    }

    @Test fun a404OnAPageRemovesItAndItsChildrenEverywhere() {
        rig.wikiRoutes(wiki = "[${n("a")},${n("a1", "a")},${n("b")}]", favorites = "[${n("a")}]")
        rig.desk.on("GET /v1/wiki/pages/a") { json(404, """{"code":"not_found"}""") }
        ready()
        val store = rig.hub.page("a")!!
        rig.desk.await { wiki.state.value.nodes.map { it.id } == listOf("b") && wiki.state.value.favorites.isEmpty() && store.state.value.gone }
        assertNull(store.state.value.page)
    }

    /** The tree forgets a page before the page reads as gone: whoever sees the page gone sees a tree without it (no window where the two disagree). */
    @Test fun aPageReadsAsGoneOnlyAfterTheTreeForgotIt() {
        rig.wikiRoutes(wiki = "[${n("a")},${n("a1", "a")},${n("b")}]", favorites = "[${n("a")}]"); ready()
        val store = rig.hub.page("a")!!
        var goneWhenTheTreeForgot: Boolean? = null; var nodesThen: List<String>? = null; var favsThen: List<String>? = null
        val hook = wiki.onGone
        wiki.onGone = { ids -> if (goneWhenTheTreeForgot == null) { goneWhenTheTreeForgot = store.state.value.gone; nodesThen = wiki.state.value.nodes.map { it.id }; favsThen = wiki.state.value.favorites }; hook(ids) }
        store.markGone()
        assertEquals("the tree already lacked the page", listOf("b"), nodesThen); assertEquals(emptyList<String>(), favsThen)
        assertEquals("the page was not yet gone when the tree forgot it", false, goneWhenTheTreeForgot)
        assertTrue(store.state.value.gone)
    }

    @Test fun goneCalledTwiceKeepsTheTypedCopyOnce() {
        rig.wikiRoutes(wiki = "[${n("a")},${n("a1", "a")}]"); ready()
        val store = rig.hub.page("a")!!
        store.markGone(); store.markGone()
        assertTrue(store.state.value.gone); assertEquals(listOf<String>(), wiki.state.value.nodes.map { it.id })
    }

    @Test fun aDeletedEventRemovesThePageAndItsSubpages() {
        rig.wikiRoutes(wiki = "[${n("a")},${n("a1", "a")},${n("b")}]"); ready()
        rig.hub.handle(Desk.event("wiki_page.deleted", """{"wiki_page_id":"a","wiki_page_ids":["a","a1"]}"""))
        rig.desk.await { wiki.state.value.nodes.map { it.id } == listOf("b") }
    }

    @Test fun aSecondEventDoesNotDropAKind() {
        val lists = AtomicInteger(); var favs = "[]"
        rig.desk.on("GET /v1/wiki/pages") { lists.incrementAndGet(); Thread.sleep(150); json(body = """{"data":[]}""") }; rig.desk.on("GET /v1/wiki/favorites") { json(body = """{"data":$favs}""") }
        ready(); val l0 = lists.get()
        rig.hub.handle(Desk.event("wiki_page.moved", """{"wiki_page":${n("a")}}""")); rig.desk.await { lists.get() > l0 }
        rig.hub.handle(Desk.event("wiki_page.restored", """{"wiki_page":${n("a")}}""")); rig.desk.await { lists.get() > l0 + 2 }
    }

    @Test fun commentChangesAreCountedPerPageForTheOpenPage() {
        rig.wikiRoutes(); ready(); rig.hub.handle(Desk.event("wiki_comment.changed", """{"page_id":"p1","thread_id":"t1"}"""))
        rig.desk.await { wiki.state.value.commentChanges["p1"] == 1 }
    }

    @Test fun favoriteRollbackRestoresOnlyWhileUnchanged() {
        rig.wikiRoutes(wiki = "[${n("a")},${n("b")}]", favorites = "[${n("a")}]")
        rig.desk.on("PUT /v1/wiki/favorites") { json(422, """{"code":"nope"}""") }
        ready()
        assertFalse(runIo { wiki.setFavorite("b", true) }); assertEquals(listOf("a"), wiki.state.value.favorites)
        assertEquals("a refused change says why", true, wiki.state.value.message != null)
    }

    @Test fun aFavoritesPutThatMentionsAGonePageReloads() {
        var gets = 0
        rig.desk.on("GET /v1/wiki/pages") { gets++; json(body = """{"data":[${n("a")}]}""") }; rig.desk.on("GET /v1/wiki/favorites") { json(body = """{"data":[]}""") }
        rig.desk.on("PUT /v1/wiki/favorites") { json(404, """{"code":"not_found"}""") }
        ready(); val before = gets
        runIo { wiki.setFavorite("a", true) }; rig.desk.await { gets > before }
        assertTrue("the list was not dropped id by id", wiki.state.value.nodes.any { it.id == "a" })
    }

    @Test fun moveRollbackRestoresOnlyTheMovedPagesAndOnlyWhileUnchanged() {
        rig.wikiRoutes(wiki = "[${n("a")},${n("b", pos = 1)},${n("c", pos = 2)}]")
        rig.desk.on("POST /v1/wiki/pages/b/move") { Thread.sleep(200); json(422, """{"code":"page_cycle"}""") }
        ready()
        val t = kotlin.concurrent.thread { runIo { wiki.move("b", "a") } }
        rig.desk.await { wiki.node("b")?.parentId == "a" }
        // An event changes a page the move did not touch while the request is out.
        rig.hub.handle(Desk.event("wiki_page.updated", """{"wiki_page":${n("c", pos = 5, title = "Renamed")}}"""))
        t.join()
        assertNull(wiki.node("b")!!.parentId); assertEquals("Renamed", wiki.node("c")!!.title)
    }

    @Test fun aMoveSendsTheParentAndTheLastPosition() {
        rig.wikiRoutes(wiki = "[${n("a")},${n("b", pos = 1)},${n("k", "a")}]")
        rig.desk.on("POST /v1/wiki/pages/b/move") { json(body = KnowledgeRig.page("b", parent = "a")) }
        ready(); assertTrue(runIo { wiki.move("b", "a") })
        val body = rig.requests("POST /v1/wiki/pages/b/move").single().bodyText
        assertTrue(body, "\"parent_id\":\"a\"" in body && "\"position\":1" in body)
    }

    // Trash and Undo

    private fun trashRig(extra: () -> Unit = {}) { rig.wikiRoutes(wiki = "[${n("p1")},${n("c1", "p1")},${n("p2", pos = 1)},${n("r")}]"); extra(); ready() }

    @Test fun aFailedTrashLeavesThePage() {
        trashRig { rig.desk.on("POST /v1/wiki/pages/p1/trash") { json(500, """{"code":"boom"}""") } }
        val result = runIo { wiki.trash("p1") }
        assertTrue(result is TrashResult.Failed); assertNotNull(wiki.node("p1")); assertNotNull(wiki.node("c1")); assertNull(wiki.state.value.undo)
        val denied = rig.desk.on("POST /v1/wiki/pages/p2/trash") { json(403, """{"code":"forbidden"}""") }
        assertTrue(runIo { wiki.trash("p2") } is TrashResult.Failed); assertNotNull(wiki.node("p2"))
    }

    @Test fun trashSendsOneKeyPerActionAndARetryOfTheSameActionReusesIt() {
        var first = true
        trashRig { rig.desk.on("POST /v1/wiki/pages/p1/trash") { if (first) { first = false; json(500, "{}") } else json(body = KnowledgeRig.page("p1")) }; rig.desk.on("POST /v1/wiki/pages/p2/trash") { json(body = KnowledgeRig.page("p2")) } }
        runIo { wiki.trash("p1") }; runIo { wiki.trash("p1") }; runIo { wiki.trash("p2") }
        val keys = rig.requests("POST /v1/wiki/pages/p1/trash").map { it.headers["Idempotency-Key"] }
        assertEquals(2, keys.size); assertNotNull(keys[0]); assertEquals(keys[0], keys[1])
        assertNotEquals("another action has its own key", keys[0], rig.requests("POST /v1/wiki/pages/p2/trash").single().headers["Idempotency-Key"])
    }

    @Test fun aKeyOfAnAttemptThatFailedExpiresSoALaterNewActionGetsANewOne() {
        var clock = 1_000_000L; var n = 0
        val store = WikiStore(rig.desk.scope, newKey = { "k${n++}" }, now = { clock })
        rig.wikiRoutes(wiki = "[${n("p1")}]"); rig.desk.on("POST /v1/wiki/pages/p1/trash") { json(500, "{}") }
        store.start(rig.desk.client, rig.bound(), true); rig.desk.await { store.state.value.loadedOnce }
        runIo { store.trash("p1") }; clock += 10_000; runIo { store.trash("p1") }; clock += 61_000; runIo { store.trash("p1") }
        val keys = rig.requests("POST /v1/wiki/pages/p1/trash").map { it.headers["Idempotency-Key"] }
        assertEquals("a retry inside the window reuses the key", keys[0], keys[1]); assertNotEquals("a later new action does not replay the old reply", keys[0], keys[2])
    }

    @Test fun aKeyIsDroppedWhenThePagesStateChanged() {
        trashRig { rig.desk.on("POST /v1/wiki/pages/p1/trash") { json(500, "{}") } }
        runIo { wiki.trash("p1") }; rig.hub.handle(Desk.event("wiki_page.restored", """{"wiki_page":{"id":"p1"},"wiki_page_ids":["p1"]}""")); rig.desk.settle(200); runIo { wiki.trash("p1") }
        val keys = rig.requests("POST /v1/wiki/pages/p1/trash").map { it.headers["Idempotency-Key"] }; assertNotEquals(keys[0], keys[1])
    }

    @Test fun aSuccessfulTrashResetsTheRestoreKeyAndTheOtherWayAround() {
        trashRig { rig.desk.on("POST /v1/wiki/pages/p1/trash") { json(body = KnowledgeRig.page("p1")) }; rig.desk.on("POST /v1/wiki/pages/p1/restore") { json(500, "{}") } }
        val token = (runIo { wiki.trash("p1") } as TrashResult.Done).token
        runIo { wiki.undo(token) }; rig.desk.on("POST /v1/wiki/pages/p1/restore") { json(body = KnowledgeRig.page("p1")) }; runIo { wiki.undo(token) }
        val keys = rig.requests("POST /v1/wiki/pages/p1/restore").map { it.headers["Idempotency-Key"] }; assertEquals("a retry of the same undo", keys[0], keys[1])
        rig.desk.on("POST /v1/wiki/pages/p1/trash") { json(body = KnowledgeRig.page("p1")) }; runIo { wiki.trash("p1") }; rig.desk.on("POST /v1/wiki/pages/p1/restore") { json(500, "{}") }; runIo { wiki.undo(token) }
        assertNotEquals("a restore after a new trash is a new action", keys[1], rig.requests("POST /v1/wiki/pages/p1/restore").last().headers["Idempotency-Key"])
    }

    @Test fun aTrashRemovesThePageItsSubpagesAndItsFavoriteAndOffersUndoForExactlyThatPage() {
        trashRig { rig.desk.on("POST /v1/wiki/pages/p1/trash") { json(body = KnowledgeRig.page("p1")) } }
        val result = runIo { wiki.trash("p1") } as TrashResult.Done
        assertEquals(listOf("p2", "r"), wiki.state.value.nodes.map { it.id }); assertEquals("p1", wiki.state.value.undo!!.pageId); assertEquals("p1", result.token.pageId)
        assertEquals("u1".let { rig.ada.id }, result.token.ownerId); assertEquals("w1", result.token.workspaceId)
    }

    @Test fun undoRestoresExactlyThePageThatWasTrashedAndNothingElse() {
        trashRig { rig.desk.on("POST /v1/wiki/pages/p1/trash") { json(body = KnowledgeRig.page("p1")) }; rig.desk.on("POST /v1/wiki/pages/p1/restore") { json(body = KnowledgeRig.page("p1", parent = "r")) } }
        val token = (runIo { wiki.trash("p1") } as TrashResult.Done).token
        assertEquals(UndoResult.Restored, runIo { wiki.undo(token) })
        assertEquals(1, rig.requests("POST /v1/wiki/pages/p1/restore").size)
        assertTrue(rig.desk.requests.filter { it.url.encodedPath.endsWith("/restore") }.all { it.url.encodedPath == "/v1/wiki/pages/p1/restore" })
        assertNull(wiki.state.value.undo); assertTrue("its parent opens so it is seen where it came back", "r" in wiki.state.value.expanded)
        assertNotNull(rig.requests("POST /v1/wiki/pages/p1/restore").single().headers["Idempotency-Key"])
    }

    @Test fun undoRestoresThePageItsPlaceAndItsSubpages() {
        var restored = false
        rig.desk.on("GET /v1/wiki/pages") { json(body = """{"data":[${if (restored) "${n("p1")},${n("c1", "p1")}," else ""}${n("r")}]}""") }; rig.desk.on("GET /v1/wiki/favorites") { json(body = """{"data":[]}""") }
        rig.desk.on("POST /v1/wiki/pages/p1/trash") { json(body = KnowledgeRig.page("p1")) }; rig.desk.on("POST /v1/wiki/pages/p1/restore") { restored = true; json(body = KnowledgeRig.page("p1", parent = "r")) }
        rig.start(); KnowledgeRig.until(rig) { wiki.state.value.loadedOnce }
        val token = (runIo { wiki.trash("p1") } as TrashResult.Done).token
        runIo { wiki.undo(token) }; rig.desk.await { wiki.state.value.nodes.map { it.id }.containsAll(listOf("p1", "c1")) }
    }

    @Test fun undoOfAnotherWorkspaceOrAnotherAccountIsDroppedAndSendsNothing() {
        trashRig()
        assertEquals(UndoResult.Dropped, runIo { wiki.undo(UndoToken("p1", WikiArea.Wiki, rig.ada.id, "w2")) })
        assertEquals(UndoResult.Dropped, runIo { wiki.undo(UndoToken("p1", WikiArea.Wiki, rig.bo.id, "w1")) })
        assertEquals(UndoResult.Dropped, runIo { wiki.undo(UndoToken("../x", WikiArea.Wiki, rig.ada.id, "w1")) })
        assertTrue(rig.desk.requests.none { it.url.encodedPath.endsWith("/restore") })
        rig.account = rig.bo; assertEquals("the account changed", UndoResult.Dropped, runIo { wiki.undo(UndoToken("p1", WikiArea.Wiki, rig.ada.id, "w1")) })
    }

    @Test fun aSecondTrashReplacesTheUndo() {
        trashRig { rig.desk.on("POST /v1/wiki/pages/p1/trash") { json(body = KnowledgeRig.page("p1")) }; rig.desk.on("POST /v1/wiki/pages/p2/trash") { json(body = KnowledgeRig.page("p2")) } }
        runIo { wiki.trash("p1") }; runIo { wiki.trash("p2") }; assertEquals("p2", wiki.state.value.undo!!.pageId)
    }

    @Test fun a404OnTrashIsGoneAndOffersNoUndo() {
        trashRig { rig.desk.on("POST /v1/wiki/pages/p1/trash") { json(404, """{"code":"not_found"}""") } }
        assertEquals(TrashResult.Gone, runIo { wiki.trash("p1") }); assertNull(wiki.node("p1")); assertNull(wiki.node("c1")); assertNull(wiki.state.value.undo)
    }

    @Test fun twoTapsTrashOnce() {
        lateinit var held: Desk.Hold
        trashRig { held = rig.desk.hold("POST /v1/wiki/pages/p1/trash") { json(body = KnowledgeRig.page("p1")) } }
        val results = java.util.concurrent.CopyOnWriteArrayList<TrashResult>()
        val a = kotlin.concurrent.thread { results += runIo { wiki.trash("p1") } }; held.awaitArrived(); val b = kotlin.concurrent.thread { results += runIo { wiki.trash("p1") } }
        b.join(); held.release(); a.join()
        assertEquals(1, rig.requests("POST /v1/wiki/pages/p1/trash").size); assertTrue(results.any { it is TrashResult.Ignored })
    }

    @Test fun undoWhenItIsAlreadyBackIsSuccessAndAParentInTheTrashIsSaid() {
        trashRig { rig.desk.on("POST /v1/wiki/pages/p1/trash") { json(body = KnowledgeRig.page("p1")) }; rig.desk.on("POST /v1/wiki/pages/p1/restore") { json(422, """{"code":"not_in_trash"}""") } }
        val token = (runIo { wiki.trash("p1") } as TrashResult.Done).token
        assertEquals(UndoResult.Restored, runIo { wiki.undo(token) })
        rig.desk.on("POST /v1/wiki/pages/p1/restore") { json(422, """{"code":"trashed_with_parent"}""") }
        assertEquals(UndoResult.NeedsParent, runIo { wiki.undo(token) })
    }

    @Test fun deleteForeverOn404IsSuccessAndRemovesThePage() {
        trashRig { rig.desk.on("DELETE /v1/wiki/pages/p2") { json(404, """{"code":"not_found"}""") }; rig.desk.on("DELETE /v1/wiki/pages/p1") { json(204, "") } }
        assertTrue(runIo { wiki.deleteForever("p2") }); assertNull(wiki.node("p2"))
        assertTrue(runIo { wiki.deleteForever("p1") }); assertNull(wiki.node("c1"))
        rig.desk.on("DELETE /v1/wiki/pages/r") { json(403, """{"code":"forbidden"}""") }; assertFalse(runIo { wiki.deleteForever("r") }); assertNotNull(wiki.node("r"))
    }

    @Test fun badIdsNeverReachTheNetwork() {
        trashRig(); val before = rig.desk.requests.size
        for (bad in listOf("../x", "a b", "a/b", "", "x".repeat(65), "%2e%2e")) {
            assertThrowsIllegal { runIo { wiki.trash(bad) } }; assertThrowsIllegal { runIo { wiki.deleteForever(bad) } }; assertThrowsIllegal { runIo { wiki.move(bad, null) } }; assertThrowsIllegal { runIo { wiki.setFavorite(bad, true) } }
            assertNull(rig.hub.runCatching { page(bad) }.getOrNull())
        }
        assertEquals(before, rig.desk.requests.size)
    }

    private fun assertThrowsIllegal(block: () -> Unit) { try { block(); org.junit.Assert.fail("expected a refusal") } catch (_: IllegalArgumentException) { } }
}
