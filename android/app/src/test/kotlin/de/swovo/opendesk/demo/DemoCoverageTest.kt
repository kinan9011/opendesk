package de.swovo.opendesk.demo

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithTag
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.PersonalPage
import de.swovo.opendesk.core.settings.SettingsCatalog
import de.swovo.opendesk.core.settings.SettingsContext
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.ui.demo.DemoCatalog
import de.swovo.opendesk.ui.demo.DemoSections
import de.swovo.opendesk.ui.shell.AppShell
import de.swovo.opendesk.ui.shell.Section
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A surface of the demo is complete (a walk test drives its real screen over the demo's backend with nothing unserved, no error and no dead
 * control) or hidden (absent from the shell and the menu); every section and every settings page is exactly one of the two.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoCoverageTest {
    @get:Rule val rule = createComposeRule()
    private val context: android.content.Context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    @Test fun everySectionIsCompleteOrHiddenNeverBothAndACompleteOneHasItsScreenInTheDriveTest() {
        for (s in Section.entries) assertTrue("$s is exactly one of complete and hidden", (s in DemoSections.complete) != (s in DemoSections.hidden))
        assertEquals(Section.entries.toSet(), DemoSections.complete + DemoSections.hidden)
        assertEquals("DemoSectionDriveTest renders every complete section for real", DemoSections.complete, DemoSectionDriveTest.screens.keys)
    }

    @Test fun theShellDrawsTheCompleteSectionsAndNoHiddenOne() {
        rule.setContent { OpendeskTheme { AppShell(hidden = DemoSections.hidden, sectionContent = { Text("showing-${it.name}") }) } }
        rule.waitForIdle()
        // The phone's bar carries the three tabs (named, not labelled); the others are reached from the scope sheet. None of the hidden ones is in the bar.
        for (s in Section.entries.filter { it in DemoSections.hidden }) assertEquals("$s is hidden", 0, rule.onAllNodesWithTag("nav-item-${s.name}").fetchSemanticsNodes().size)
        for (s in Section.entries.filter { it in DemoSections.complete && it.compact }) rule.onNodeWithContentDescription(context.getString(s.phoneLabel)).assertIsDisplayed()
    }

    @Test fun theDemoMenuIsTheRealMenuNarrowedToTheCatalogAndEveryPageOfItHasAWalk() {
        val all = PersonalPage.entries.map { it.path } + SettingsPage.entries.map { it.id }
        assertEquals("the catalog lists only rows that exist", emptySet<String>(), DemoCatalog.ids - all.toSet())
        for (role in Role.entries) {
            val full = SettingsCatalog.menu(SettingsContext(role, aiOn = true, collabOn = true)).toSet()
            val demo = SettingsCatalog.menu(SettingsContext(role, aiOn = true, collabOn = true, only = DemoCatalog.ids)).toSet()
            assertEquals("$role: the demo menu is the real menu narrowed to the catalog, nothing added", full.filter { it in DemoCatalog.ids }.toSet(), demo)
            for (id in all.filter { it !in DemoCatalog.ids }) assertFalse("$role: $id is hidden in the demo", id in demo)
        }
        val walked = DemoSettingsWalkTest.ids().map { it[0] as String }.toSet()
        assertEquals("every catalog page but the account page is walked", DemoCatalog.ids - "me/account", walked)
    }

    @Test fun theFeatureFlagsComeFromTheirOwnReadsAndTheDemoHasNoAiAndNoCollab() {
        val rig = DemoRig(DemoBackend.create(strict = false))
        rig.raw("GET", "ai/config").use { assertEquals("AI is off: its route answers not found like a server without a provider", 404, it.code) }
        rig.raw("GET", "collab").use { assertEquals(404, it.code) }
    }
}
