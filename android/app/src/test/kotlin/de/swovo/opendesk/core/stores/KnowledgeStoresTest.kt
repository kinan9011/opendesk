package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.KbStatusFilter
import de.swovo.opendesk.core.model.ReportRange
import de.swovo.opendesk.core.model.ReportTeamFilter
import de.swovo.opendesk.core.model.ChangelogFilter
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class KbStoreTest {
    private val rig = KnowledgeRig()
    @After fun tearDown() = rig.close()
    private val kb get() = rig.hub.kb
    private fun ready() { rig.start(); KnowledgeRig.until(rig) { kb.state.value.loadedOnce } }

    @Test fun filtersAreTheServersQuery() {
        rig.kbRoutes(articles = "[${KnowledgeRig.article("a1")}]", collections = """[{"id":"c2","name":"B","position":1},{"id":"c1","name":"A","position":0}]""")
        ready()
        assertEquals(listOf("c1", "c2"), kb.state.value.collections.map { it.id }); assertEquals("a1", kb.state.value.articles.single().id)
        kb.setCollection("c1"); kb.setStatus(KbStatusFilter.Draft); kb.setSearch("  refund ")
        rig.desk.await { rig.requests("GET /v1/kb/articles").any { it.url.queryParameter("q") == "refund" && it.url.queryParameter("status") == "draft" && it.url.queryParameter("collection_id") == "c1" } }
        assertTrue(rig.requests("GET /v1/kb/articles").all { it.headers["OD-Workspace"] == "w1" })
    }

    @Test fun aBadCollectionIdIsNeverASendableFilter() {
        rig.kbRoutes(); ready(); kb.setCollection("../x"); rig.desk.settle(); assertNull(kb.state.value.collectionId)
    }

    @Test fun pagesAppendDeduplicatedAndAPageInFlightDuringAReloadDoesNotBlockLaterLoadMore() {
        var second = false
        rig.desk.on("GET /v1/kb/collections") { json(body = """{"data":[]}""") }
        rig.desk.on("GET /v1/brands") { json(body = """{"data":[]}""") }
        rig.desk.on("GET /v1/kb/articles") { r ->
            if (r.url.queryParameter("cursor") != null) { second = true; Thread.sleep(300); json(body = """{"data":[${KnowledgeRig.article("a1")},${KnowledgeRig.article("a2")}],"next_cursor":null}""") }
            else json(body = """{"data":[${KnowledgeRig.article("a1")}],"next_cursor":"c1"}""")
        }
        ready()
        val more = kotlin.concurrent.thread { runIo { kb.loadMore() } }
        rig.desk.await { second && kb.state.value.loadingMore }
        runIo { kb.refresh() }
        more.join()
        assertFalse("released whatever generation it ended in", kb.state.value.loadingMore)
        assertEquals(listOf("a1"), kb.state.value.articles.map { it.id })
        runIo { kb.loadMore() }
        assertEquals("deduplicated", listOf("a1", "a2"), kb.state.value.articles.map { it.id })
        assertFalse("a page that arrived releases the flag too", kb.state.value.loadingMore)
    }

    @Test fun resyncDropsRowsThatNoLongerQualify() {
        var list = "[${KnowledgeRig.article("a1")},${KnowledgeRig.article("a2")}]"
        rig.desk.on("GET /v1/kb/collections") { json(body = """{"data":[]}""") }; rig.desk.on("GET /v1/brands") { json(body = """{"data":[]}""") }
        rig.desk.on("GET /v1/kb/articles") { json(body = """{"data":$list,"next_cursor":null}""") }
        ready(); assertEquals(2, kb.state.value.articles.size)
        list = "[${KnowledgeRig.article("a2")}]"
        rig.hub.handle(RealtimeUpdate.Resync)
        rig.desk.await { kb.state.value.articles.map { it.id } == listOf("a2") }
    }

    @Test fun a404OnAnArticleRemovesItFromTheListAndOpenStore() {
        rig.kbRoutes(articles = "[${KnowledgeRig.article("a1")}]")
        rig.desk.on("GET /v1/kb/articles/a1") { json(404, """{"code":"not_found"}""") }
        ready()
        val store = rig.hub.article("a1")!!
        rig.desk.await { store.state.value.gone && kb.state.value.articles.isEmpty() }
        assertNull(store.state.value.record)
    }

    @Test fun anArticleCreatedByAnotherPersonAppearsSortedWithoutAReload() {
        rig.kbRoutes(articles = "[${KnowledgeRig.article("a1", updated = "2026-01-01T10:00:00Z")}]"); ready()
        rig.hub.handle(Desk.event("kb_article.created", """{"article":${KnowledgeRig.article("a2", updated = "2026-02-01T10:00:00Z")}}"""))
        rig.desk.await { kb.state.value.articles.map { it.id } == listOf("a2", "a1") }
    }

    @Test fun anArticleThatNowMatchesTheFilterIsInsertedAndOneThatDoesNotIsNot() {
        rig.kbRoutes(articles = "[]"); ready(); kb.setStatus(KbStatusFilter.Draft); rig.desk.settle(200)
        rig.hub.handle(Desk.event("kb_article.updated", """{"article":${KnowledgeRig.article("a2", status = "draft")}}"""))
        rig.hub.handle(Desk.event("kb_article.updated", """{"article":${KnowledgeRig.article("a3", status = "published")}}"""))
        rig.desk.await { kb.state.value.articles.map { it.id } == listOf("a2") }; rig.desk.settle(300); assertEquals(listOf("a2"), kb.state.value.articles.map { it.id })
    }

    @Test fun withMorePagesToComeAnEventAsksForAReloadInsteadOfGuessingThePlace() {
        var lists = 0
        rig.desk.on("GET /v1/kb/collections") { json(body = """{"data":[]}""") }; rig.desk.on("GET /v1/brands") { json(body = """{"data":[]}""")}
        rig.desk.on("GET /v1/kb/articles") { lists++; json(body = """{"data":[${KnowledgeRig.article("a1")}],"next_cursor":"c1"}""") }
        ready(); val before = lists
        rig.hub.handle(Desk.event("kb_article.created", """{"article":${KnowledgeRig.article("a2")}}""")); rig.desk.await { lists > before }
    }

    @Test fun aStaleLoadMoreNeverReleasesTheFlagOfANewerOne() {
        var cursorCalls = 0
        rig.desk.on("GET /v1/kb/collections") { json(body = """{"data":[]}""") }; rig.desk.on("GET /v1/brands") { json(body = """{"data":[]}""") }
        rig.desk.on("GET /v1/kb/articles") { r ->
            if (r.url.queryParameter("cursor") == null) json(body = """{"data":[${KnowledgeRig.article("a1")}],"next_cursor":"c1"}""")
            else { val n = ++cursorCalls; Thread.sleep(if (n == 1) 500 else 1500); json(body = """{"data":[${KnowledgeRig.article("a$n" + "x")}],"next_cursor":"c1"}""") }
        }
        ready()
        val first = kotlin.concurrent.thread { runIo { kb.loadMore() } }; rig.desk.await { kb.state.value.loadingMore }
        runIo { kb.refresh() }; assertFalse(kb.state.value.loadingMore)
        val second = kotlin.concurrent.thread { runIo { kb.loadMore() } }; rig.desk.await { cursorCalls == 2 }
        first.join(); assertTrue("the first call ending does not release the second one's flag", kb.state.value.loadingMore)
        second.join(); assertFalse(kb.state.value.loadingMore)
    }

    /** The list forgets an article before the article reads as gone: the moment a watcher sees it gone, the list is already without it. */
    @Test fun anArticleReadsAsGoneOnlyAfterTheListForgotIt() {
        rig.kbRoutes(articles = "[${KnowledgeRig.article("a1")}]")
        rig.desk.on("GET /v1/kb/articles/a1") { json(404, """{"code":"not_found"}""") }
        ready()
        val store = rig.hub.article("a1")!!
        val listWhenGone = java.util.concurrent.atomic.AtomicReference<List<String>?>(null)
        val watcher = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { store.state.collect { if (it.gone) { listWhenGone.compareAndSet(null, kb.state.value.articles.map { a -> a.id }); } } }
        rig.desk.await { store.state.value.gone && listWhenGone.get() != null }
        watcher.cancel()
        assertEquals("the list had already forgotten it when the article read as gone", emptyList<String>(), listWhenGone.get())
    }

    @Test fun a403OnAnArticleIsGoneToo() {
        rig.kbRoutes(articles = "[${KnowledgeRig.article("a1")}]"); rig.desk.on("GET /v1/kb/articles/a1") { json(403, """{"code":"forbidden"}""") }
        ready(); val store = rig.hub.article("a1")!!; rig.desk.await { store.state.value.gone && kb.state.value.articles.isEmpty() }
    }

    @Test fun aSecondEventDoesNotDropAKind() {
        var articleLists = 0; var collectionLists = 0
        rig.desk.on("GET /v1/kb/collections") { collectionLists++; Thread.sleep(150); json(body = """{"data":[]}""") }
        rig.desk.on("GET /v1/brands") { json(body = """{"data":[]}""") }
        rig.desk.on("GET /v1/kb/articles") { articleLists++; json(body = """{"data":[],"next_cursor":null}""") }
        ready()
        val a0 = articleLists; val c0 = collectionLists
        rig.hub.handle(Desk.event("kb_collection.updated", """{"collection_id":"c1"}"""))
        rig.desk.await { collectionLists > c0 }
        rig.hub.handle(RealtimeUpdate.Resync)
        rig.desk.await { articleLists > a0 }
    }

    @Test fun anEventOfAnotherWorkspaceIsDropped() {
        rig.kbRoutes(articles = "[${KnowledgeRig.article("a1")}]"); ready()
        rig.hub.handle(RealtimeUpdate.Event(de.swovo.opendesk.core.net.ApiJson.decodeFromString(de.swovo.opendesk.core.model.Envelope.serializer(), """{"id":"e","workspace_id":"w2","type":"kb_article.deleted","data":{"article_id":"a1"}}""")))
        rig.desk.settle(); assertEquals(1, kb.state.value.articles.size)
        rig.hub.handle(Desk.event("kb_article.deleted", """{"article_id":"a1"}"""))
        rig.desk.await { kb.state.value.articles.isEmpty() }
    }

    @Test fun theHelpCentreAddressIsHttpsAndTheDefaultBrandsOnly() {
        rig.kbRoutes(articles = "[${KnowledgeRig.article("a1")}]")
        rig.desk.on("GET /v1/brands") { json(body = """{"data":[{"id":"b1","is_default":true,"help_center":{"enabled":true,"url":"https://help.example.com"}}]}""") }
        ready(); rig.desk.await { kb.state.value.helpCenter != null }
        assertEquals("https://help.example.com/a/s-a1", kb.publicUrl(kb.state.value.articles.single()).toString())
        assertNull("a draft has no public page", kb.publicUrl(kb.state.value.articles.single().copy(status = de.swovo.opendesk.core.model.KbStatus.Draft)))
        assertNull("a slug that is not one", kb.publicUrl(kb.state.value.articles.single().copy(slug = "../x")))
    }
}

