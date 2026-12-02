package de.swovo.opendesk.ui.demo

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.auth.AuthHost
import de.swovo.opendesk.ui.auth.FakeActions
import de.swovo.opendesk.ui.auth.FakeCheck
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The demo is offered on the first-run sign-in and nowhere else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h1000dp-xhdpi")
class DemoEntryTest {
    @get:Rule val rule = createComposeRule()
    private var entered = 0

    private fun show(adding: Boolean = false, offer: Boolean = true) {
        rule.setContent { OpendeskTheme { AuthHost(FakeActions(), FakeCheck, adding, onTryDemo = if (offer) ({ entered++ }) else null) } }
    }

    @Test fun theFirstRunSignInOffersTheDemoAsAButtonWithANameAndAFullSizedTarget() {
        show()
        val node = rule.onNodeWithTag("try-demo")
        node.assertIsDisplayed()
        node.assert(SemanticsMatcher("is a button") { it.config.getOrNull(SemanticsProperties.Role) == Role.Button })
        assertTrue(node.getUnclippedBoundsInRoot().let { it.bottom - it.top } >= 48.dp)
        node.performClick()
        assertEquals(1, entered)
    }

    @Test fun anAddAccountSignInNeverOffersIt() {
        show(adding = true)
        rule.onAllNodesWithTag("try-demo").assertCountEquals(0)
    }

    @Test fun theDemoIsOfferedOnlyToAPhoneWithNoAccountOutsideAnAddAndOutsideADemo() {
        assertTrue(DemoEntry.offered(0, adding = false, inDemo = false))
        assertEquals(false, DemoEntry.offered(1, adding = false, inDemo = false))
        assertEquals(false, DemoEntry.offered(0, adding = true, inDemo = false))
        assertEquals(false, DemoEntry.offered(0, adding = false, inDemo = true))
    }

    private fun signedOut(accounts: Int, inDemo: Boolean = false) {
        rule.setContent { OpendeskTheme { de.swovo.opendesk.ui.demo.SignedOutContent(accounts, inDemo, enter = { entered++ }) { onTryDemo -> AuthHost(FakeActions(), FakeCheck, onTryDemo = onTryDemo) } } }
    }

    @Test fun theSignedOutScreenOfAPhoneWithNoAccountOffersTheDemoAndOneWithAccountsOrInsideADemoDoesNot() {
        signedOut(accounts = 0)
        rule.onNodeWithTag("try-demo").assertIsDisplayed()
    }

    @Test fun theSignedOutScreenOfAPhoneThatHasAnAccountNeverOffersIt() {
        signedOut(accounts = 2)
        rule.onAllNodesWithTag("try-demo").assertCountEquals(0)
    }

    @Test fun insideADemoTheSignedOutScreenNeverOffersIt() {
        signedOut(accounts = 0, inDemo = true)
        rule.onAllNodesWithTag("try-demo").assertCountEquals(0)
    }

    @Test fun theActivityHandsTheSignedOutContentTheRealAccountCount() {
        val root = java.io.File("src/main").takeIf { it.isDirectory } ?: java.io.File("app/src/main")
        val text = java.io.File(root, "kotlin/de/swovo/opendesk/MainActivity.kt").readText()
        assertTrue("SignedOutContent(state.accounts.size, inDemo," in text)
    }

    @Test fun withNothingToEnterTheButtonIsNotDrawn() {
        show(offer = false)
        rule.onAllNodesWithTag("try-demo").assertCountEquals(0)
    }
}
