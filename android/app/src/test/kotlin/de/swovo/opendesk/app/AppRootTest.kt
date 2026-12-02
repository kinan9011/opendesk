package de.swovo.opendesk.app

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.core.model.Membership
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.Workspace
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.session.SessionState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppRootTest {
    @get:Rule val rule = createComposeRule()

    private var retried = 0
    private var picked: String? = null

    private fun show(state: SessionState) {
        rule.setContent {
            OpendeskTheme {
                AppRoot(state, onRetry = { retried++ }, onSelectWorkspace = { picked = it.id }, signedOut = { Text("signed-out-screen") }, ready = { Text("ready-screen") })
            }
        }
    }

    @Test fun launching() { show(SessionState(Phase.Launching)); rule.onNodeWithTag("phase-launching").assertIsDisplayed() }

    @Test fun signedOutShowsTheSignInFlow() { show(SessionState(Phase.SignedOut)); rule.onNodeWithText("signed-out-screen").assertIsDisplayed() }

    @Test fun readyShowsTheApp() { show(SessionState(Phase.Ready)); rule.onNodeWithText("ready-screen").assertIsDisplayed() }

    @Test fun unreachableShowsTheMessageAndRetries() {
        show(SessionState(Phase.Unreachable("Couldn't reach the server.")))
        rule.onNodeWithText("Couldn't reach the server.").assertIsDisplayed()
        rule.onNodeWithText("Try again").performClick()
        assertEquals(1, retried)
    }

    @Test fun workspacePickerListsMembershipsAndSelects() {
        val memberships = listOf(Membership(Workspace("w1", "Margin"), Role.Owner), Membership(Workspace("w2", "Other"), Role.Agent))
        show(SessionState(Phase.NeedsWorkspace, memberships = memberships))
        rule.onNodeWithText("Margin").assertIsDisplayed()
        rule.onNodeWithTag("workspace-w2").performClick()
        assertEquals("w2", picked)
    }
}
