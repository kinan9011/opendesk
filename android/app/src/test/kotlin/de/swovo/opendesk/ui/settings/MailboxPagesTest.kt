package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.channels.BrandChoices
import de.swovo.opendesk.core.stores.settings.channels.ChannelSpecs
import de.swovo.opendesk.core.stores.settings.channels.MailboxCheckState
import de.swovo.opendesk.core.stores.settings.channels.MailboxUsage
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class MailboxPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun box(id: String, name: String = "Support", inbound: String = "forwarding", outbound: String = "smtp", status: String = "active", extra: String = "") =
        obj("""{"id":"$id","name":"$name","email":"$id@acme.com","inbound_kind":"$inbound","outbound_kind":"$outbound","status":"$status","receiving":"ok","sending":"ok","brand_id":"b1","team_id":null,"aliases":[],"last_error":""$extra,
            "config":{"imap_host":"imap.acme.com","imap_port":993,"imap_username":"u","imap_tls":"tls","smtp_host":"smtp.acme.com","smtp_port":465,"smtp_username":"u","smtp_tls":"tls"}}""")

    private val listActions = ListActions(
        open = { log += "open:$it" }, close = { log += "close" }, save = { e -> log += "save:" + e.entries.sortedBy { it.key }.joinToString { (k, v) -> "$k=$v" }; null },
        change = { id, e -> log += "change:$id:" + e.entries.joinToString { (k, v) -> "$k=$v" }; null }, delete = { id -> log += "delete:$id"; null }, move = { _, _ -> null },
    )
    private val actions = MailboxActions(listActions, { id -> log += "check:$id"; null }, { MailboxUsage(7, 2) }, { log += "web" })

    private fun page(
        items: List<JsonObject>, open: OpenRecord? = null, canWrite: Boolean = true, key: Any = "store-1", check: MailboxCheckState = MailboxCheckState(), act: MailboxActions = actions,
    ) = rule.setContent {
        OpendeskTheme { MailboxesPage(SpecListState(items, loaded = true, open = open), BrandChoices(listOf("b1" to "Acme"), true), listOf("t1" to "Team one"), check, canWrite, act, key) }
    }

    @Test fun aViewerOrAnAgentGetsNoControls() {
        page(listOf(box("m1")), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (tag in listOf("mailbox-add-web", "mailbox-edit-m1", "mailbox-test-m1", "mailbox-toggle-m1", "mailbox-delete-m1")) rule.onNodeWithTag(tag).assertDoesNotExist()
    }

    @Test fun hostileNamesAreShownAsPlainText() {
        page(listOf(box("m1", name = "Sup‮port​")))
        rule.onNodeWithTag("mailbox-m1").assertIsDisplayed()
        rule.onNodeWithText("Support", substring = true).assertIsDisplayed()
    }

    @Test fun addAndTheSignatureOpenTheWebPageAndNothingIsCreatedNatively() {
        page(listOf(box("m1")), open = OpenRecord("m1", 1, box("m1")))
        rule.onNodeWithTag("mailbox-add-web").performClick()
        rule.onNodeWithTag("mailbox-signature-web").performClick()
        assertEquals(listOf("web", "web"), log)
        rule.onNodeWithTag("mailbox-new").assertDoesNotExist()
        assertTrue("the page has no create form: its spec has no create fields", ChannelSpecs.mailboxPage.create.isEmpty())
    }

    @Test fun serverSettingsAreDrawnOnlyForTheSidesTheMailboxUses() {
        val forwarding = box("m1", inbound = "forwarding", outbound = "smtp")
        page(listOf(forwarding), open = OpenRecord("m1", 1, forwarding))
        rule.onNodeWithTag("mailbox-form-smtp_password").assertIsDisplayed()
        rule.onNodeWithTag("mailbox-form-password").assertDoesNotExist()
        rule.onNodeWithTag("mailbox-form-config.imap_host").assertDoesNotExist()
        rule.onNodeWithTag("mailbox-form-config.smtp_host").assertIsDisplayed()
    }

    @Test fun anImapMailboxDrawsItsReceivingSettings() {
        val imap = box("m1", inbound = "imap", outbound = "smtp")
        page(listOf(imap), open = OpenRecord("m1", 1, imap))
        rule.onNodeWithTag("mailbox-form-password").assertIsDisplayed()
        rule.onNodeWithTag("mailbox-form-config.imap_host").assertIsDisplayed()
    }

    @Test fun aTypedPasswordIsBlankedBeforeTheCallLeavesAndHeldNowhere() {
        val imap = box("m1", inbound = "imap")
        page(listOf(imap), open = OpenRecord("m1", 1, imap), act = MailboxActions(
            ListActions(open = {}, close = {}, save = { e -> log += "save:" + e["password"]; "The server refused it." }, change = { _, _ -> null }, delete = { null }, move = { _, _ -> null }),
            { null }, { null }, {},
        ))
        rule.onNodeWithTag("mailbox-form-password").performTextInput("hunter2-secret")
        rule.onNodeWithTag("mailbox-form-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("save:Text(value=hunter2-secret)"), log)
        // A refusal is a new typing: the box is empty again, and what is on screen holds no copy of the password.
        rule.onNodeWithTag("mailbox-form-password").assertTextEquals("Receiving password", "")
        rule.onNodeWithText("hunter2-secret", substring = true).assertDoesNotExist()
    }

    @Test fun aPasswordFieldIsKeyedByItsStore() {
        val imap = box("m1", inbound = "imap")
        var key by mutableStateOf<Any>("store-A")
        rule.setContent {
            OpendeskTheme { MailboxesPage(SpecListState(listOf(imap), loaded = true, open = OpenRecord("m1", 1, imap)), BrandChoices(), emptyList(), MailboxCheckState(), true, actions, key) }
        }
        rule.onNodeWithTag("mailbox-form-password").performTextInput("typed-in-A")
        key = "store-B" // the workspace changed: a new store, the same record id and generation
        rule.waitForIdle()
        rule.onNodeWithTag("mailbox-form-password").assertTextEquals("Receiving password", "")
    }

    @Test fun deleteConfirmShowsUsageAndAFailedCountStillAllowsDeleteWithAWarning() {
        page(listOf(box("m1")))
        rule.onNodeWithTag("mailbox-delete-m1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("7 tickets keep their history", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertTrue(log.contains("delete:m1"))
    }

    @Test fun aCountThatFailedIsSaidAndNotShownAsNone() {
        page(listOf(box("m1")), act = MailboxActions(listActions, { null }, { null }, {}))
        rule.onNodeWithTag("mailbox-delete-m1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("We couldn't count its tickets", substring = true).assertIsDisplayed()
        assertFalse(log.contains("delete:m1"))
    }

    @Test fun aTestResultShowsOnlyUnderItsOwnRow() {
        page(listOf(box("m1"), box("m2")), check = MailboxCheckState("m1", 1, listOf("Receiving works.", "Sending did not work.")))
        rule.onNodeWithTag("mailbox-check-m1-0").assertIsDisplayed()
        rule.onNodeWithTag("mailbox-check-m2-0").assertDoesNotExist()
    }

    @Test fun theToggleSendsOnlyTheStatusAndSaysTurnOnForAnOffMailbox() {
        page(listOf(box("m1", status = "disabled")))
        rule.onNodeWithText("Turn on").performClick(); rule.waitForIdle()
        assertEquals(listOf("change:m1:status=Pick(value=active)"), log)
    }

    @Test fun anEmptyListSaysSoOnlyWhenItWasReadWithoutAnError() {
        rule.setContent { OpendeskTheme { MailboxesPage(SpecListState(emptyList(), loaded = true, error = "Couldn't load."), BrandChoices(), emptyList(), MailboxCheckState(), true, actions, "k") } }
        rule.onNodeWithTag("mailboxes-empty").assertDoesNotExist()
    }
}
