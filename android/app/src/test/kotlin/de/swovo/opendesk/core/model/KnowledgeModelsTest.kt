package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.support.WikiEmoji
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class KbModelsTest {
    private fun <T> dec(s: kotlinx.serialization.KSerializer<T>, json: String) = ApiJson.decodeFromString(s, json)

    @Test fun anArticleDecodesLeniently() {
        val a = dec(KbArticle.serializer(), """{"id":"a1","title":"T","status":"weird","future":1}""")
        assertEquals(KbStatus.Draft, a.status); assertEquals("Untitled", dec(KbArticle.serializer(), """{"id":"a2"}""").displayTitle)
        assertEquals("", a.bodyHtml)
    }

    @Test fun anArticleInputSendsTheCollectionAsTheContractSays() {
        val create = KbArticleInput("T", null, "e", null, "<p>x</p>", KbStatus.Draft, isUpdate = false).json()
        assertEquals(JsonNull, create["collection_id"]); assertNull("no slug unless given", create["slug"])
        val update = KbArticleInput(" T ", "my-slug", "e", null, "<p>x</p>", KbStatus.Published, isUpdate = true).json()
        assertEquals(JsonPrimitive(""), update["collection_id"]); assertEquals(JsonPrimitive("T"), update["title"]); assertEquals(JsonPrimitive("published"), update["status"])
    }

    @Test fun slugsFollowTheWebsSlugify() {
        assertEquals("getting-started", KbSlug.make("Getting  Started!")); assertEquals("cafe-creme", KbSlug.make("Café Crème"))
        assertEquals(80, KbSlug.make("a".repeat(200)).length); assertEquals("", KbSlug.make("!!!"))
        assertTrue(KbSlug.ok("a-b-1")); assertFalse(KbSlug.ok("A-b")); assertFalse(KbSlug.ok("a--b")); assertFalse(KbSlug.ok("-a")); assertFalse(KbSlug.ok("a".repeat(81))); assertFalse(KbSlug.ok("../x")); assertFalse(KbSlug.ok(null))
    }

    @Test fun aChangelogEntryIsScheduledWhenPublishedWithAFutureDate() {
        val now = java.time.Instant.parse("2026-01-10T00:00:00Z").toEpochMilli()
        fun entry(status: KbStatus, at: String?) = ChangelogEntry("e", status = status, publishedAt = at)
        assertEquals(ChangelogState.Draft, entry(KbStatus.Draft, "2026-02-01T00:00:00Z").state(now))
        assertEquals(ChangelogState.Scheduled, entry(KbStatus.Published, "2026-02-01T00:00:00Z").state(now))
        assertEquals(ChangelogState.Published, entry(KbStatus.Published, "2026-01-01T00:00:00Z").state(now))
        assertEquals(ChangelogState.Published, entry(KbStatus.Published, null).state(now))
        assertTrue(ChangelogFilter.Scheduled.matches(entry(KbStatus.Published, "2026-02-01T00:00:00Z"), now)); assertFalse(ChangelogFilter.Published.matches(entry(KbStatus.Draft, null), now))
    }

    @Test fun categoriesFollowTheWebsRules() {
        assertEquals(listOf("A b") , ChangelogCategories.add("  A   b ", emptyList()).first)
        assertEquals(ChangelogCategories.Problem.Empty, ChangelogCategories.add("   ", emptyList()).second)
        assertEquals(ChangelogCategories.Problem.TooLong, ChangelogCategories.add("x".repeat(33), emptyList()).second)
        assertEquals(ChangelogCategories.Problem.Duplicate, ChangelogCategories.add("NEW", listOf("new")).second)
        assertEquals(ChangelogCategories.Problem.Full, ChangelogCategories.add("six", listOf("a", "b", "c", "d", "e")).second)
        assertEquals("a tone is stable", ChangelogCategories.toneIndex("Fixes", 10), ChangelogCategories.toneIndex("Fixes", 10))
    }

    @Test fun anEntryInputSendsTheDateOnlyWhenPatched() {
        assertNull(ChangelogEntryInput("T", null, "<p/>", listOf("a"), KbStatus.Draft).json()["published_at"])
        assertEquals(JsonNull, ChangelogEntryInput("T", null, "<p/>", emptyList(), KbStatus.Published, datePatched = true).json()["published_at"])
        assertEquals(JsonPrimitive("2026-01-01T00:00:00Z"), ChangelogEntryInput("T", null, "<p/>", emptyList(), KbStatus.Published, publishedAt = "2026-01-01T00:00:00Z", datePatched = true).json()["published_at"])
        assertNull(ChangelogEntryInput("T", null, "<p/>", emptyList(), KbStatus.Published, excerpt = null).json()["excerpt"])
    }

    @Test fun searchResultsOfAnOlderServerStillDecodeAndNewListsAreRead() {
        assertTrue(dec(SearchResults.serializer(), """{"tickets":[],"contacts":[]}""").articles.isEmpty())
        val r = dec(SearchResults.serializer(), """{"tickets":[],"contacts":[],"articles":[{"id":"a1","title":"T"}],"wiki_pages":[{"id":"p1","title":"P","snippet":"x","area":"pages"}]}""")
        assertEquals("a1", r.articles.single().id); assertEquals(WikiArea.Pages, r.wikiPages.single().area)
    }
}

