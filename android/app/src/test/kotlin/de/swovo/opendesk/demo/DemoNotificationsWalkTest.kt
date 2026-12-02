package de.swovo.opendesk.demo

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import de.swovo.opendesk.app.NotificationsSection
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoNotificationsWalkTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    @After fun end() { walk.close() }

    @Test fun theNotificationsAreTheDemosAndMarkingThemReadIsKept() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { NotificationsSection(walk.container, onTicket = {}, onSection = {}) } }
        walk.until(rule, what = "the notifications") { walk.container.notifications.state.value.items.isNotEmpty() }
        assertTrue(walk.container.notifications.state.value.items.any { it.ticket?.subject == "Can't log in on my phone" })
        val rig = DemoRig(walk.backend)
        rig.raw("POST", "notifications/read", "{}").use { assertEquals(204, it.code) }
        rig.raw("GET", "notifications?unread=true").use { assertTrue(!it.body.string().contains("ntf-1")) }
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }
}
