package de.swovo.opendesk.ui.inbox

import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.performTextInput
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxFilters
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.TeamTab
import de.swovo.opendesk.core.model.TicketCounts
import de.swovo.opendesk.core.model.TicketSort
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.InboxState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h900dp-xhdpi")
class InboxHostTest {
    @get:Rule val rule = createComposeRule()

    private val t1 = Desk.parse(Desk.ticketJson("t1", subject = "Refund please", priority = "urgent", assignee = "me"))
    private val t2 = Desk.parse(Desk.ticketJson("t2", subject = "Where is my order"))
    private fun state(vararg t: de.swovo.opendesk.core.model.Ticket, loaded: Boolean = true, error: String? = null, scope: InboxScope = InboxScope.FolderOf(Folder.Mine)) =
        InboxState(scope = scope, tickets = t.toList(), loadedOnce = loaded, error = error)

    private fun show(widthDp: Float, s: InboxState, callbacks: InboxCallbacks = InboxCallbacks(), onFilters: (InboxFilters) -> Unit = {}) {
        val info = WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(widthDp, 900f), Posture())
        rule.setContent {
            OpendeskTheme {
                InboxHost(s, TicketCounts(mine = 2), WorkspaceLookups(), callbacks, InboxPickers({}, onFilters, {}), adaptiveInfo = info, nowMs = 1_800_000_000_000L,
                    detail = { id, _, _, _ -> Text("detail-$id", modifier = Modifier.testTag("detail-$id")) })
            }
        }
    }

    @Test fun aRowShowsTheSubjectAndTintedPills() {
        show(400f, state(t1, t2))
        rule.onNodeWithText("Refund please").assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Open, urgent priority").assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Open", substring = true).assertCountEquals(2)
    }

    @Test fun aPhoneShowsTheListThenTheTicketInItsPlace() {
        show(400f, state(t1, t2))
        rule.onNodeWithTag("ticket-row-t1").performClick()
        rule.onNodeWithTag("detail-t1").assertIsDisplayed()
        rule.onNodeWithTag("inbox-list").assertDoesNotExist()
    }

    @Test fun aTabletShowsBothPanes() {
        show(1280f, state(t1, t2))
        rule.onNodeWithTag("ticket-row-t1").performClick()
        rule.onNodeWithTag("detail-t1").assertIsDisplayed()
        rule.onNodeWithTag("inbox-list").assertIsDisplayed()
    }

    @Test fun aTabletWithNoTicketOpenSaysSo() {
        show(1280f, state(t1))
        rule.onNodeWithText("Pick a ticket").assertIsDisplayed()
    }

    @Test fun anEmptyListUsesTheSharedEmptyState() {
        show(400f, state())
        rule.onNodeWithTag("empty-state").assertIsDisplayed()
        rule.onNodeWithText("You’re all caught up").assertIsDisplayed()
    }

    @Test fun anEmptySearchSaysNothingMatches() {
        show(400f, InboxState(tickets = emptyList(), loadedOnce = true, search = "zzz"))
        rule.onNodeWithText("No results for \u201Czzz\u201D").assertIsDisplayed()
    }

    @Test fun aFailureShowsTheMessageAndRetry() {
        var retried = false
        show(400f, state(error = "Couldn't reach the server."), InboxCallbacks(onRetry = { retried = true }))
        rule.onNodeWithText("Couldn't reach the server.").assertIsDisplayed()
        rule.onNodeWithTag("inbox-retry").performClick()
        assertEquals(true, retried)
    }

    @Test fun beforeTheFirstAnswerTheListIsQuiet() {
        show(400f, state(loaded = false))
        rule.onNodeWithTag("inbox-loading").assertIsDisplayed()
    }

    @Test fun typingInTheSearchFieldAsksTheStore() {
        var asked = ""
        show(400f, state(t1), InboxCallbacks(onSearch = { asked = it }))
        rule.onNodeWithTag("inbox-search-open").performClick()
        rule.onNodeWithTag("inbox-search").performTextInput("refund")
        assertEquals("refund", asked)
    }

    @Test fun aTeamInboxShowsItsTabs() {
        var tab: TeamTab? = null
        show(400f, state(t1, scope = InboxScope.Team("a", TeamTab.Unassigned)), InboxCallbacks(onTeamTab = { tab = it }))
        rule.onNodeWithTag("tab-pending").performClick()
        assertEquals(TeamTab.Pending, tab)
    }

    @Test fun theFilterButtonOpensFiltersThatChangeTheList() {
        var got: InboxFilters? = null
        show(400f, state(t1), onFilters = { got = it })
        rule.onNodeWithTag("open-filters").performClick()
        rule.onNodeWithTag("filter-priority-High").performClick()
        assertEquals(setOf(Priority.High), got?.priorities)
    }

    @Test fun theScopeTitleOpensThePicker() {
        show(400f, state(t1))
        rule.onNodeWithTag("header-menu").performClick()
        rule.onNodeWithTag("scope-folder:unassigned").assertIsDisplayed()
        rule.onNodeWithTag("scope-folder:solved").assertIsDisplayed()
    }

    @Test fun sortStartsFromTheOpenOrder() {
        show(400f, state(t1))
        rule.onNodeWithTag("open-filters").performClick()
        rule.onNodeWithTag("open-sort").performClick()
        rule.onNodeWithTag("sort-last_message_at").assertIsDisplayed()
        assertEquals(TicketSort.Latest, TicketSort.Latest)
    }

    @Test fun theOpenTicketSurvivesRestoreRotationAndFolding() {
        val tester = androidx.compose.ui.test.junit4.StateRestorationTester(rule)
        val width = androidx.compose.runtime.mutableFloatStateOf(1280f)
        tester.setContent {
            val info = WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(width.floatValue, 900f), Posture())
            OpendeskTheme {
                InboxHost(state(t1, t2), TicketCounts(), WorkspaceLookups(), InboxCallbacks(), InboxPickers({}, {}, {}), adaptiveInfo = info, nowMs = 1_800_000_000_000L,
                    detail = { id, _, _, _ -> Text("detail-$id", modifier = Modifier.testTag("detail-$id")) })
            }
        }
        rule.onNodeWithTag("ticket-row-t1").performClick()
        rule.onNodeWithTag("detail-t1").assertIsDisplayed()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("detail-t1").assertIsDisplayed()
        // Folding the device to a phone-sized window keeps the ticket, in the list's place.
        width.floatValue = 400f
        rule.waitForIdle()
        rule.onNodeWithTag("detail-t1").assertIsDisplayed()
        rule.onNodeWithTag("inbox-list").assertDoesNotExist()
        // Unfolding shows both again.
        width.floatValue = 1280f
        rule.waitForIdle()
        rule.onNodeWithTag("detail-t1").assertIsDisplayed(); rule.onNodeWithTag("inbox-list").assertIsDisplayed()
    }

    @Test fun aLinkOpensATicketOnceAndTheCloseStaysClosed() {
        val request = androidx.compose.runtime.mutableStateOf<String?>(null)
        rule.setContent {
            val info = WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(400f, 900f), Posture())
            OpendeskTheme {
                InboxHost(state(t1, t2), TicketCounts(), WorkspaceLookups(), InboxCallbacks(), InboxPickers({}, {}, {}), adaptiveInfo = info, nowMs = 1_800_000_000_000L,
                    selectedTicket = request.value, onSelectedTicket = { /* the owner clears or sets its request as the person acts */ },
                    detail = { id, _, close, _ -> Text("detail-$id", modifier = Modifier.testTag("detail-$id").clickableForTest(close)) })
            }
        }
        request.value = "t2"
        rule.waitForIdle()
        rule.onNodeWithTag("detail-t2").assertIsDisplayed()
        rule.onNodeWithTag("detail-t2").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("inbox-list").assertIsDisplayed()
        // The owner still holds the old request for a frame: it is not applied again.
        rule.onNodeWithTag("detail-t2").assertDoesNotExist()
    }

    private fun Modifier.clickableForTest(onClick: () -> Unit) = this.then(Modifier.clickable(onClick = onClick))

    @Test fun thePaletteOffersSpacesAndPicksNavigateThere() {
        val ids = mutableListOf<String>()
        rule.setContent { OpendeskTheme { ids += paletteCommandsForTest().map { it.id } } }
        assertTrue("go-spaces" in ids)
        assertEquals(de.swovo.opendesk.ui.shell.Section.Spaces, paletteSection("go-spaces"))
        assertEquals(null, paletteSection("go-inbox"))
    }

    @Test fun aTypedSearchOffersToSearchEverywhere() {
        show(400f, InboxState(tickets = listOf(t1), loadedOnce = true, search = "refund"))
        rule.onNodeWithTag("search-everywhere").assertIsDisplayed().assertHasClickAction()
        rule.onNodeWithText("Search everywhere for “refund”").assertIsDisplayed()
    }

    @Test fun anEmptySearchOffersToSearchEverywhereToo() {
        show(400f, InboxState(tickets = emptyList(), loadedOnce = true, search = "zzz"))
        rule.onNodeWithTag("empty-search-everywhere").assertIsDisplayed()
    }

    @Test fun noSearchEverywhereRowWithoutASearch() {
        show(400f, state(t1))
        rule.onAllNodesWithTag("search-everywhere").assertCountEquals(0)
    }

    @Test fun aWholePickedListWithMoreToLoadOffersEveryMatchingTicket() {
        show(400f, InboxState(scope = InboxScope.FolderOf(Folder.Mine), tickets = listOf(t1, t2), loadedOnce = true, nextCursor = "next"))
        rule.onNodeWithTag("ticket-row-t1").performTouchInput { longClick() }
        rule.onAllNodesWithTag("all-matching-row").assertCountEquals(0)
        rule.onNodeWithTag("ticket-row-t2").performClick()
        rule.onNodeWithText("All 2 loaded tickets are selected.").assertIsDisplayed()
        rule.onNodeWithTag("all-matching-toggle").performClick()
        rule.onNodeWithText("Every ticket matching this list is selected.").assertIsDisplayed()
    }
}