class WikiModelsTest {
    private fun <T> dec(s: kotlinx.serialization.KSerializer<T>, json: String) = ApiJson.decodeFromString(s, json)

    @Test fun aNodeWithoutAnAreaIsTheWikis() {
        val n = dec(WikiNode.serializer(), """{"id":"p1","private":true,"team_id":"t1","kind":"database","verified":true,"extra":2}""")
        assertEquals(WikiArea.Wiki, n.area); assertTrue(n.isPrivate); assertTrue(n.isDatabase); assertEquals("Untitled", n.displayTitle)
        assertEquals(WikiArea.Pages, dec(WikiNode.serializer(), """{"id":"p","area":"pages"}""").area)
        assertEquals("an unknown area falls back to the wiki", WikiArea.Wiki, dec(WikiNode.serializer(), """{"id":"p","area":"zzz"}""").area)
    }

    @Test fun aPageCarriesItsLookVerificationAndRows() {
        val p = dec(WikiPage.serializer(), """{"id":"p1","title":"T","body_html":"<p>x</p>","version":3,"locked":true,"full_width":true,"font":"serif","aliases":["a"],
          "verification":{"by":{"id":"u1","name":"Ada"},"at":"2026-01-01T00:00:00Z","expired":false},"props":{"status":"s1"},
          "breadcrumbs":[{"id":"r","title":"Root"}],"children":[{"id":"c","title":"Kid","icon":"📄"}],"database":{"properties":[{"id":"title","name":"Name","type":"title"}],"views":[{"id":"v1","name":"All","type":"table"}]}}""")
        assertEquals(3, p.version); assertTrue(p.locked); assertTrue(p.node.verified); assertEquals("Root", p.breadcrumbs.single().displayTitle)
        assertEquals("s1", (p.props["status"] as JsonPrimitive).content); assertFalse(p.inTrash); assertEquals("title", p.database!!.property("title")!!.id)
        assertFalse(dec(WikiPage.serializer(), """{"id":"p","verification":{"expired":true}}""").node.verified)
        assertTrue(dec(WikiPage.serializer(), """{"id":"p","deleted_at":"2026-01-01T00:00:00Z"}""").inTrash)
    }

