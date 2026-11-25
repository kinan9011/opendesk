package de.swovo.opendesk.ui.spaces

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import de.swovo.opendesk.core.model.EverywhereList
import de.swovo.opendesk.core.model.Space
import de.swovo.opendesk.core.model.SpaceItem
import de.swovo.opendesk.core.model.SpaceSection
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.stores.EverywhereRow
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpaceScreenTest {
    @get:Rule val rule = createComposeRule()
    private val opened = mutableListOf<String>()
    private val space = Space("s1", "Morning", sections = listOf(SpaceSection("a", "Tickets", items = listOf(SpaceItem("w1", "team", "t1"), SpaceItem("w1", "hologram", "x"), SpaceItem("w1", "view", "v1")))))
    private fun cb() = SpaceScreenCallbacks({}, {}, {}, { opened += it.id }, { _, _ -> })
    private fun resolve(i: SpaceItem) = when (i.kind) { "team" -> SpaceRowView(i, "Support", null, 3); "view" -> SpaceRowView(i, "Late", "Other workspace", null); else -> null }

    @Test fun rowsThatCannotBeNamedAreSkippedNotErrors() {
        rule.setContent { OpendeskTheme { SpaceScreenContent(space, ::resolve, cb()) } }
        rule.onNodeWithTag("space-row-team-t1").assertIsDisplayed(); rule.onNodeWithTag("space-row-view-v1").assertIsDisplayed(); rule.onAllNodesWithTag("space-row-hologram-x").assertCountEquals(0)
    }

    @Test fun tappingARowOpensIt() {
        rule.setContent { OpendeskTheme { SpaceScreenContent(space, ::resolve, cb()) } }
        rule.onNodeWithTag("space-row-team-t1").performClick(); assertEquals(listOf("t1"), opened)
    }

    @Test fun aCollapsedSectionHidesItsRows() {
        rule.setContent { OpendeskTheme { SpaceScreenContent(space.copy(sections = space.sections.map { it.copy(collapsed = true) }), ::resolve, cb()) } }
        rule.onAllNodesWithTag("space-row-team-t1").assertCountEquals(0); rule.onNodeWithTag("space-section-a").assertIsDisplayed()
    }

    @Test fun noSpaceOffersToMakeOne() {
        var made = 0; rule.setContent { OpendeskTheme { SpaceScreenContent(null, ::resolve, SpaceScreenCallbacks({}, {}, { made++ }, {}, { _, _ -> })) } }
        rule.onNodeWithTag("space-new").performClick(); assertEquals(1, made)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpaceSwitcherEditorTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theSwitcherListsSpacesWorkspacesAndEverywhereOnlyWithSeveralWorkspaces() {
        val picked = mutableListOf<String>()
        rule.setContent { OpendeskTheme { SpaceSwitcherContent(listOf(Space("s1", "Morning")), "s1", listOf("w1" to "A", "w2" to "B"), "w1", true, { picked += "space:$it" }, { picked += "ws:$it" }, { picked += "ev:${it.wire}" }, {}) } }
        rule.onNodeWithTag("switch-space-s1").performClick(); rule.onNodeWithTag("switch-workspace-w2").performClick(); rule.onNodeWithTag("switch-everywhere-mail").performScrollTo().performClick()
        assertEquals(listOf("space:s1", "ws:w2", "ev:mail"), picked)
    }

    @Test fun oneWorkspaceHasNoEverywhere() {
        rule.setContent { OpendeskTheme { SpaceSwitcherContent(emptyList(), null, listOf("w1" to "A"), "w1", false, {}, {}, {}, {}) } }
        rule.onAllNodesWithTag("switch-everywhere-mine").assertCountEquals(0); rule.onAllNodesWithTag("switch-workspace-w1").assertCountEquals(0)
    }

    @Test fun theEditorAddsASectionAndARowMovesAndSavesACopy() {
        var saved: Space? = null
        val addable = listOf(AddableRow(SpaceItem("w1", "team", "t1"), "Support"), AddableRow(SpaceItem("w1", "view", "v1"), "Late"))
        rule.setContent { OpendeskTheme { SpaceEditorContent(Space("s1", "Morning", sections = listOf(SpaceSection("a"))), addable, null, SpaceEditorCallbacks({ saved = it }, {}, null, null)) } }
        rule.onNodeWithTag("section-add-row-a").performScrollTo().performClick(); rule.onNodeWithTag("addable-team-t1").performScrollTo().performClick()
        rule.onNodeWithTag("section-add-row-a").performScrollTo().performClick(); rule.onNodeWithTag("addable-view-v1").performScrollTo().performClick()
        rule.onNodeWithTag("item-up-a-1").performScrollTo().performClick()
        rule.onNodeWithTag("space-add-section").performScrollTo().performClick()
        rule.onNodeWithTag("space-save").performScrollTo().performClick()
        assertEquals(listOf("v1", "t1"), saved!!.sections[0].items.map { it.id }); assertEquals(2, saved!!.sections.size)
    }

    @Test fun cancelKeepsNothing() {
        var saved: Space? = null; var cancelled = 0
        rule.setContent { OpendeskTheme { SpaceEditorContent(Space("s1", "Morning"), emptyList(), null, SpaceEditorCallbacks({ saved = it }, { cancelled++ }, null, null)) } }
        rule.onNodeWithTag("space-add-section").performScrollTo().performClick(); rule.onNodeWithTag("space-cancel").performScrollTo().performClick()
        assertEquals(null, saved); assertEquals(1, cancelled)
    }

    @Test fun everywhereShowsRowsWithTheirWorkspaceAndTheFailedCount() {
        val t = ApiJson.decodeFromString(Ticket.serializer(), """{"id":"t1","number":1,"subject":"Hi","status":"open","priority":"normal","channel":"email","created_at":"x","last_message_at":"y"}""")
        val opened = mutableListOf<String>()
        rule.setContent { OpendeskTheme { EverywhereContent(EverywhereList.Mine, listOf(EverywhereRow("w2", t)), emptyList(), { "Other co" }, 1, true, { opened += it.workspaceId }, {}, {}) } }
        rule.onNodeWithTag("everywhere-failed").assertIsDisplayed(); rule.onNodeWithTag("everywhere-ticket-t1").performClick(); assertEquals(listOf("w2"), opened)
    }
}