class ChangelogStoreTest {
    private val rig = KnowledgeRig()
    @After fun tearDown() = rig.close()
    private val log get() = rig.hub.changelog
    private fun entry(id: String, status: String = "published", at: String? = "2026-01-01T00:00:00Z", cats: String = "[]") = """{"id":"$id","title":"T$id","status":"$status","categories":$cats,"updated_at":"2026-01-01T00:00:00Z"${if (at != null) ""","published_at":"$at"""" else ""}}"""

    @Test fun entriesLoadNewestFirstWithCategoriesAndFilters() {
        rig.desk.on("GET /v1/changelog/entries") { json(body = """{"data":[${entry("e1", at = "2026-01-01T00:00:00Z", cats = """["Fixes"]""")},${entry("e2", at = "2026-03-01T00:00:00Z")},${entry("e3", "draft", null)}],"next_cursor":null}""") }
        rig.desk.on("GET /v1/changelog/categories") { json(body = """{"data":[{"name":"Fixes","count":1},{"name":"","count":0}]}""") }
        rig.start(); KnowledgeRig.until(rig) { log.state.value.loadedOnce }
        val now = java.time.Instant.parse("2026-02-01T00:00:00Z").toEpochMilli()
        assertEquals(listOf("e2", "e1", "e3").sorted(), log.state.value.entries.map { it.id }.sorted()); assertEquals("e2", log.state.value.entries.first().id)
        assertEquals(listOf("Fixes"), log.state.value.categories.map { it.name })
        log.setFilter(ChangelogFilter.Scheduled); assertEquals(listOf("e2"), log.state.value.list(now).map { it.id })
        log.setFilter(ChangelogFilter.Draft); assertEquals(listOf("e3"), log.state.value.list(now).map { it.id })
        log.setFilter(ChangelogFilter.All); log.setCategory("fixes"); assertEquals(listOf("e1"), log.state.value.list(now).map { it.id })
    }

