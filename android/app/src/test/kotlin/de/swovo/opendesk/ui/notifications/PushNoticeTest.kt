package de.swovo.opendesk.ui.notifications

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.core.push.PushManager
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The card that says why notifications do not arrive, and the one thing that fixes it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class PushNoticeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun onlyAPhoneThatNeedsPermissionGetsANotice() {
        assertEquals(PushNoticeKind.Ask, pushNoticeKind(PushManager.Status.NeedsPermission, asked = false))
        assertEquals(PushNoticeKind.Denied, pushNoticeKind(PushManager.Status.NeedsPermission, asked = true))
        for (status in listOf(PushManager.Status.Enabled, PushManager.Status.Off, PushManager.Status.Unconfigured, null)) assertNull("$status", pushNoticeKind(status, asked = false))
    }

    @Test fun theAskNoticeOffersToTurnOnAndCanBePutAway() {
        var fixed = 0; var hidden = 0
        rule.setContent { OpendeskTheme { PushNotice(PushNoticeKind.Ask, { fixed++ }, { hidden++ }) } }
        rule.onNodeWithText("Hear about it on this phone").assertIsDisplayed()
        rule.onNodeWithTag("push-notice-fix").performClick()
        rule.onNodeWithTag("push-notice-hide").performClick()
        assertEquals(1, fixed); assertEquals(1, hidden)
    }

    @Test fun theDeniedNoticeSendsThePersonToSettings() {
        rule.setContent { OpendeskTheme { PushNotice(PushNoticeKind.Denied, {}, {}) } }
        rule.onNodeWithText("Notifications are off").assertIsDisplayed()
        rule.onNodeWithText("Settings").assertIsDisplayed()
    }
}