    @Test fun threadsRowsAndTrashDecode() {
        val c = dec(WikiComments.serializer(), """{"data":[{"id":"t1","page_id":"p1","quote":"q","inline":true,"resolved_at":"2026-01-01T00:00:00Z","comments":[{"id":"c1","thread_id":"t1","body_html":"<p>x</p>","mentions":["u1"],"reactions":[{"emoji":"👍","users":["u1"]}]}]}],"following":true}""")
        assertTrue(c.following); assertTrue(c.data.single().resolved); assertEquals(1, c.data.single().comments.single().reactions.size)
        val rows = dec(DbRows.serializer(), """{"data":[{"id":"r1","title":"Row","props":{"a":1}}],"templates":[{"id":"t"}]}""")
        assertEquals("Row", rows.data.single().displayTitle); assertEquals(1, rows.templates.size)
        val trashed = dec(WikiTrashedPage.serializer(), """{"id":"p","title":"","subpages":2,"purge_at":"2026-02-01T00:00:00Z","path":[{"id":"a","title":"A"}]}""")
        assertEquals(2, trashed.subpages); assertEquals("Untitled", trashed.displayTitle)
    }

    @Test fun aPatchCarriesOnlyWhatChangedWithItsVersion() {
        assertTrue(WikiPagePatch(4).isEmpty)
        val j = WikiPagePatch(4, title = "  A   B ", bodyHtml = "<p>x</p>").json()
        assertEquals(JsonPrimitive(4), j["version"]); assertEquals(JsonPrimitive("A B"), j["title"]); assertNull(j["icon"]); assertEquals(JsonPrimitive("<p>x</p>"), j["body_html"])
        assertEquals(200, WikiText.fold("x".repeat(300)).length)
    }

    @Test fun aNewPageCarriesItsSpaceOnlyAtTheTopLevel() {
        val top = WikiPageCreate("T", space = "team", teamId = "t1", area = WikiArea.Pages).json()
        assertEquals(JsonPrimitive("team"), top["space"]); assertEquals(JsonPrimitive("pages"), top["area"])
        val sub = WikiPageCreate("T", parentId = "p1", space = "team", teamId = "t1", area = WikiArea.Pages).json()
        assertNull(sub["space"]); assertNull(sub["team_id"]); assertNull(sub["area"]); assertEquals(JsonPrimitive("p1"), sub["parent_id"])
        assertEquals(JsonNull, WikiMove(null, 2).json()["parent_id"])
    }

    @Test fun aCanvasDecodes() {
        val c = dec(WikiCanvas.serializer(), """{"nodes":[{"id":"n1","type":"text","x":1.5,"y":2,"width":200,"height":100,"html":"<p>x</p>"},{"id":"n2","type":"page","page_id":"p1","x":0,"y":0,"width":20,"height":20}],"edges":[{"id":"e1","fromNode":"n1","toNode":"n2"}]}""")
        assertEquals(2, c.nodes.size); assertEquals("arrow", c.edges.single().toEnd); assertEquals("none", c.edges.single().fromEnd)
    }
}

class ReportsModelsTest {
    private fun <T> dec(s: kotlinx.serialization.KSerializer<T>, json: String) = ApiJson.decodeFromString(s, json)

    @Test fun figuresAreTheApiValues() {
        val o = dec(ReportOverview.serializer(), """{"created":10,"solved":7,"open_now":4,"first_response_p50_minutes":12.5,"csat_avg":4.5,"csat_count":3,"sla_breached":1,
          "by_day":[{"date":"2026-01-01","created":2,"solved":1}],"by_channel":{"email":6,"chat":4},"by_severity":{"none":9},"by_agent":[{"user":{"id":"u1","name":"A"},"solved":5}],
          "by_team":[{"team_id":null,"created":1,"solved":1,"open_now":0}]}""")
        assertEquals(10, o.created); assertEquals(7, o.solved); assertEquals(12.5, o.firstResponseP50!!, 0.0); assertNull(o.resolutionP50)
        assertEquals(4, o.byChannel["chat"]); assertEquals(1, o.byDay.size); assertNull(o.byTeam!!.single().teamId); assertFalse(o.isEmpty)
        assertTrue(dec(ReportOverview.serializer(), "{}").isEmpty)
    }

