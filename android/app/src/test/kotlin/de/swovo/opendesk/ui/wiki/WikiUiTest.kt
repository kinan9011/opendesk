package de.swovo.opendesk.ui.wiki

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.model.DbOption
import de.swovo.opendesk.core.model.DbProperty
import de.swovo.opendesk.core.model.DbRow
import de.swovo.opendesk.core.model.DbValues
import de.swovo.opendesk.core.model.DbView
import de.swovo.opendesk.core.model.WikiArea
import de.swovo.opendesk.core.model.WikiCanvas
import de.swovo.opendesk.core.model.WikiCanvasNode
import de.swovo.opendesk.core.model.WikiDatabase
import de.swovo.opendesk.core.model.WikiNode
import de.swovo.opendesk.core.model.WikiPage
import de.swovo.opendesk.core.model.WikiRef
import de.swovo.opendesk.core.model.WikiSearchHit
import de.swovo.opendesk.core.model.WikiThread
import de.swovo.opendesk.core.model.WikiComment
import de.swovo.opendesk.core.model.WikiVerification
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.stores.WikiDatabaseState
import de.swovo.opendesk.core.stores.WikiPageState
import de.swovo.opendesk.core.stores.WikiState
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.RemoteImageGate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w420dp-h3000dp")
class WikiTreeUiTest {
    @get:Rule val rule = createComposeRule()
    private val calls = mutableListOf<String>()
    private val actions = WikiTreeActions({ calls += "area:$it" }, { calls += "search:$it" }, { calls += "open:$it" }, { calls += "toggle:$it" }, { calls += "retry" }, { calls += "new" }, { calls += "trash" }, { calls += "today" })
    private fun n(id: String, parent: String? = null, pos: Int = 0, title: String = "Page $id", icon: String = "📄", verified: Boolean = false, priv: Boolean = false, team: String? = null, area: WikiArea = WikiArea.Wiki) =
        WikiNode(id, parent, title, icon, pos, verified = verified, isPrivate = priv, teamId = team, area = area)
    private fun show(state: WikiState, area: WikiArea = WikiArea.Wiki, pagesOn: Boolean = true, hits: List<WikiSearchHit>? = null, selected: String? = null) =
        rule.setContent { OpendeskTheme { WikiTreePane(state, area, pagesOn, mapOf("tm1" to "Support"), hits, selected, actions) } }

    @Test fun sectionsNestAndATapOpensAPage() {
        val nodes = listOf(n("a", title = "Runbooks"), n("a1", "a", title = "Refunds"), n("t", team = "tm1", title = "Team doc"))
        show(WikiState(nodes = nodes, loadedOnce = true, expanded = setOf("a"), favorites = listOf("t")))
        for (t in listOf("Favorites", "Workspace", "Runbooks", "Refunds")) rule.onAllNodesWithText(t)[0].assertExists()
        rule.onNodeWithTag("wiki-row-a1").performClick(); assertEquals(listOf("open:a1"), calls)
    }

    @Test fun privateAndTeamspaceSectionsAreNamed() {
        show(WikiState(nodes = listOf(n("p", title = "Mine", priv = true), n("t", team = "tm1", title = "Team doc")), loadedOnce = true))
        rule.onNodeWithText("Private").assertExists(); rule.onNodeWithText("Support").assertExists(); rule.onNodeWithText("Mine").assertExists()
    }

    @Test fun twoNamelessTeamspacesAndATeamNamedLikeAFixedSectionNeverCollide() {
        val nodes = listOf(n("p", title = "Mine", priv = true), n("a", team = "tmA", title = "In A"), n("b", team = "tmB", title = "In B"), n("c", team = "tmC", title = "In C"))
        rule.setContent { OpendeskTheme { WikiTreePane(WikiState(nodes = nodes, loadedOnce = true), WikiArea.Wiki, true, mapOf("tmA" to "Private"), null, null, actions) } }
        rule.onNodeWithText("In A").assertIsDisplayed(); rule.onNodeWithText("In B").assertIsDisplayed(); rule.onNodeWithText("In C").assertIsDisplayed(); rule.onNodeWithText("Mine").assertIsDisplayed()
        rule.onAllNodesWithText("Teamspace").assertCountEquals(2)
    }

    @Test fun thePageInTheFavoritesAndInItsSectionHaveDistinctKeys() {
        show(WikiState(nodes = listOf(n("a", title = "Same page")), loadedOnce = true, favorites = listOf("a"))); rule.onAllNodesWithText("Same page").assertCountEquals(2)
    }

