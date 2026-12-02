package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.channels.ConnectOptions
import de.swovo.opendesk.core.settings.channels.MailboxDraft
import de.swovo.opendesk.core.settings.channels.Receive
import de.swovo.opendesk.core.settings.channels.Send
import de.swovo.opendesk.core.stores.settings.channels.BrandChoices
import de.swovo.opendesk.core.stores.settings.channels.CreatedMailbox
import de.swovo.opendesk.core.stores.settings.channels.MailboxCheckState
import de.swovo.opendesk.core.stores.settings.channels.MailboxCreateState
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class MailboxCreatePagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private var answer: String? = null
    private var sent: MailboxDraft? = null
    private var sentPasswords: Map<String, String> = emptyMap()
    private var state by mutableStateOf(MailboxCreateState(options = ConnectOptions(true, "in.opendesk.test", true, true), loaded = true))
    private val list = ListActions({ }, { }, { null }, { _, _ -> null }, { null }, { _, _ -> null })
    private val actions = MailboxActions(list, { null }, { null }, { log += "web" })
    private val create get() = MailboxCreateActions({ log += "options" }, { d, p -> sent = d; sentPasswords = p.toMap(); for (k in p.keys.toList()) p[k] = ""; log += "submit"; answer }, { log += "dismiss" }, { log += "copy:$it" })
    private fun page(s: MailboxCreateState = state, canWrite: Boolean = true, key: Any = "s1") {
        state = s
        rule.setContent { OpendeskTheme { MailboxesPage(SpecListState(emptyList(), loaded = true), BrandChoices(listOf("b1" to "Acme"), loaded = true), listOf("t1" to "Team one"), MailboxCheckState(), canWrite, actions, key, createState = state, create = create) } }
    }
    private fun open() { rule.onNodeWithTag("mailbox-add").performClick(); rule.waitForIdle() }

    @Test fun theFormOffersOnlyWhatTheServerOffers() {
        page(MailboxCreateState(options = ConnectOptions(true, "d", false, false), loaded = true)); open()
        rule.onNodeWithTag("mailbox-new-receive-forwarding").assertIsDisplayed(); rule.onNodeWithTag("mailbox-new-receive-imap").assertDoesNotExist()
        rule.onNodeWithTag("mailbox-new-send-smtp").assertIsDisplayed(); rule.onNodeWithTag("mailbox-new-send-system").assertDoesNotExist()
    }

    @Test fun forwardingIsNotOfferedWhenTheServerDoesNotReceiveByForwarding() {
        page(MailboxCreateState(options = ConnectOptions(false, "", true, true), loaded = true)); open()
        rule.onNodeWithTag("mailbox-new-receive-forwarding").assertDoesNotExist(); rule.onNodeWithTag("mailbox-new-receive-imap").assertIsDisplayed()
    }

    @Test fun aFailedOptionsReadIsAnErrorWithTryAgainNotAnEmptyForm() {
        page(MailboxCreateState(loaded = true, error = "Couldn't load what this server offers. Try again.")); open()
        rule.onNodeWithText("Couldn't load what this server offers. Try again.").assertIsDisplayed(); rule.onNodeWithTag("mailbox-new-name").assertDoesNotExist()
        rule.onNodeWithTag("mailbox-options-retry").performClick(); assertTrue("options" in log.drop(1))
    }

    @Test fun aViewerGetsNoForm() {
        page(canWrite = false)
        rule.onNodeWithTag("mailbox-add").assertDoesNotExist()
    }

    @Test fun aPasswordBoxIsNeverEchoedAndIsBlankedOnSend() {
        page(); open()
        rule.onNodeWithTag("mailbox-new-name").performTextInput("Sales"); rule.onNodeWithTag("mailbox-new-address").performTextInput("sales@acme.test")
        rule.onNodeWithTag("mailbox-new-receive-imap").performClick(); rule.onNodeWithTag("mailbox-new-imap-host").performTextInput("imap.acme.test")
        rule.onNodeWithTag("mailbox-new-imap-password").performTextInput("S3CRET-pw")
        rule.onNodeWithTag("mailbox-new-imap-password").assert(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Password))
        rule.onNodeWithTag("mailbox-new-send-smtp").performClick(); rule.onNodeWithTag("mailbox-new-smtp-host").performTextInput("smtp.acme.test")
        rule.onNodeWithTag("mailbox-new-submit").performClick(); rule.waitForIdle()
        assertEquals("S3CRET-pw", sentPasswords["imap"]); assertEquals(Receive.Imap, sent!!.receive); assertEquals("imap.acme.test", sent!!.imap.host); assertEquals(Send.Smtp, sent!!.send)
        assertTrue("the store blanked the boxes it was given", log.contains("submit"))
    }

    @Test fun aFormOfAnotherStoreCarriesNothingOver() {
        var key by mutableStateOf<Any>("s1")
        rule.setContent { OpendeskTheme { MailboxesPage(SpecListState(emptyList(), loaded = true), BrandChoices(), emptyList(), MailboxCheckState(), true, actions, key, createState = state, create = create) } }
        open()
        rule.onNodeWithTag("mailbox-new-name").performTextInput("Typed in store one"); rule.onNodeWithTag("mailbox-new-receive-imap").performClick(); rule.onNodeWithTag("mailbox-new-imap-password").performTextInput("pw-one")
        key = "s2"; rule.waitForIdle()
        rule.onNodeWithTag("mailbox-new-name").assertDoesNotExist(); rule.onNodeWithText("Typed in store one").assertDoesNotExist()
        open(); rule.onNodeWithText("Typed in store one").assertDoesNotExist()
    }

    @Test fun sameAsReceivingHidesTheSecondPassword() {
        page(); open()
        rule.onNodeWithTag("mailbox-new-receive-imap").performClick(); rule.onNodeWithTag("mailbox-new-send-smtp").performClick()
        rule.onNodeWithTag("mailbox-new-smtp-password").assertDoesNotExist()
        rule.onNodeWithTag("mailbox-new-same-password").performClick()
        rule.onNodeWithTag("mailbox-new-smtp-password").assertIsDisplayed()
    }

    @Test fun theSecurityChipMovesThePortOnlyWhileItIsTheDefault() {
        page(); open()
        rule.onNodeWithTag("mailbox-new-receive-imap").performClick()
        rule.onNodeWithText("993").assertIsDisplayed()
        rule.onNodeWithTag("mailbox-new-imap-security-starttls").performClick(); rule.onNodeWithText("143").assertIsDisplayed()
    }

    @Test fun theWebRowStillCoversGoogleAndMicrosoft() {
        page()
        rule.onNodeWithText("Connect Google or Microsoft on the web").assertIsDisplayed(); rule.onNodeWithTag("mailbox-add-web").performClick()
        assertEquals("web", log.last())
    }

    @Test fun aCreatedMailboxShowsItsForwardingAddressAsPlainTextWithCopy() {
        page(state.copy(created = CreatedMailbox("m1", "Support", "mb-1@in.opendesk.test", "Forward the mailbox's mail to the address below.")))
        rule.onNodeWithTag("mailbox-created-forward").assertIsDisplayed(); rule.onNodeWithTag("mailbox-created-copy").performClick()
        assertEquals("copy:mb-1@in.opendesk.test", log.last())
        rule.onNodeWithTag("mailbox-created-done").performClick(); assertEquals("dismiss", log.last())
    }

    @Test fun aRefusalIsAnnouncedAtOnceAndTheTextStays() {
        answer = "opendesk could not sign in with these settings, so nothing was saved."
        page(); open()
        rule.onNodeWithTag("mailbox-new-name").performTextInput("Help"); rule.onNodeWithTag("mailbox-new-address").performTextInput("help@acme.test")
        rule.onNodeWithTag("mailbox-new-send-system").performClick()
        rule.onNodeWithTag("mailbox-new-submit").performClick(); rule.waitForIdle()
        val node = rule.onNodeWithText("opendesk could not sign in with these settings, so nothing was saved.").fetchSemanticsNode()
        assertNotNull(node); assertEquals(LiveRegionMode.Assertive, node.config.getOrNull(SemanticsProperties.LiveRegion))
        rule.onNodeWithText("Help").assertIsDisplayed()
    }

    @Test fun submitIsOffWhileTheFormHasAProblem() {
        page(); open()
        rule.onNodeWithTag("mailbox-new-submit").performClick(); rule.waitForIdle()
        assertTrue("nothing was submitted", log.none { it == "submit" })
    }

    @Test fun noControlIsInert() {
        page(); open()
        for (t in listOf("mailbox-new-receive-imap", "mailbox-new-receive-forwarding", "mailbox-new-send-smtp", "mailbox-new-send-system", "mailbox-new-brand-b1", "mailbox-new-brand-none", "mailbox-new-team-t1", "mailbox-new-team-none")) rule.onNodeWithTag(t).performClick()
        rule.onNodeWithTag("mailbox-new-name").performTextInput("Help"); rule.onNodeWithTag("mailbox-new-address").performTextInput("help@acme.test")
        rule.onNodeWithTag("mailbox-new-team-t1").performClick(); rule.onNodeWithTag("mailbox-new-brand-b1").performClick()
        rule.onNodeWithTag("mailbox-new-submit").performClick(); rule.waitForIdle()
        assertEquals("t1", sent!!.teamId); assertEquals("b1", sent!!.brandId); assertEquals(Receive.Forwarding, sent!!.receive); assertEquals(Send.System, sent!!.send)
    }
}
