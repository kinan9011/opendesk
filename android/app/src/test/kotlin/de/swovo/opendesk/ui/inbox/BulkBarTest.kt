package de.swovo.opendesk.ui.inbox

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.core.stores.BulkSelection
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w600dp-h900dp-xhdpi")
class BulkBarTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()

    private fun show(selection: BulkSelection, total: Int?, busy: Boolean = false) = rule.setContent {
        OpendeskTheme {
            BulkBar(selection, total, busy, { log += "pick:$it" }, { log += "solve" }, { log += "me" }, { log += "spam" }, { log += "delete" }, { log += "matching:$it" }, { log += "clear" })
        }
    }

    @Test fun showsTheCountAndTheActions() {
        show(BulkSelection().toggle("a").toggle("b"), total = 40)
        rule.onNodeWithText("2 selected").assertIsDisplayed()
        rule.onNodeWithTag("bulk-solve").performClick(); rule.onNodeWithTag("bulk-assign-me").performClick(); rule.onNodeWithTag("bulk-spam").performClick(); rule.onNodeWithTag("bulk-delete").performClick()
        rule.onNodeWithTag("bulk-status").performClick(); rule.onNodeWithTag("bulk-label").performClick(); rule.onNodeWithTag("bulk-clear").performClick()
        assertEquals(listOf("solve", "me", "spam", "delete", "pick:Status", "pick:Label", "clear"), log)
    }

    @Test fun selectAllMatchingNamesTheWholeCount() {
        show(BulkSelection().toggle("a"), total = 40)
        rule.onNodeWithText("Select all 40").performClick(); assertEquals(listOf("matching:true"), log)
    }

    @Test fun allMatchingIsSaidPlainly() {
        show(BulkSelection().toggle("a").matching(true), total = 40)
        rule.onNodeWithText("All 40 selected").assertIsDisplayed()
        rule.onNodeWithText("Only the picked ones").performClick(); assertEquals(listOf("matching:false"), log)
    }

    @Test fun nothingRunsWhileABulkChangeIsInFlight() {
        show(BulkSelection().toggle("a"), total = null, busy = true)
        rule.onNodeWithTag("bulk-solve").performClick(); rule.onNodeWithTag("bulk-delete").performClick()
        assertEquals(emptyList<String>(), log)
    }
}