    @Test fun resyncReplacesTheEntriesAndA404OnAnEntryRemovesIt() {
        var list = "[${entry("e1")},${entry("e2")}]"
        rig.desk.on("GET /v1/changelog/entries") { json(body = """{"data":$list}""") }; rig.desk.on("GET /v1/changelog/categories") { json(body = """{"data":[]}""") }
        rig.desk.on("GET /v1/changelog/entries/e1") { json(404, """{"code":"not_found"}""") }
        rig.start(); KnowledgeRig.until(rig) { log.state.value.entries.size == 2 }
        val store = rig.hub.entry("e1")!!; rig.desk.await { store.state.value.gone && log.state.value.entries.map { it.id } == listOf("e2") }
        assertEquals(listOf("e2"), log.state.value.entries.map { it.id })
        list = "[]"; rig.hub.handle(RealtimeUpdate.Resync); rig.desk.await { log.state.value.entries.isEmpty() }
    }

    @Test fun searchIsTheServersAndTheTextIsNeverKept() {
        rig.desk.on("GET /v1/changelog/entries") { r -> json(body = if (r.url.queryParameter("q") == "x") """{"data":[${entry("e9")}]}""" else """{"data":[]}""") }
        rig.desk.on("GET /v1/changelog/categories") { json(body = """{"data":[]}""") }
        rig.start(); KnowledgeRig.until(rig) { log.state.value.loadedOnce }
        log.setSearch("x"); rig.desk.await { log.state.value.matches?.map { it.id } == listOf("e9") }
        log.setSearch(""); assertNull(log.state.value.matches)
    }
}

