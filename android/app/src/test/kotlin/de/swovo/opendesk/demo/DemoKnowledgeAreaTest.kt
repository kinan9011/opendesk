package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.ChangelogCategory
import de.swovo.opendesk.core.model.ChangelogEntry
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbCollection
import de.swovo.opendesk.core.model.KbStatus
import de.swovo.opendesk.core.model.KbArticleInput
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.ReportAgents
import de.swovo.opendesk.core.model.ReportOnlineTime
import de.swovo.opendesk.core.model.ReportOverview
import de.swovo.opendesk.core.model.WikiComments
import de.swovo.opendesk.core.model.WikiNode
import de.swovo.opendesk.core.model.WikiPage
import de.swovo.opendesk.core.model.WikiTrashedPage
import de.swovo.opendesk.core.net.ApiJson
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The help center, wiki and reports of the demo behave like the server's (internal/helpdesk/kb, wiki, tickets/reports*.go). Every route is served (strict). */
class DemoKnowledgeAreaTest {
    private val rig = DemoRig(DemoBackend.create(strict = true))
    private fun get(path: String) = rig.raw("GET", path).use { it.body.string() }
    private fun articles(q: String = "") = ApiJson.decodeFromString(Page.serializer(KbArticle.serializer()), get("kb/articles$q")).data
    private fun code(r: okhttp3.Response) = r.use { it.code }

    @Test fun articlesAreFilteredByCollectionStatusAndSearch() {
        assertTrue(articles("?collection_id=kbc-2").all { it.collectionId == "kbc-2" })
        assertTrue(articles("?status=draft").all { it.status == KbStatus.Draft } && articles("?status=draft").isNotEmpty())
        assertEquals(listOf("kba-9"), articles("?collection_id=none").map { it.id })
        assertEquals(listOf("Where to find your invoices"), articles("?q=invoices").map { it.title })
    }

    @Test fun collectionsCountTheirArticlesAndADeletedCollectionLeavesItsArticlesWithoutOne() {
        val before = ApiJson.decodeFromString(Page.serializer(KbCollection.serializer()), get("kb/collections")).data
        assertEquals(articles("?collection_id=kbc-1").size, before.first { it.id == "kbc-1" }.articleCount)
        assertEquals(204, code(rig.raw("DELETE", "kb/collections/kbc-1")))
        assertTrue(articles().filter { it.id in listOf("kba-1", "kba-2", "kba-3") }.all { it.collectionId == null })
        assertEquals(404, code(rig.raw("DELETE", "kb/collections/kbc-1")))
    }

    @Test fun aNewArticleIsADraftByDefaultWithAnAddressMadeFromItsTitleAndNeedsATitle() {
        val body = KbArticleInput("Hello world", null, "", null, "<p>x</p>", KbStatus.Draft, false).json().toString()
        val made = rig.raw("POST", "kb/articles", body).use { ApiJson.decodeFromString(KbArticle.serializer(), it.body.string()) }
        assertEquals(KbStatus.Draft, made.status)
        assertEquals("hello-world", made.slug)
        assertNull(made.publishedAt)
        assertEquals(422, code(rig.raw("POST", "kb/articles", """{"title":"  "}""")))
        assertEquals("a missing status is a draft like the server's default", KbStatus.Draft, rig.raw("POST", "kb/articles", """{"title":"No status"}""").use { ApiJson.decodeFromString(KbArticle.serializer(), it.body.string()) }.status)
    }

    @Test fun aSlugMustBeWellFormedAndUniqueAndPublishingDatesTheArticle() {
        assertEquals(422, code(rig.raw("POST", "kb/articles", """{"title":"A","slug":"Not Valid"}""")))
        assertEquals(409, code(rig.raw("POST", "kb/articles", """{"title":"Again","slug":"invite-your-team"}""")))
        val published = rig.raw("PATCH", "kb/articles/kba-8", """{"status":"published"}""").use { ApiJson.decodeFromString(KbArticle.serializer(), it.body.string()) }
        assertEquals(KbStatus.Published, published.status)
        assertTrue(published.publishedAt != null)
    }

