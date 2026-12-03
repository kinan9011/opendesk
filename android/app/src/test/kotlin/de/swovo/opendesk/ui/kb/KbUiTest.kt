package de.swovo.opendesk.ui.kb

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertCountEquals
import de.swovo.opendesk.core.model.ChangelogCategory
import de.swovo.opendesk.core.model.ChangelogEntry
import de.swovo.opendesk.core.model.ChangelogFilter
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbCollection
import de.swovo.opendesk.core.model.KbMode
import de.swovo.opendesk.core.model.KbStatus
import de.swovo.opendesk.core.model.KbStatusFilter
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.stores.ChangelogState
import de.swovo.opendesk.core.stores.KbState
import de.swovo.opendesk.core.stores.RecordState
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.RemoteImageGate
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class KbListTest {
    @get:Rule val rule = createComposeRule()
    private val calls = mutableListOf<String>()
    private val now = java.time.Instant.parse("2026-02-01T00:00:00Z").toEpochMilli()
    private fun actions(write: Boolean = true) = KbListActions(
        { calls += "mode:$it" }, { calls += "search:$it" }, { calls += "collection:$it" }, { calls += "status:$it" }, { calls += "filter:$it" }, { calls += "category:$it" }, { calls += "more" }, { calls += "retry" },
        { calls += "article:$it" }, { calls += "entry:$it" }, if (write) ({ calls += "new-article" }) else null, if (write) ({ calls += "new-entry" }) else null, null,
    )
    private val article = KbArticle("a1", "c1", "Refund policy", "refund-policy", "How refunds work", status = KbStatus.Published, updatedAt = "2026-01-30T00:00:00Z")
    private fun show(mode: KbMode, kb: KbState = KbState(), log: ChangelogState = ChangelogState(), write: Boolean = true) =
        rule.setContent { OpendeskTheme { KbListPane(mode, kb, log, now, null, actions(write)) } }

    @Test fun rowsShowTextAndATapOpensTheArticle() {
        show(KbMode.Articles, KbState(articles = listOf(article), collections = listOf(KbCollection("c1", "Billing")), loadedOnce = true))
        rule.onNodeWithText("Refund policy").assertIsDisplayed(); rule.onNodeWithText("How refunds work").assertIsDisplayed()
        rule.onNodeWithTag("kb-row-a1").performClick(); assertEquals(listOf("article:a1"), calls)
    }

    @Test fun filtersAndSearchReachTheStore() {
        show(KbMode.Articles, KbState(collections = listOf(KbCollection("c1", "Billing")), loadedOnce = true, articles = listOf(article)))
        rule.onNodeWithTag("kb-collection-c1").performClick(); rule.onNodeWithTag("kb-status-draft").performClick(); rule.onNodeWithTag("kb-search").performTextInput("ref")
        assertEquals(listOf("collection:c1", "status:Draft"), calls.take(2)); assertEquals("search:ref", calls.last())
    }

    @Test fun emptyStatesAreTheSharedOneAndFilteredSaysSo() {
        show(KbMode.Articles, KbState(loadedOnce = true)); rule.onNodeWithText("No articles yet").assertIsDisplayed()
    }

    @Test fun aFilteredEmptyListSaysNoMatches() {
        show(KbMode.Articles, KbState(loadedOnce = true, status = KbStatusFilter.Draft)); rule.onNodeWithText("No matching articles").assertIsDisplayed()
    }

    @Test fun anErrorWithNothingLoadedOffersTryAgain() {
        show(KbMode.Articles, KbState(error = "Couldn't reach the server.")); rule.onNodeWithTag("kb-retry").performClick(); assertEquals(listOf("retry"), calls)
    }

    @Test fun aViewerSeesNoNewButton() { show(KbMode.Articles, KbState(loadedOnce = true), write = false); rule.onAllNodesWithTag("kb-new").assertCountEquals(0) }

    @Test fun theModeSwitchAndNewReachTheOwner() {
        show(KbMode.Articles, KbState(loadedOnce = true)); rule.onNodeWithTag("kb-mode-changelog").performClick(); rule.onNodeWithTag("kb-new").performClick()
        assertEquals(listOf("mode:Changelog", "new-article"), calls)
    }

    @Test fun theChangelogListHasFiltersWithCountsAndCategories() {
        val entries = listOf(
            ChangelogEntry("e1", "New inbox", status = KbStatus.Published, publishedAt = "2026-01-01T00:00:00Z", categories = listOf("Fixes")),
            ChangelogEntry("e2", "Soon", status = KbStatus.Published, publishedAt = "2026-03-01T00:00:00Z"), ChangelogEntry("e3", "Wip", status = KbStatus.Draft),
        )
        show(KbMode.Changelog, log = ChangelogState(entries = entries, categories = listOf(ChangelogCategory("Fixes", 1)), loadedOnce = true))
        rule.onNodeWithText("New inbox").assertIsDisplayed(); rule.onNodeWithText("Scheduled 1").assertIsDisplayed(); rule.onNodeWithText("Drafts 1").assertIsDisplayed()
        rule.onNodeWithTag("log-filter-scheduled").performClick(); rule.onNodeWithTag("log-category-fixes").performClick(); rule.onNodeWithTag("log-row-e1").performClick()
        assertEquals(listOf("filter:Scheduled", "category:Fixes", "entry:e1"), calls)
    }

    @Test fun theChangelogEmptyStateAndFilteredState() {
        show(KbMode.Changelog, log = ChangelogState(loadedOnce = true)); rule.onNodeWithText("No updates yet").assertIsDisplayed()
    }

    @Test fun aFilteredChangelogSaysNoMatches() {
        show(KbMode.Changelog, log = ChangelogState(entries = listOf(ChangelogEntry("e3", "Wip", status = KbStatus.Draft)), loadedOnce = true, filter = ChangelogFilter.Published)); rule.onNodeWithText("No matching updates").assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KbArticlePaneTest {
    @get:Rule val rule = createComposeRule()
    private val calls = mutableListOf<String>()
    private val env = RichEnv("https://api.example.com".toHttpUrl(), null, apiHttpClient(), RemoteImageGate(), {}, {})
    private val now = java.time.Instant.parse("2026-02-01T00:00:00Z").toEpochMilli()
    private fun actions(public: Boolean = false) = RecordActions({ calls += "close" }, { calls += "edit" }, { calls += "web" }, { calls += "delete" }, if (public) ({ calls += "public" }) else null, { calls += "retry" })
    private fun article(body: String) = KbArticle("a1", "c1", "Refund policy", "refund-policy", "Short", body, KbStatus.Published, updatedAt = "2026-01-30T00:00:00Z")

    @Test fun theBodyGoesToTheSandboxedView() {
        rule.setContent { OpendeskTheme { KbArticleContent(RecordState(article("<p>Hello</p>")), null, env, now, true, actions()) } }
        rule.onNodeWithTag("rich-kb:a1").assertIsDisplayed(); rule.onNodeWithText("Refund policy").assertIsDisplayed()
    }

    @Test fun goneIsShownAndNothingOfTheArticleIsKept() {
        rule.setContent { OpendeskTheme { KbArticleContent(RecordState(gone = true), null, env, now, true, actions()) } }
        rule.onNodeWithTag("kb-gone").assertIsDisplayed(); rule.onAllNodesWithTag("kb-article").assertCountEquals(0); rule.onAllNodesWithText("Refund policy").assertCountEquals(0)
    }

    @Test fun aBodyTheTextEditorCanCarryOffersEditAndOthersEditOnTheWeb() {
        rule.setContent { OpendeskTheme { KbArticleContent(RecordState(article("<p>Hello</p>")), null, env, now, true, actions()) } }
        rule.onNodeWithTag("kb-edit").performClick(); assertEquals(listOf("edit"), calls); rule.onAllNodesWithTag("kb-web-note").assertCountEquals(0)
    }

    @Test fun aBodyWithATableIsReadOnlyHereWithAnEditOnTheWebButton() {
        rule.setContent { OpendeskTheme { KbArticleContent(RecordState(article("<table><tr><td>x</td></tr></table>")), null, env, now, true, actions()) } }
        rule.onNodeWithTag("kb-web-note").assertIsDisplayed(); rule.onAllNodesWithTag("kb-edit").assertCountEquals(0); rule.onNodeWithTag("kb-edit-web").performClick(); assertEquals(listOf("web"), calls)
    }

    @Test fun aViewerGetsNoEditOrDelete() {
        rule.setContent { OpendeskTheme { KbArticleContent(RecordState(article("<p>x</p>")), null, env, now, false, actions(public = true)) } }
        rule.onAllNodesWithTag("kb-edit").assertCountEquals(0); rule.onAllNodesWithTag("kb-delete").assertCountEquals(0); rule.onNodeWithTag("kb-open-public").performClick(); assertEquals(listOf("public"), calls)
    }

    @Test fun aFailedLoadOffersTryAgain() {
        rule.setContent { OpendeskTheme { KbArticleContent(RecordState(error = "Couldn't reach the server."), null, env, now, true, actions()) } }
        rule.onNodeWithTag("kb-detail-retry").performClick(); assertEquals(listOf("retry"), calls)
    }

    @Test fun anEntryShowsItsStateCategoriesAndBodyInTheSameView() {
        val entry = ChangelogEntry("e1", "New inbox", "s", "Short", "<p>Hi</p>", listOf("Fixes"), KbStatus.Published, "2026-01-01T00:00:00Z")
        rule.setContent { OpendeskTheme { ChangelogEntryContent(RecordState(entry), env, now, true, actions()) } }
        rule.onNodeWithTag("rich-log:e1").assertIsDisplayed(); rule.onNodeWithText("Fixes").assertIsDisplayed(); rule.onNodeWithText("Published").assertIsDisplayed()
    }
}