class ReportsStoreTest {
    private val rig = KnowledgeRig()
    @After fun tearDown() = rig.close()
    private val rep get() = rig.hub.reports
    private val overview = """{"created":10,"solved":7,"open_now":4,"first_response_p50_minutes":12.5,"csat_count":0,"sla_breached":0,"by_day":[],"by_channel":{}}"""

    private fun routes() {
        rig.desk.on("GET /v1/reports/overview") { json(body = overview) }
        rig.desk.on("GET /v1/reports/agents") { json(body = """{"data":[],"online_time":"all"}""") }
    }

    @Test fun figuresAreTheApiValuesAndEveryRequestCarriesTheOpenWorkspace() {
        routes(); rig.desk.client.setWorkspace("w9")
        rig.start(); KnowledgeRig.until(rig) { rep.state.value.overview != null && rep.state.value.agents != null }
        assertEquals(10, rep.state.value.overview!!.created); assertEquals(12.5, rep.state.value.overview!!.firstResponseP50!!, 0.0)
        val all = rig.requests("GET /v1/reports/overview") + rig.requests("GET /v1/reports/agents")
        assertTrue(all.isNotEmpty() && all.all { it.headers["OD-Workspace"] == "w1" })
        assertEquals("the period before is asked with its own range", 2, rig.requests("GET /v1/reports/overview").map { it.url.queryParameter("from") }.toSet().size)
    }

    @Test fun reportsNeverReadTheTicketList() { routes(); rig.start(); KnowledgeRig.until(rig) { rep.state.value.overview != null }; assertTrue(rig.desk.requests.none { it.url.encodedPath.startsWith("/v1/tickets") }) }

    @Test fun aTeamFilterThatIsNotLoadedIsNeverSent() {
        routes(); rig.start(teams = setOf("t1")); KnowledgeRig.until(rig) { rep.state.value.overview != null }
        assertFalse(rep.setTeam(ReportTeamFilter.Team("t9"))); assertFalse(rep.setTeam(ReportTeamFilter.Team("../x")))
        assertTrue(rep.setTeam(ReportTeamFilter.Team("t1")))
        rig.desk.await { rig.requests("GET /v1/reports/overview").any { it.url.queryParameter("team_id") == "t1" } }
        assertTrue(rig.desk.requests.none { it.url.queryParameter("team_id") == "t9" })
        assertTrue(rep.setTeam(ReportTeamFilter.None)); rig.desk.await { rig.requests("GET /v1/reports/overview").any { it.url.queryParameter("team_id") == "none" } }
    }