    @Test fun anUpdateSendsOnlyWhatChangedAndAnEmptyCollectionTakesTheArticleOut() {
        rig.raw("PATCH", "kb/articles/kba-1", """{"collection_id":""}""").close()
        val a = ApiJson.decodeFromString(KbArticle.serializer(), get("kb/articles/kba-1"))
        assertNull(a.collectionId)
        assertEquals("Invite your team", a.title)
        assertEquals(204, code(rig.raw("DELETE", "kb/articles/kba-1")))
        assertEquals(404, code(rig.raw("GET", "kb/articles/kba-1")))
    }

    @Test fun theChangelogListsNewestFirstWithCategoriesAndAnEntryNeedsATitle() {
        val rows = ApiJson.decodeFromString(Page.serializer(ChangelogEntry.serializer()), get("changelog/entries")).data
        assertEquals(rows.map { it.sortDate }.sortedDescending(), rows.map { it.sortDate })
        val cats = ApiJson.decodeFromString(Page.serializer(ChangelogCategory.serializer()), get("changelog/categories")).data
        assertEquals(2, cats.first { it.name == "Improved" }.count)
        assertEquals(422, code(rig.raw("POST", "changelog/entries", """{"title":""}""")))
        val made = rig.raw("POST", "changelog/entries", """{"title":"New thing","categories":["New"],"status":"published"}""").use { ApiJson.decodeFromString(ChangelogEntry.serializer(), it.body.string()) }
        assertEquals(KbStatus.Published, made.status)
        assertEquals(204, code(rig.raw("DELETE", "changelog/entries/${made.id}")))
    }

    // Wiki.
    private fun nodes(area: String) = ApiJson.decodeFromString(Page.serializer(WikiNode.serializer()), get("wiki/pages?area=$area")).data
    private fun page(id: String) = ApiJson.decodeFromString(WikiPage.serializer(), get("wiki/pages/$id"))

    @Test fun theTreesAreTheirAreasAndAPageKnowsItsPathAndChildren() {
        assertTrue(nodes("wiki").none { it.area.wire == "pages" } && nodes("pages").map { it.id }.toSet() == setOf("pg-1", "pg-2"))
        val p = page("wp-2")
        assertEquals(listOf("wp-1"), p.breadcrumbs.map { it.id })
        assertEquals(listOf("wp-2", "wp-3", "wp-4"), page("wp-1").children.map { it.id })
    }

    @Test fun anEditNeedsTheVersionItStartedFromAndAStaleOneChangesNothing() {
        val v = page("wp-3").version
        rig.raw("PATCH", "wiki/pages/wp-3", """{"version":$v,"title":"Tone"}""").use { assertEquals(200, it.code) }
        assertEquals(v + 1, page("wp-3").version)
        rig.raw("PATCH", "wiki/pages/wp-3", """{"version":$v,"title":"Stale"}""").use {
            assertEquals(409, it.code)
            assertEquals("page_changed", ApiJson.parseToJsonElement(it.body.string()).jsonObject["code"]!!.jsonPrimitive.content)
        }
        assertEquals("Tone", page("wp-3").title)
    }

    @Test fun trashRestoreAndDeleteFollowTheServersRules() {
        assertEquals(200, code(rig.raw("POST", "wiki/pages/wp-5/trash")))
        assertTrue(nodes("wiki").none { it.id in listOf("wp-5", "wp-6", "wp-7") })
        val trash = ApiJson.decodeFromString(Page.serializer(WikiTrashedPage.serializer()), get("wiki/trash?area=wiki")).data
        assertTrue(trash.any { it.id == "wp-5" } && trash.none { it.id == "wp-6" })
        assertEquals(422, code(rig.raw("PATCH", "wiki/pages/wp-5", """{"title":"x"}""")))
        assertEquals(200, code(rig.raw("POST", "wiki/pages/wp-5/restore")))
        assertTrue(nodes("wiki").any { it.id == "wp-6" })
        assertEquals("a live page cannot be deleted for good", 422, code(rig.raw("DELETE", "wiki/pages/wp-5")))
        rig.raw("POST", "wiki/pages/wp-5/trash").close()
        assertEquals(204, code(rig.raw("DELETE", "wiki/pages/wp-5")))
        assertEquals(404, code(rig.raw("GET", "wiki/pages/wp-5")))
    }

