package de.swovo.opendesk.demo

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.app.SettingsPageContent
import de.swovo.opendesk.app.SettingsSection
import de.swovo.opendesk.ui.auth.FakeCheck
import de.swovo.opendesk.ui.demo.DemoAccountPage
import de.swovo.opendesk.ui.demo.DemoCatalog
import de.swovo.opendesk.ui.demo.DemoFrame
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real settings section over the demo: the menu is the demo catalog, and the menu of an agent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h1400dp-xhdpi")
class DemoSettingsMenuWalkTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    @After fun end() { walk.close() }

    @Test fun theMenuIsExactlyTheDemoCatalogAndAPageOpens() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { DemoFrame(true, {}) { SettingsSection(walk.container, FakeCheck, null, {}, { DemoAccountPage("Sam Rivera", "sam@cedar.example") }) } } }
        walk.until(rule, what = "the menu") { rule.onAllNodesWithTag("settings-menu").fetchSemanticsNodes().isNotEmpty() }
        val shown = DemoCatalog.ids.filter { rule.onAllNodesWithTag("settings-menu-" + it.replace('/', '-')).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(DemoCatalog.ids.toList(), shown)
        for (secret in listOf("me-security", "ws-api-keys", "ws-webhooks", "ws-billing", "ws-ai-clients", "ws-integrations", "ws-mailboxes")) assertEquals(secret, 0, rule.onAllNodesWithTag("settings-menu-$secret").fetchSemanticsNodes().size)
        rule.onNodeWithTag("settings-menu-ws-teams").performClick()
        walk.until(rule, what = "the teams page") { rule.onAllNodesWithText("Billing").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }

    @Test fun theAccountPageIsTheDemosAndOffersTheExit() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { DemoFrame(true, {}) { SettingsSection(walk.container, FakeCheck, null, {}, { DemoAccountPage("Sam Rivera", "sam@cedar.example") }) } } }
        walk.until(rule, what = "the menu") { rule.onAllNodesWithTag("settings-menu-me-account").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("settings-menu-me-account").performClick()
        walk.until(rule, what = "the page") { rule.onAllNodesWithTag("demo-account").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("demo-account-exit").assertIsDisplayed()
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoSettingsWalkTest(private val id: String) {
    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun ids() = DemoCatalog.ids.filter { it != "me/account" }.map { arrayOf<Any>(it) }
        /** What an admin sees on a workspace page and an agent must not. */
        private val adminWords = listOf("Invite", "New team", "New label", "New field", "New policy", "New group", "Delete", "Remove", "Save", "Add a ", "Transfer")
    }
    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    @After fun end() { walk.close() }

    @Test fun thePageShowsItsDataWithNoUnservedRouteNoErrorAndNoAdminControl() {
        walk = DemoWalk()
        walk.container.ensureSettings()
        rule.setContent { OpendeskTheme { SettingsPageContent(walk.container, id, null, null, {}, null, {}, {}, {}) } }
        walk.until(rule, what = "the page") { rule.onAllNodesWithTag("settings-page").fetchSemanticsNodes().isNotEmpty() || walk.backend.hits.size > 14 }
        Thread.sleep(1500); rule.waitForIdle()
        assertEquals(emptyList<String>(), walk.unservedVisible())
        assertEquals("no error row", 0, rule.onAllNodesWithText("That isn't here any more.").fetchSemanticsNodes().size)
        assertEquals("no retry on a page that loaded", 0, rule.onAllNodesWithText("Try again").fetchSemanticsNodes().size)
        if (id.startsWith("ws/")) for (word in adminWords) assertEquals("$id draws '$word'", 0, rule.onAllNodesWithText(word, substring = true).fetchSemanticsNodes().size)
        // Opening a page writes nothing (the launch's own sign-in is the one POST).
        assertEquals(emptyList<String>(), walk.backend.hits.filter { !it.startsWith("GET ") && it != "POST auth/refresh" })
    }
}