    @Test fun a404OnTheTeamFilterReloadsWithoutIt() {
        rig.desk.on("GET /v1/reports/overview") { r -> if (r.url.queryParameter("team_id") == "t1") json(404, """{"code":"not_found"}""") else json(body = overview) }
        rig.desk.on("GET /v1/reports/agents") { json(body = """{"data":[]}""") }
        rig.start(teams = setOf("t1")); KnowledgeRig.until(rig) { rep.state.value.overview != null }
        rep.setTeam(ReportTeamFilter.Team("t1")); rig.desk.await { rep.state.value.team == ReportTeamFilter.All && rep.state.value.overview != null && !rep.state.value.loading }
        assertNull(rep.state.value.error)
    }

    @Test fun anOlderRangeAnswerNeverLandsAfterANewerOne() {
        rig.desk.on("GET /v1/reports/overview") { r -> if (r.url.queryParameter("from") == "2026-03-01") { Thread.sleep(400); json(body = overview.replace("\"created\":10", "\"created\":1")) } else json(body = overview) }
        rig.desk.on("GET /v1/reports/agents") { json(body = """{"data":[]}""") }
        rig.start(); KnowledgeRig.until(rig) { rep.state.value.overview != null }
        rep.setRange(ReportRange.custom(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 7)))
        rep.setRange(ReportRange.custom(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 7)))
        rig.desk.settle(900); assertEquals(10, rep.state.value.overview!!.created)
    }

    @Test fun aRangeOrTeamChangeClearsTheOldFiguresAtOnce() {
        rig.desk.on("GET /v1/reports/overview") { r -> if (r.url.queryParameter("from") == "2026-04-01") { Thread.sleep(600); json(body = overview.replace("\"created\":10", "\"created\":2")) } else json(body = overview) }
        rig.desk.on("GET /v1/reports/agents") { json(body = """{"data":[{"user":{"id":"u1","name":"A"}}],"online_time":"all"}""") }
        rig.start(teams = setOf("t1")); KnowledgeRig.until(rig) { rep.state.value.overview != null && rep.state.value.agents != null && rep.state.value.previous != null }
        rep.setRange(ReportRange.custom(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 7)))
        assertNull(rep.state.value.overview); assertNull(rep.state.value.previous); assertNull(rep.state.value.agents); assertTrue(rep.state.value.loading)
        rig.desk.await { rep.state.value.overview?.created == 2 }
        rep.setTeam(ReportTeamFilter.Team("t1")); assertNull("the team change clears too", rep.state.value.overview)
    }

    @Test fun aFailedRequestShowsTheErrorAndNeverTheOldNumbers() {
        rig.desk.on("GET /v1/reports/overview") { r -> if (r.url.queryParameter("from") == "2026-04-01") json(500, "{}") else json(body = overview) }; rig.desk.on("GET /v1/reports/agents") { json(body = """{"data":[]}""") }
        rig.start(); KnowledgeRig.until(rig) { rep.state.value.overview != null }
        rep.setRange(ReportRange.custom(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 7)))
        rig.desk.await { rep.state.value.error != null && !rep.state.value.loading }; assertNull(rep.state.value.overview)
    }

    @Test fun theFiguresAndThePeriodBeforeAreMarkedWithTheRangeTheyBelongTo() {
        routes(); rig.start(); KnowledgeRig.until(rig) { rep.state.value.overview != null && rep.state.value.previous != null }
        val s = rep.state.value; assertEquals(ReportKey(s.range, s.team), s.overviewFor); assertEquals(ReportKey(s.range.previous, s.team), s.previousFor)
    }

    @Test fun anOlderServerWithoutTheAgentsReportIsSaidNotFailed() {
        rig.desk.on("GET /v1/reports/overview") { json(body = overview) }; rig.desk.on("GET /v1/reports/agents") { json(404, """{"code":"not_found"}""") }
        rig.start(); rig.desk.await { rep.state.value.agentsUnavailable }; assertNull(rep.state.value.error)
    }
}