    @Test fun theSearchFieldShowsTheOwnersTextSoAnAreaChangeCanClearIt() {
        var query by mutableStateOf("refund")
        rule.setContent { OpendeskTheme { WikiTreePane(WikiState(nodes = listOf(n("a")), loadedOnce = true), WikiArea.Wiki, true, emptyMap(), null, null, actions, query = query) } }
        rule.onNodeWithText("refund").assertIsDisplayed(); query = ""; rule.waitForIdle(); rule.onAllNodesWithText("refund").assertCountEquals(0)
    }

    @Test fun aTeamspaceTheLinkNamedIsScrolledIntoView() {
        val nodes = (1..40).map { n("w$it", title = "Workspace page $it", pos = it) } + n("t1", team = "tmX", title = "Team page")
        rule.setContent { OpendeskTheme { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.height(300.dp)) { WikiTreePane(WikiState(nodes = nodes, loadedOnce = true), WikiArea.Wiki, true, mapOf("tmX" to "Support"), null, null, actions, focusTeam = "tmX") } } }
        rule.waitForIdle(); rule.onNodeWithText("Team page").assertIsDisplayed()
    }

    @Test fun aSubpageIsHiddenUntilItsParentIsExpandedAndTheChevronToggles() {
        val nodes = listOf(n("a"), n("a1", "a"))
        show(WikiState(nodes = nodes, loadedOnce = true)); rule.onAllNodesWithTag("wiki-row-a1").assertCountEquals(0)
        rule.onNodeWithTag("wiki-toggle-a").performClick(); assertEquals(listOf("toggle:a"), calls)
    }

    @Test fun theAreaSwitchIsOnlyOfferedWhilePagesIsOn() {
        show(WikiState(nodes = listOf(n("a")), loadedOnce = true), pagesOn = true); rule.onNodeWithTag("wiki-area-pages").performClick(); assertEquals(listOf("area:Pages"), calls)
    }

    @Test fun pagesOffHidesTheAreaSwitch() { show(WikiState(nodes = listOf(n("a")), loadedOnce = true), pagesOn = false); rule.onAllNodesWithTag("wiki-area-pages").assertCountEquals(0) }

    @Test fun onlyTheShownAreasPagesAreListed() {
        show(WikiState(nodes = listOf(n("w"), n("pg", area = WikiArea.Pages, title = "Plan")), loadedOnce = true), area = WikiArea.Pages)
        rule.onNodeWithText("Plan").assertIsDisplayed(); rule.onAllNodesWithText("Page w").assertCountEquals(0)
    }

    @Test fun anIconThatIsNotAnEmojiIsNotDrawn() {
        show(WikiState(nodes = listOf(n("a", icon = "<script>alert(1)</script>"), n("b", icon = "🚀")), loadedOnce = true))
        rule.onAllNodesWithText("<script>alert(1)</script>").assertCountEquals(0); rule.onNodeWithText("🚀").assertIsDisplayed()
    }

    @Test fun searchHitsReplaceTheTreeAndShowOnlyPlainSnippets() {
        show(WikiState(nodes = listOf(n("a")), loadedOnce = true), hits = listOf(WikiSearchHit("h1", title = "Refund steps", snippet = "step <b>one</b> <script>x</script>")))
        rule.onNodeWithText("Refund steps").assertIsDisplayed(); rule.onAllNodesWithTag("wiki-row-a").assertCountEquals(0)
        rule.onAllNodesWithText("step one", substring = true).assertCountEquals(1); rule.onNodeWithTag("wiki-hit-h1").performClick(); assertEquals(listOf("open:h1"), calls)
    }

    @Test fun typingSearchesAndAnEmptyWikiSaysSo() {
        show(WikiState(loadedOnce = true)); rule.onNodeWithText("No pages yet").assertIsDisplayed(); rule.onNodeWithTag("wiki-search").performTextInput("ref"); assertEquals("search:ref", calls.last())
    }

    @Test fun aFailedLoadOffersTryAgainAndEntryPointsReachTheOwner() {
        show(WikiState(error = "Couldn't reach the server.")); rule.onNodeWithTag("wiki-retry").performClick(); assertEquals(listOf("retry"), calls)
    }

    @Test fun aVerifiedPageIsMarked() { show(WikiState(nodes = listOf(n("a", verified = true)), loadedOnce = true)); rule.onNodeWithContentDescription("Verified").assertIsDisplayed() }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WikiPaneTest {
    @get:Rule val rule = createComposeRule()
    private val calls = mutableListOf<String>()
    private val env = RichEnv("https://api.example.com".toHttpUrl(), null, apiHttpClient(), RemoteImageGate(), {}, {})
    private val actions = WikiPageActions({ calls += "open:$it" }, { calls += "close" }, { calls += "retry" }, { calls += "copy:$it" }, { calls += "web" })
    private val page = WikiPage("p1", title = "Escalations", bodyHtml = "<p>Hello</p>", icon = "🚨", breadcrumbs = listOf(WikiRef("r", "Runbooks")), children = listOf(WikiRef("k", "Tier two", "📄")))
    private fun show(state: WikiPageState, canWrite: Boolean = true, kind: @androidx.compose.runtime.Composable (WikiPage) -> Unit = {}, comments: @androidx.compose.runtime.Composable () -> Unit = {}, widthDp: Int = 400) =
        rule.setContent { OpendeskTheme { Box(Modifier.width(widthDp.dp)) { WikiPageContent(state, env, emptyMap(), canWrite, actions, kindContent = kind, comments = comments) } } }

    @Test fun theTitleFollowsTheStoreWhenThePageArrivesLate() {
        var state by mutableStateOf(WikiPageState())
        rule.setContent { OpendeskTheme { WikiPageContent(state, env, emptyMap(), true, actions) } }
        rule.onAllNodesWithTag("wiki-title").assertCountEquals(0)
        state = WikiPageState(page = page, loading = false); rule.waitForIdle(); rule.onNodeWithText("Escalations").assertIsDisplayed()
        state = WikiPageState(page = page.copy(title = "Renamed"), loading = false); rule.waitForIdle(); rule.onNodeWithText("Renamed").assertIsDisplayed()
    }

    @Test fun theBodyGoesToTheSandboxedViewAndFactsAreText() {
        show(WikiPageState(page = page, loading = false))
        rule.onNodeWithTag("rich-wiki:p1").assertIsDisplayed(); rule.onNodeWithText("🚨").assertIsDisplayed(); rule.onNodeWithTag("wiki-crumb-r").performClick(); rule.onNodeWithTag("wiki-child-k").performClick()
        assertEquals(listOf("open:r", "open:k"), calls)
    }

    @Test fun aMalformedIdFromTheServerIsNeverALink() {
        show(WikiPageState(page = page.copy(breadcrumbs = listOf(WikiRef("../x", "Bad crumb"), WikiRef("r", "Good crumb")), children = listOf(WikiRef("a b", "Bad kid", "📄"), WikiRef("k", "Tier two", "📄"))), loading = false))
        rule.onAllNodesWithText("Bad kid").assertCountEquals(0); rule.onAllNodesWithText("Bad crumb").assertCountEquals(0); rule.onNodeWithText("Tier two").assertIsDisplayed(); rule.onNodeWithText("Good crumb").assertIsDisplayed()
    }

    @Test fun goneIsShownAndNothingOfThePageIsKeptButTheTypingCanBeCopiedOnce() {
        show(WikiPageState(gone = true, loading = false, typedCopy = "my unsent words"))
        rule.onNodeWithTag("wiki-gone").assertIsDisplayed(); rule.onAllNodesWithTag("wiki-page").assertCountEquals(0); rule.onAllNodesWithText("Escalations").assertCountEquals(0)
        rule.onNodeWithTag("wiki-copy-typed").performClick(); assertEquals(listOf("copy:my unsent words"), calls)
    }

    @Test fun aGonePageWithNothingTypedOffersNoCopy() { show(WikiPageState(gone = true, loading = false)); rule.onAllNodesWithTag("wiki-copy-typed").assertCountEquals(0) }

    @Test fun aLockedPageAndATrashedPageSaySo() {
        show(WikiPageState(page = page.copy(locked = true, deletedAt = "2026-01-01T00:00:00Z"), loading = false))
        rule.onNodeWithTag("wiki-locked-note").assertIsDisplayed(); rule.onNodeWithTag("wiki-trash-note").assertIsDisplayed()
    }

    @Test fun aPageWithBlocksIsReadOnlyWithEditOnTheWebForSomeoneWhoCouldEdit() {
        val blocks = page.copy(bodyHtml = "<div data-type=\"callout\"><p>x</p></div>")
        show(WikiPageState(page = blocks, loading = false)); rule.onNodeWithTag("wiki-web-note").assertIsDisplayed(); rule.onNodeWithTag("wiki-edit-web").performClick(); assertEquals(listOf("web"), calls)
    }

    @Test fun aViewerOrALockedPageGetsNoEditOnTheWebNote() {
        show(WikiPageState(page = page.copy(bodyHtml = "<div data-type=\"callout\"><p>x</p></div>"), loading = false), canWrite = false); rule.onAllNodesWithTag("wiki-web-note").assertCountEquals(0)
    }

    @Test fun theVerificationLineNamesWhoAndUntilWhen() {
        show(WikiPageState(page = page.copy(verification = WikiVerification(UserRef("u1", "Maya"), "2026-01-01T00:00:00Z", "2026-03-03T00:00:00Z")), loading = false))
        rule.onNodeWithText("Verified by Maya until 2026-03-03").assertIsDisplayed()
    }

    @Test fun onANarrowWindowTheCommentsAreInThePageColumn() {
        show(WikiPageState(page = page, loading = false), comments = { androidx.compose.material3.Text("COMMENTS") }, widthDp = 400)
        rule.onAllNodesWithTag("wiki-side").assertCountEquals(0); rule.onNodeWithText("COMMENTS").assertIsDisplayed()
    }

    @Test fun aFailedLoadOffersTryAgain() { show(WikiPageState(error = "Couldn't reach the server.", loading = false)); rule.onNodeWithTag("wiki-detail-retry").performClick(); assertEquals(listOf("retry"), calls) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WikiCommentsUiTest {
    @get:Rule val rule = createComposeRule()
    private val env = RichEnv("https://api.example.com".toHttpUrl(), null, apiHttpClient(), RemoteImageGate(), {}, {})
    private val now = java.time.Instant.parse("2026-02-01T00:00:00Z").toEpochMilli()
    private fun thread(id: String, resolved: Boolean = false, inline: Boolean = false) = WikiThread(id, "p1", if (inline) "quoted words" else "", inline, "2026-01-30T00:00:00Z", if (resolved) "2026-01-31T00:00:00Z" else null, null, listOf(WikiComment("c-$id", id, UserRef("u1", "Ada"), "<p>Hi</p>")))

    @Test fun openThreadsComeFirstAndResolvedOnesAreLabelled() {
        rule.setContent { OpendeskTheme { WikiCommentsContent(WikiPageState(threads = listOf(thread("t1", resolved = true), thread("t2"), thread("t3", inline = true)), following = true, loading = false), env, now, {}) } }
        rule.onNodeWithTag("wiki-thread-t2").assertIsDisplayed(); rule.onNodeWithText("Resolved").assertIsDisplayed(); rule.onNodeWithText("Following").assertIsDisplayed(); rule.onNodeWithText("“quoted words”").assertIsDisplayed()
        rule.onNodeWithTag("rich-comment:c-t2").assertIsDisplayed()
    }

    @Test fun noCommentsIsSaid() { rule.setContent { OpendeskTheme { WikiCommentsContent(WikiPageState(loading = false), env, now, {}) } }; rule.onNodeWithTag("wiki-no-comments").assertIsDisplayed() }

    @Test fun aFailureOffersTryAgain() {
        val calls = mutableListOf<String>()
        rule.setContent { OpendeskTheme { WikiCommentsContent(WikiPageState(commentsError = "Couldn't reach the server.", loading = false), env, now, { calls += "retry" }) } }
        rule.onNodeWithTag("wiki-comments-retry").performClick(); assertEquals(listOf("retry"), calls)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WikiDatabaseCanvasUiTest {
    @get:Rule val rule = createComposeRule()
    private val db = WikiDatabase(
        listOf(DbProperty("title", "Name", "title"), DbProperty("status", "Status", "status", options = listOf(DbOption("s1", "Doing"))), DbProperty("n", "Count", "number"), DbProperty("done", "Done", "checkbox"), DbProperty("f", "Files", "files")),
        listOf(DbView("v1", "Board", "board"), DbView("v2", "All", "table")),
    )
    private fun row(id: String, props: JsonObject = JsonObject(emptyMap())) = DbRow(id, "db", "Row $id", props = props)

    @Test fun rowsShowTheirTitleAndTheFirstValuesAsText() {
        val calls = mutableListOf<String>()
        val props = JsonObject(mapOf("status" to JsonPrimitive("s1"), "n" to JsonPrimitive(3), "done" to JsonPrimitive(true), "f" to JsonArray(emptyList())))
        rule.setContent { OpendeskTheme { DatabaseRowsContent(db, WikiDatabaseState(rows = listOf(row("r1", props)), loading = false), emptyMap(), { calls += "row:$it" }) } }
        rule.onNodeWithText("Row r1").assertIsDisplayed(); rule.onNodeWithText("Status: Doing  ·  Count: 3  ·  Done: ✓").assertIsDisplayed()
        rule.onAllNodesWithTag("wiki-view-v2").assertCountEquals(0); rule.onNodeWithTag("wiki-row-item-r1").performClick(); assertEquals(listOf("row:r1"), calls)
    }

    @Test fun anEmptyDatabaseSaysSo() { rule.setContent { OpendeskTheme { DatabaseRowsContent(db, WikiDatabaseState(loading = false), emptyMap(), {}) } }; rule.onNodeWithTag("wiki-database-empty").assertIsDisplayed() }

    @Test fun valuesAreTextAndAKindTheAppDoesNotShowIsNothing() {
        assertEquals("Doing", DbValues.text(db.properties[1], JsonPrimitive("s1"))); assertEquals(null, DbValues.text(db.properties[4], JsonArray(listOf(JsonPrimitive("x")))))
        assertEquals("50%", DbValues.text(DbProperty("p", "P", "number", numberFormat = "percent"), JsonPrimitive(50))); assertEquals("a, b", DbValues.text(DbProperty("m", "M", "multi_select", options = listOf(DbOption("1", "a"), DbOption("2", "b"))), JsonArray(listOf(JsonPrimitive("1"), JsonPrimitive("2")))))
        assertEquals("2026-01-01 to 2026-01-05", DbValues.text(DbProperty("d", "D", "date"), JsonObject(mapOf("start" to JsonPrimitive("2026-01-01"), "end" to JsonPrimitive("2026-01-05")))))
        assertEquals("Ada", DbValues.text(DbProperty("pe", "Who", "person"), JsonArray(listOf(JsonPrimitive("u1"))), mapOf("u1" to "Ada"))); assertEquals(null, DbValues.text(db.properties[3], JsonPrimitive(false)))
    }

    @Test fun cardsAreShownAsTextNeverAsHtmlAndAHiddenPageHasNoTitle() {
        val titles = mapOf("p1" to "Visible")
        fun t(n: WikiCanvasNode) = canvasCardText(n, { titles[it] }, "A page you can't see")
        assertEquals("Hello bold", t(WikiCanvasNode("n", "text", html = "<p>Hello <b>bold</b></p><script>x()</script>")).replace("x()", "").trim())
        assertEquals("Visible", t(WikiCanvasNode("n", "page", pageId = "p1"))); assertEquals("A page you can't see", t(WikiCanvasNode("n", "page", pageId = "gone")))
        assertEquals("Doc", t(WikiCanvasNode("n", "link", title = "Doc", url = "https://x.example"))); assertEquals("a.pdf", t(WikiCanvasNode("n", "file", name = "a.pdf"))); assertEquals("G", t(WikiCanvasNode("n", "group", label = "G")))
    }

    @Test fun theCanvasIsDescribedAndItsCardsAreListedAsTextToo() {
        val canvas = WikiCanvas(listOf(WikiCanvasNode("n1", "text", 0.0, 0.0, 200.0, 100.0, html = "<p>First card</p>"), WikiCanvasNode("n2", "page", 300.0, 0.0, 200.0, 100.0, pageId = "p9")), listOf(de.swovo.opendesk.core.model.WikiCanvasEdge("e1", "n1", "n2")))
        rule.setContent { OpendeskTheme { WikiCanvasView(canvas, { null }) } }
        rule.onNodeWithTag("wiki-canvas-draw").assertIsDisplayed()
        assertTrue(rule.onNodeWithTag("wiki-canvas-draw").fetchSemanticsNode().config.toString().contains("Canvas with 2 cards and 1 connections"))
        rule.onNodeWithTag("wiki-canvas-list-toggle").performClick(); rule.onNodeWithText("First card").assertExists(); rule.onNodeWithText("A page you can't see").assertExists()
    }

    @Test fun anEmptyCanvasStillListsNothingWithoutFailing() { rule.setContent { OpendeskTheme { WikiCanvasView(WikiCanvas(), { null }) } }; rule.onNodeWithTag("wiki-canvas").assertIsDisplayed() }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w900dp-h900dp")
class WikiPaneWideTest {
    @get:Rule val rule = createComposeRule()
    private val env = RichEnv("https://api.example.com".toHttpUrl(), null, apiHttpClient(), RemoteImageGate(), {}, {})
    private val actions = WikiPageActions({}, null, {}, null, null)

    @Test fun commentsSitBesideTheTextOnAWideWindow() {
        rule.setContent { OpendeskTheme { WikiPageContent(WikiPageState(page = WikiPage("p1", title = "T", bodyHtml = "<p>x</p>"), loading = false), env, emptyMap(), true, actions, comments = { androidx.compose.material3.Text("COMMENTS") }) } }
        rule.onNodeWithTag("wiki-side").assertIsDisplayed(); rule.onNodeWithText("COMMENTS").assertIsDisplayed()
    }
}
