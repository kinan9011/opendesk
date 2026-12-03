package de.swovo.opendesk.ui.shell

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * What survives the activity being recreated (the system took the process, or a setting the manifest does not absorb changed):
 * where the person was, never what they typed or what the workspace holds. A rotation, a fold and a resize do not recreate the
 * activity at all (`ReleasePolicyTest.theActivityLivesThroughARotationAndAFold`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class StateRestorationTest {
    @get:Rule val rule = createComposeRule()
    private val root = File("src/main").takeIf { it.isDirectory }?.let { File(it, "kotlin/de/swovo/opendesk") } ?: File("app/src/main/kotlin/de/swovo/opendesk")

    @Test fun theSelectedSectionComesBackAfterTheActivityIsRecreated() {
        val tester = StateRestorationTester(rule)
        tester.setContent { OpendeskTheme { AppShell(sectionContent = { section -> Text("showing-${section.name}") }) } }
        rule.onNodeWithText("showing-Inbox").assertIsDisplayed()
        rule.onNodeWithContentDescription("Notifications").performClick()
        rule.onNodeWithText("showing-Notifications").assertIsDisplayed()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("showing-Notifications").assertIsDisplayed()
    }

    @Test fun aSectionTheDemoHidesIsNotInTheNavigation() {
        rule.setContent { OpendeskTheme { AppShell(hidden = setOf(Section.Settings), sectionContent = { section -> Text("showing-${section.name}") }) } }
        assertEquals(0, rule.onAllNodesWithContentDescription("Account").fetchSemanticsNodes().size)
        rule.onNodeWithContentDescription("Notifications").assertIsDisplayed()
    }

    @Test fun aLinkOrKeyCannotOpenASectionThatIsHidden() {
        var handled = 0
        rule.setContent { OpendeskTheme { AppShell(hidden = setOf(Section.Contacts), requestedSection = Section.Contacts, onSectionRequestHandled = { handled++ }, sectionContent = { section -> Text("showing-${section.name}") }) } }
        rule.waitForIdle()
        rule.onNodeWithText("showing-Inbox").assertIsDisplayed()
        assertEquals("the request is used up, not kept", 1, handled)
    }

    @Test fun saveableStateIsOnlyWhereTheAppIsAndHowFarTheScreenIs() {
        // Every rememberSaveable of the app, with what it holds. A new one must be added here with a reason; none may hold typed text,
        // a credential or workspace content (those live in the stores, and what is typed and unsent in the sealed draft store).
        val allowed = mapOf(
            "ui/ticket/TicketPane.kt" to listOf("detailsPage (a flag)", "sideOff (a flag)"),
            "ui/components/ListDetailHost.kt" to listOf("openId (an id)"),
            "ui/inbox/InboxHost.kt" to listOf("openId (an id)"),
            "ui/shell/AppShell.kt" to listOf("selected (a section)"),
            "app/KnowledgeSection.kt" to listOf("modeName (a mode)", "areaName (an area)"),
            "app/SettingsSection.kt" to listOf("selected (a page id)"),
        )
        val found = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.associate { f ->
            f.relativeTo(root).path to f.readLines().filter { it.contains("rememberSaveable {") || it.contains("rememberSaveable(") }.map { it.trim().substringBefore(" by ").removePrefix("var ").removePrefix("val ").trim() }
        }.filterValues { it.isNotEmpty() }
        assertEquals(allowed.mapValues { (_, v) -> v.map { it.substringBefore(" (") } }, found)
        // And none of them is text a person types.
        for ((file, names) in found) for (n in names) check(n !in setOf("text", "body", "draft", "query", "password", "subject", "reply", "note", "token")) { "$file saves $n" }
    }
}
