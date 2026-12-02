package de.swovo.opendesk.a11y

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.app.AppRoot
import de.swovo.opendesk.app.DirectorySection
import de.swovo.opendesk.app.InboxSection
import de.swovo.opendesk.app.NotificationsSection
import de.swovo.opendesk.core.model.Membership
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.Workspace
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.session.SessionState
import de.swovo.opendesk.demo.DemoWalk
import de.swovo.opendesk.ui.auth.AuthHost
import de.swovo.opendesk.ui.auth.FakeActions
import de.swovo.opendesk.ui.auth.FakeCheck
import de.swovo.opendesk.ui.demo.DemoFrame
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Every shell and screen of the demo-complete surface, in light and dark, at the three width classes, through the
 * semantics audit. One case = one screen at one size and theme; a failure lists what a screen reader or a thumb could not use.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35])
class ScreensAuditTest(private val screen: Screen, private val width: Int, private val dark: Boolean, private val fontScale: Float) {
    enum class Screen { SignIn, SignInWithDemo, WorkspacePicker, Unreachable, DemoFrame, Inbox, Ticket, Notifications, Contacts, KnowledgeBase, Article, Wiki, WikiPage, Reports, Settings, SettingsMembers, SettingsProfile, DemoAccount }
    private val demoScreens = setOf(Screen.Inbox, Screen.Ticket, Screen.Notifications, Screen.Contacts, Screen.KnowledgeBase, Screen.Article, Screen.Wiki, Screen.WikiPage, Screen.Reports, Screen.Settings, Screen.SettingsMembers, Screen.SettingsProfile, Screen.DemoAccount)

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}dp dark={2} font={3}")
        fun cases(): List<Array<Any>> = Screen.entries.flatMap { s ->
            listOf(360, 600, 840).flatMap { w -> listOf(false, true).map { d -> arrayOf<Any>(s, w, d, 1f) } } +
                // The largest font scale of the system settings, on the narrowest and the widest window: text fits and no two controls overlap.
                listOf(360, 840).map { w -> arrayOf<Any>(s, w, false, 2f) }
        }
    }

    /** The controls of each screen that offer a choice: each must be drawn and must say whether it is selected. */
    private val choices = mapOf(
        Screen.Notifications to setOf("notifications-unread"),
        Screen.Contacts to setOf("tab-people", "tab-companies"),
        Screen.KnowledgeBase to setOf("kb-mode-articles", "kb-mode-changelog"),
        Screen.Wiki to setOf("wiki-area-wiki", "wiki-area-pages"),
    )

    @get:Rule val rule = createComposeRule()
    private var walk: DemoWalk? = null
    @After fun end() { walk?.close() }

    private fun content(): @Composable () -> Unit = when (screen) {
        Screen.SignIn -> ({ AuthHost(FakeActions(), FakeCheck) })
        Screen.SignInWithDemo -> ({ AuthHost(FakeActions(), FakeCheck, onTryDemo = {}) })
        Screen.WorkspacePicker -> ({ AppRoot(SessionState(Phase.NeedsWorkspace, memberships = listOf(Membership(Workspace("w1", "Cedar Works"), Role.Agent))), {}, {}, {}, {}) })
        Screen.Unreachable -> ({ AppRoot(SessionState(Phase.Unreachable("Couldn't reach the server.")), {}, {}, {}, {}) })
        Screen.DemoFrame -> ({ DemoFrame(true, {}) { Text("content") } })
        Screen.Inbox, Screen.Ticket -> ({ InboxSection(walk!!.container) })
        Screen.Notifications -> ({ NotificationsSection(walk!!.container, {}, {}) })
        Screen.Contacts -> ({ DirectorySection(walk!!.container, {}, {}) })
        Screen.KnowledgeBase, Screen.Article -> ({ de.swovo.opendesk.app.KnowledgeBaseSection(walk!!.container, onSection = {}) })
        Screen.Wiki, Screen.WikiPage -> ({ de.swovo.opendesk.app.WikiScreen(walk!!.container, onSection = {}) })
        Screen.Reports -> ({ de.swovo.opendesk.app.ReportsScreen(walk!!.container, onSection = {}) })
        Screen.Settings, Screen.SettingsMembers, Screen.SettingsProfile -> ({ de.swovo.opendesk.app.SettingsSection(walk!!.container, FakeCheck, null, {}, { de.swovo.opendesk.ui.demo.DemoAccountPage("Sam Rivera", "sam@cedar.example") }) })
        Screen.DemoAccount -> ({ de.swovo.opendesk.ui.demo.DemoAccountPage("Sam Rivera", "sam@cedar.example") })
    }

    @Test fun theScreenPassesTheAudit() {
        RuntimeEnvironment.setQualifiers("w${width}dp-h900dp-xhdpi")
        RuntimeEnvironment.setFontScale(fontScale)
        if (screen in demoScreens) walk = DemoWalk()
        var density: Density? = null
        val body = content()
        rule.setContent { OpendeskTheme(dark = dark) { density = LocalDensity.current; body() } }
        val probe = mapOf(Screen.Inbox to "Can't log in on my phone", Screen.Ticket to "Can't log in on my phone", Screen.Contacts to "Ana Ferreira")
        probe[screen]?.let { text -> walk!!.until(rule, what = "the rows") { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() } }
        if (screen == Screen.Notifications) walk!!.until(rule, what = "the notifications") { walk!!.container.notifications.state.value.items.isNotEmpty() }
        fun waitTag(tag: String) = walk!!.until(rule, what = tag) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        when (screen) {
            Screen.KnowledgeBase -> waitTag("kb-row-kba-9")
            Screen.Article -> { waitTag("kb-row-kba-9"); rule.onNodeWithTag("kb-row-kba-9").performClick(); waitTag("kb-article") }
            Screen.Wiki -> waitTag("wiki-row-wp-1")
            Screen.WikiPage -> { waitTag("wiki-row-wp-1"); rule.onNodeWithTag("wiki-row-wp-1").performClick(); waitTag("wiki-title"); waitTag("wiki-comments") }
            Screen.Reports -> walk!!.until(rule, what = "the figures") { walk!!.container.knowledge.reports.state.value.let { it.overview != null && it.agents != null } }
            Screen.Settings -> waitTag("settings-menu")
            Screen.SettingsMembers -> { waitTag("settings-menu-ws-members"); rule.onNodeWithTag("settings-menu-ws-members").performClick(); walk!!.until(rule, what = "the members") { rule.onAllNodesWithText("Leo Park", substring = true).fetchSemanticsNodes().isNotEmpty() } }
            Screen.SettingsProfile -> { waitTag("settings-menu-me-profile"); rule.onNodeWithTag("settings-menu-me-profile").performClick(); walk!!.until(rule, what = "the profile") { rule.onAllNodesWithText("Availability").fetchSemanticsNodes().isNotEmpty() } }
            Screen.DemoAccount -> waitTag("demo-account")
            else -> Unit
        }
        if (screen == Screen.Ticket) {
            rule.onNodeWithText("Can't log in on my phone").performClick()
            walk!!.until(rule, what = "the ticket") { walk!!.container.ticket.value != null && rule.onAllNodesWithTag("ticket-details-toggle").fetchSemanticsNodes().isNotEmpty() }
        }
        val findings = SemanticsAudit.run(rule, density!!, // The overflow rule is NOT run over screens: Robolectric measures text without real glyph widths, so every label reads as cut off
        // (checked: "Server:" and "Choose a workspace" do). A large font here proves the roles, names and touch areas still hold; clipping at
        // font scale 2.0 needs a device. The rule itself is proven on fixtures in SemanticsAuditTest.
        SemanticsAudit.Options(checkOverflow = false, choiceTags = choices[screen].orEmpty()))
        assertEquals("$screen at ${width}dp dark=$dark font=$fontScale:\n" + findings.joinToString("\n"), emptyList<SemanticsAudit.Finding>(), findings)
    }
}