    @Test fun aPageCannotMoveIntoItsOwnSubtreeAndANewPageTakesItsParentsArea() {
        assertEquals(422, code(rig.raw("POST", "wiki/pages/wp-1/move", """{"parent_id":"wp-2","position":0}""")))
        val made = rig.raw("POST", "wiki/pages", """{"title":"Child","parent_id":"pg-1"}""").use { ApiJson.decodeFromString(WikiPage.serializer(), it.body.string()) }
        assertEquals("pages", made.area.wire)
        assertEquals("Untitled", rig.raw("POST", "wiki/pages", "{}").use { ApiJson.decodeFromString(WikiPage.serializer(), it.body.string()) }.title)
    }

    @Test fun favoritesAreSetWholeAndOnlyLivePagesStay() {
        rig.raw("PUT", "wiki/favorites", """{"page_ids":["wp-3","wp-10","nope"]}""").use { assertEquals(listOf("wp-3"), ApiJson.decodeFromString(Page.serializer(WikiNode.serializer()), it.body.string()).data.map { n -> n.id }) }
        assertEquals(422, code(rig.raw("PUT", "wiki/favorites", "{}")))
    }

    @Test fun commentsOpenAThreadAnswerItResolveItAndGoWithTheirLastComment() {
        val t = rig.raw("POST", "wiki/pages/wp-3/comments", """{"body_html":"<p>Hi</p>"}""").use { ApiJson.parseToJsonElement(it.body.string()).jsonObject["id"]!!.jsonPrimitive.content }
        rig.raw("POST", "wiki/pages/wp-3/comments", """{"body_html":"<p>Reply</p>","thread_id":"$t"}""").close()
        assertEquals(2, ApiJson.decodeFromString(WikiComments.serializer(), get("wiki/pages/wp-3/comments")).data.single().comments.size)
        rig.raw("POST", "wiki/threads/$t/resolve", """{"resolved":true}""").close()
        assertTrue(ApiJson.decodeFromString(WikiComments.serializer(), get("wiki/pages/wp-3/comments")).data.single().resolved)
        assertEquals(422, code(rig.raw("POST", "wiki/pages/wp-3/comments", """{"body_html":"<p> </p>"}""")))
        val all = ApiJson.decodeFromString(WikiComments.serializer(), get("wiki/pages/wp-3/comments")).data.single().comments.map { it.id }
        all.forEach { rig.raw("DELETE", "wiki/comments/$it").close() }
        assertTrue(ApiJson.decodeFromString(WikiComments.serializer(), get("wiki/pages/wp-3/comments")).data.isEmpty())
    }

    @Test fun searchFindsByTitleWithinAnAreaAndAPageMakesAHelpCenterDraft() {
        assertTrue(get("wiki/search?q=outage&area=wiki").contains("Outage checklist"))
        assertFalse(get("wiki/search?q=outage&area=pages").contains("Outage checklist"))
        val made = rig.raw("POST", "kb/articles/from-wiki", """{"page_id":"wp-4"}""").use { ApiJson.decodeFromString(de.swovo.opendesk.core.model.KbFromWiki.serializer(), it.body.string()).article }
        assertEquals(KbStatus.Draft, made.status)
        assertEquals("Escalation rules", made.title)
    }

    // Reports.
    @Test fun theOverviewIsTheSameForTheSameDatesAndSumsItsDays() {
        val a = ApiJson.decodeFromString(ReportOverview.serializer(), get("reports/overview?from=2026-06-01&to=2026-06-14"))
        val b = ApiJson.decodeFromString(ReportOverview.serializer(), get("reports/overview?from=2026-06-01&to=2026-06-14"))
        assertEquals(a, b)
        assertEquals(14, a.byDay.size)
        assertEquals(a.created, a.byDay.sumOf { it.created })
        assertEquals(a.created, a.byChannel.values.sum())
        assertTrue(ApiJson.decodeFromString(ReportOverview.serializer(), get("reports/overview?from=2026-06-01&to=2026-06-14&team_id=team-billing")).created < a.created)
    }

