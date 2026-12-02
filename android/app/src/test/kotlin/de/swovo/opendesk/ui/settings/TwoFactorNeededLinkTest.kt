package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.core.stores.TwoFactorNeeded
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.LocalOpenSecurity
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class TwoFactorNeededLinkTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theTurnTwoFactorOnLineOffersTheWayToSecurity() {
        var opened = 0
        rule.setContent { OpendeskTheme { CompositionLocalProvider(LocalOpenSecurity provides { opened++ }) { ErrorText(TwoFactorNeeded.MESSAGE) } } }
        rule.onNodeWithTag("open-security").assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }

    @Test fun anyOtherErrorHasNoSuchLink() {
        rule.setContent { OpendeskTheme { CompositionLocalProvider(LocalOpenSecurity provides { }) { ErrorText("Something went wrong.") } } }
        rule.onNodeWithTag("open-security").assertDoesNotExist()
    }
}
