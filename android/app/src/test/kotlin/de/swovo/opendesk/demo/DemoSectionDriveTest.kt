package de.swovo.opendesk.demo

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import de.swovo.opendesk.app.DirectorySection
import de.swovo.opendesk.app.InboxSection
import de.swovo.opendesk.app.KnowledgeBaseSection
import de.swovo.opendesk.app.NotificationsSection
import de.swovo.opendesk.app.ReportsScreen
import de.swovo.opendesk.app.SettingsSection
import de.swovo.opendesk.app.WikiScreen
import de.swovo.opendesk.ui.auth.FakeCheck
import de.swovo.opendesk.ui.demo.DemoAccountPage
import de.swovo.opendesk.ui.demo.DemoSections
import de.swovo.opendesk.ui.shell.Section
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every section the demo calls complete, rendered for real (its own screen, its own stores) over the demo backend: once it has settled,
 * no route was left unserved, nothing says "try again" or "not here", and no spinner is left. The table is the list of complete
 * sections, so a section cannot be made complete without a screen here.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoSectionDriveTest(private val section: Section) {
    companion object {
        /** The real screen of each complete section, built the way the app builds it. */
        val screens: Map<Section, @Composable (DemoWalk) -> Unit> = mapOf(
            Section.Inbox to { w -> InboxSection(w.container) },
            Section.Notifications to { w -> NotificationsSection(w.container, onTicket = {}, onSection = {}) },
            Section.Contacts to { w -> DirectorySection(w.container, onTicket = {}, onLink = {}) },
            Section.KnowledgeBase to { w -> KnowledgeBaseSection(w.container, onSection = {}) },
            Section.Wiki to { w -> WikiScreen(w.container, onSection = {}) },
            Section.Reports to { w -> ReportsScreen(w.container, onSection = {}) },
            Section.Settings to { w -> SettingsSection(w.container, FakeCheck, null, {}, { DemoAccountPage("Sam Rivera", "sam@cedar.example") }) },
        )

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun sections() = screens.keys.map { arrayOf<Any>(it) }
    }

    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    @After fun end() { if (::walk.isInitialized) walk.close() }

    @Test fun theSectionDrawsItsDataOverTheDemoWithNothingUnservedNoErrorAndNoSpinner() {
        assertEquals("the table lists the complete sections and no others", DemoSections.complete, screens.keys)
        walk = DemoWalk()
        walk.container.ensureSettings()
        rule.setContent { OpendeskTheme { screens.getValue(section)(walk) } }
        val spinner = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
        walk.until(rule, what = "the screen to load") { walk.backend.hits.size > 12 && rule.onAllNodes(spinner).fetchSemanticsNodes().isEmpty() }
        assertEquals(emptyList<String>(), walk.unservedVisible())
        for (words in listOf("Try again", "That isn't here any more.", "Something went wrong", "The demo has nothing at this address.")) assertEquals("$section says '$words'", 0, rule.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().size)
        assertEquals("$section left a spinner", 0, rule.onAllNodes(spinner).fetchSemanticsNodes().size)
    }
}
