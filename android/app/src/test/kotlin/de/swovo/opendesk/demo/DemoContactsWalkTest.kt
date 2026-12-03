package de.swovo.opendesk.demo

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.app.DirectorySection
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoContactsWalkTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    @After fun end() { walk.close() }

    private fun show() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { DirectorySection(walk.container, onTicket = {}, onLink = {}) } }
    }

    @Test fun theContactsListHasTheDemosPeopleAndNothingIsUnserved() {
        show()
        walk.until(rule, what = "the contacts") { rule.onAllNodesWithText("Ana Ferreira", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Ana Ferreira", substring = true).assertIsDisplayed()
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }

    @Test fun aContactOpensWithItsTicketsAndAnEditedNameIsInTheNextRead() {
        show()
        walk.until(rule, what = "the contacts") { rule.onAllNodesWithText("Tom Beck", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Tom Beck", substring = true).performClick()
        rule.waitForIdle()
        walk.until(rule, what = "the contact's tickets") { walk.backend.hits.contains("GET contacts/con-2/tickets") }
        val rig = DemoRig(walk.backend)
        rig.raw("PATCH", "contacts/con-2", """{"name":"Thomas Beck"}""").use { assertEquals(200, it.code) }
        rig.raw("GET", "contacts/con-2").use { assertEquals(true, it.body.string().contains("Thomas Beck")) }
        rig.raw("DELETE", "contacts/con-2").use { assertEquals(204, it.code) }
        rig.raw("GET", "contacts/con-2").use { assertEquals(404, it.code) }
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }
}