    @Test fun anInvalidPeriodIsRefusedWithACode() {
        rig.raw("GET", "reports/overview?from=2026-06-14&to=2026-06-01").use { assertEquals(422, it.code) }
        rig.raw("GET", "reports/overview?from=x&to=y").use { assertEquals(422, it.code) }
    }

    @Test fun anAgentSeesOnlyTheirOwnRowAndTheirOwnOnlineTime() {
        val r = ApiJson.decodeFromString(ReportAgents.serializer(), get("reports/agents?from=2026-06-01&to=2026-06-14"))
        assertEquals(listOf(DemoSeed.USER_ID), r.data.map { it.user.id })
        assertEquals(ReportOnlineTime.Own, r.onlineTime)
    }

    // Requests the app builds, as the demo takes them.
    @Test fun theAppsOwnRequestBodiesAreWhatTheDemoAcceptsAndAreGolden() {
        val create = KbArticleInput("Golden", null, "Short", "kbc-1", "<p>x</p>", KbStatus.Published, false).json().toString()
        assertEquals("""{"title":"Golden","excerpt":"Short","collection_id":"kbc-1","body_html":"<p>x</p>","status":"published"}""", create)
        val made = rig.raw("POST", "kb/articles", create).use { ApiJson.decodeFromString(KbArticle.serializer(), it.body.string()) }
        assertEquals("kbc-1", made.collectionId); assertEquals(KbStatus.Published, made.status)
        val update = KbArticleInput("Golden 2", "golden-2", "Short", null, null, KbStatus.Published, true).json().toString()
        assertEquals("""{"title":"Golden 2","slug":"golden-2","excerpt":"Short","collection_id":"","status":"published"}""", update)
        rig.raw("PATCH", "kb/articles/${made.id}", update).use { assertNull(ApiJson.decodeFromString(KbArticle.serializer(), it.body.string()).collectionId) }
        val entry = de.swovo.opendesk.core.model.ChangelogEntryInput("Entry", null, "<p>b</p>", listOf("New"), KbStatus.Draft).json().toString()
        assertEquals("""{"title":"Entry","categories":["New"],"status":"draft","body_html":"<p>b</p>"}""", entry)
        assertEquals(201, code(rig.raw("POST", "changelog/entries", entry)))
        val wiki = de.swovo.opendesk.core.model.WikiPagePatch(1, "Hand book", null, null).json().toString()
        assertEquals("""{"version":1,"title":"Hand book"}""", wiki)
        assertEquals(200, code(rig.raw("PATCH", "wiki/pages/wp-1", wiki)))
    }

    @Test fun aMissingKeyBecomesTheServersDefaultOnEveryCreateRoute() {
        val page = rig.raw("POST", "wiki/pages", "{}").use { ApiJson.decodeFromString(WikiPage.serializer(), it.body.string()) }
        assertEquals("Untitled", page.title); assertEquals(1, page.version); assertEquals("wiki", page.area.wire); assertNull(page.parentId)
        assertEquals(KbStatus.Draft, rig.raw("POST", "changelog/entries", """{"title":"x"}""").use { ApiJson.decodeFromString(ChangelogEntry.serializer(), it.body.string()) }.status)
        assertEquals(emptyList<String>(), rig.raw("POST", "changelog/entries", """{"title":"y"}""").use { ApiJson.decodeFromString(ChangelogEntry.serializer(), it.body.string()) }.categories)
        assertNull(rig.raw("POST", "kb/articles", """{"title":"z"}""").use { ApiJson.decodeFromString(KbArticle.serializer(), it.body.string()) }.collectionId)
        assertEquals("", rig.raw("POST", "kb/collections", """{"name":"Docs"}""").use { ApiJson.decodeFromString(KbCollection.serializer(), it.body.string()) }.description)
    }
}