    @Test fun onlineTimeAndAgentsDecode() {
        val a = dec(ReportAgents.serializer(), """{"data":[{"user":{"id":"u1"},"assigned":3,"solved":2,"replies":5,"notes":1,"online_minutes":90.0}],"online_time":"self"}""")
        assertEquals(ReportOnlineTime.Own, a.onlineTime); assertTrue(a.onlineTime.shown); assertEquals(90.0, a.data.single().onlineMinutes!!, 0.0)
        assertEquals("an unknown value is none", ReportOnlineTime.None, dec(ReportAgents.serializer(), """{"online_time":"zzz"}""").onlineTime)
        assertFalse(ReportOnlineTime.Off.shown)
    }

    @Test fun rangesAreCalendarDaysAndThePreviousOneEndsTheDayBefore() {
        val today = LocalDate.of(2026, 3, 31)
        val r = ReportRange.preset(ReportRange.Preset.Week, today)
        assertEquals(LocalDate.of(2026, 3, 25), r.from); assertEquals(7, r.days)
        assertEquals(mapOf("from" to "2026-03-25", "to" to "2026-03-31"), r.query)
        val p = r.previous
        assertEquals(LocalDate.of(2026, 3, 24), p.to); assertEquals(LocalDate.of(2026, 3, 18), p.from); assertEquals(7, p.days)
        assertEquals("custom ranges are ordered", LocalDate.of(2026, 1, 1), ReportRange.custom(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 1)).from)
    }

    @Test fun teamFilterQueryValues() {
        assertNull(ReportTeamFilter.All.queryValue); assertEquals("t1", ReportTeamFilter.Team("t1").queryValue); assertEquals("none", ReportTeamFilter.None.queryValue)
    }
}

class ReportDeltaTest {
    @Test fun theChangeIsTheDifferenceOfTwoApiFigures() {
        val d = ReportDelta.of(12, 10)!!
        assertEquals(2.0, d.change, 0.0); assertEquals(20.0, d.percent!!, 1e-9)
        assertEquals(-50.0, ReportDelta.of(5, 10)!!.percent!!, 1e-9)
        assertNull("no percentage against zero", ReportDelta.of(3, 0)!!.percent)
        assertNull(ReportDelta.of(null, 1)); assertNull(ReportDelta.of(1, null))
        assertNotNull(ReportDelta.of(1.5, 1.0))
    }
}

class WikiEmojiTest {
    @Test fun oneEmojiAsUnicodeSpellsItPasses() {
        listOf("📄", "🙂", "❤️", "👍🏽", "👨‍👩‍👧", "🇩🇪", "1️⃣", "#️⃣", "🏴󠁧󠁢󠁥󠁮󠁧󠁿", "⭐", "©️").forEach { assertTrue("valid: $it", WikiEmoji.valid(it)) }
    }

    @Test fun anythingElseDoesNot() {
        listOf("", "a", "ab", "📄📄", "📄a", "‮", "​", "👨‍", "‍👨", "x́", "🇩", "🇩🇪🇩", "<b>", "../", "1", "👍🏽🏽", "😀".repeat(20)).forEach { assertFalse("invalid: ${it.take(8)}", WikiEmoji.valid(it)) }
        assertFalse(WikiEmoji.valid(null))
    }

    @Test fun anEmptyIconIsNoIcon() { assertTrue(WikiEmoji.okOrEmpty("")); assertTrue(WikiEmoji.okOrEmpty(null)); assertFalse(WikiEmoji.okOrEmpty("x")) }

    @Test fun serverIconsThatAreNotEmojiAreNotDrawn() { assertFalse(WikiEmoji.valid("<script>")); assertFalse(WikiEmoji.valid("‮abc")) }
}
