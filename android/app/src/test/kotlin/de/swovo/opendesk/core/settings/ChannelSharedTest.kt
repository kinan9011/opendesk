package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared pieces of the Channels settings (C0): the sign-in rules for typed credentials, the name and from-name rules, the secret kinds, the catalog. */
class CredentialFormTest {
    private val phone = CredentialForm(
        listOf(CredentialSpec("api_id", "API ID", secret = false), CredentialSpec("api_token", "API token", secret = true)), CredentialForm.Mode.EveryField,
    )
    private val channel = CredentialForm(
        listOf(CredentialSpec("bot_token", "Bot token", secret = true), CredentialSpec("webhook_secret", "Webhook secret", secret = true, generated = true), CredentialSpec("account", "Account", secret = false, discovered = true)),
        CredentialForm.Mode.Rotate,
    )

    @Test fun phoneNeedsEveryFieldAndRefusesOver500Bytes() {
        assertNull(phone.problem(mapOf("api_id" to "id1", "api_token" to "tok")))
        assertNotNull("a blank field", phone.problem(mapOf("api_id" to "id1", "api_token" to "   ")))
        assertNotNull("a missing field", phone.problem(mapOf("api_id" to "id1")))
        assertNull("500 bytes is the limit", phone.problem(mapOf("api_id" to "a", "api_token" to "x".repeat(500))))
        assertNotNull(phone.problem(mapOf("api_id" to "a", "api_token" to "x".repeat(501))))
    }

    @Test fun aMultibyteSecretIsCountedInBytes() {
        // 251 two-byte characters are 502 bytes: Go's len() refuses them, a character count would not.
        assertNotNull(phone.problem(mapOf("api_id" to "a", "api_token" to "é".repeat(251))))
        assertNull(phone.problem(mapOf("api_id" to "a", "api_token" to "é".repeat(250))))
    }

    @Test fun channelsKeepGeneratedAndDiscoveredFieldsOnARotateAndNeedTheRest() {
        assertNull(channel.problem(mapOf("bot_token" to "123:abc")))
        assertNotNull("the token is always needed", channel.problem(mapOf("bot_token" to "")))
        val body = channel.consume(mutableMapOf("bot_token" to " 123:abc "))
        assertEquals(setOf("bot_token"), body.keys)
        assertEquals(JsonPrimitive("123:abc"), body["bot_token"])
    }

    @Test fun consumeBlanksTheFormBeforeTheCallLeaves() {
        val values = mutableMapOf("api_id" to "id1", "api_token" to "tok")
        val body = phone.consume(values)
        assertEquals(JsonPrimitive("tok"), body["api_token"])
        assertTrue("nothing typed stays behind", values.values.all { it.isEmpty() })
    }

    @Test fun aProblemNeverEchoesTheValue() {
        val line = phone.problem(mapOf("api_id" to "SECRET-ID", "api_token" to "x".repeat(600)))!!
        assertFalse(line.contains("SECRET-ID") || line.contains("xxxx"))
    }

    @Test fun onlyTheDescribedFieldsAreEverSent() {
        val body = phone.consume(mutableMapOf("api_id" to "id1", "api_token" to "tok", "extra" to "no"))
        assertEquals(setOf("api_id", "api_token"), body.keys)
    }
}

class DisplayNameTest {
    @Test fun collapsesSpacesAndRefusesMarkup() {
        assertEquals("Acme Support", DisplayName.normalize("  Acme    Support "))
        assertNull(DisplayName.problem("Name", "  Acme   Support "))
        assertEquals("Name is required.", DisplayName.problem("Name", "   "))
        assertEquals("Name contains characters that are not allowed.", DisplayName.problem("Name", "a<b>"))
        assertEquals("Name contains characters that are not allowed.", DisplayName.problem("Name", "back\\slash"))
        assertEquals("Name cannot contain a link, web address or email address.", DisplayName.problem("Name", "visit acme.com"))
        assertEquals("Name cannot contain a link, web address or email address.", DisplayName.problem("Name", "help@acme"))
        assertEquals("Name cannot contain a link, web address or email address.", DisplayName.problem("Name", "10.0.0.1 team"))
        assertEquals("Name must contain a letter or a number.", DisplayName.problem("Name", "---"))
        assertNull("a number is enough for a workspace name", DisplayName.problem("Name", "24"))
        assertEquals("Name contains characters that are not allowed.", DisplayName.problem("Name", "x" + "\u0300".repeat(4) + "b"))
    }

    @Test fun countsCharacters() {
        assertNull(DisplayName.problem("Name", "a" + "😀".repeat(63)))
        assertEquals("Name must be 64 characters or less.", DisplayName.problem("Name", "a" + "😀".repeat(64)))
        assertEquals("a".repeat(64), DisplayName.normalize("a".repeat(64)))
    }

    @Test fun anOptionalNameMayBeEmpty() {
        assertNull(DisplayName.problem("Display name", "", optional = true))
        assertEquals("Display name is required.", DisplayName.problem("Display name", ""))
    }
}

class FromNameTest {
    private val helpdesk = FromName.HELPDESK
    @Test fun onlyTheFiveVariablesAreAllowed() {
        assertNull(FromName.problem("Format", "{agent} at {mailbox}", helpdesk))
        assertNull(FromName.problem("Format", "{agent_first} from {team} / {brand}", helpdesk))
        assertEquals("Format takes only the variables {agent}, {agent_first}, {team}, {brand} and {mailbox}", FromName.problem("Format", "{agent} {workspace}", helpdesk))
        assertEquals("Format takes only the variables {agent}, {agent_first}, {team}, {brand} and {mailbox}", FromName.problem("Format", "a {b", helpdesk))
    }

    @Test fun lengthIsCountedInCharactersAndMarkupIsRefused() {
        assertNull(FromName.problem("Format", "😀".repeat(80), helpdesk))
        assertEquals("Format must be 80 characters or less", FromName.problem("Format", "😀".repeat(81), helpdesk))
        assertEquals("Format cannot contain < or > characters", FromName.problem("Format", "a<b", helpdesk))
    }

    @Test fun anEmptyFormatIsTheResetAndIsNoProblem() {
        assertNull(FromName.problem("Format", "   ", helpdesk))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelSecretKindsTest {
    private val scope = TestScope(StandardTestDispatcher())
    private val clip = FakeClipboard()

    @Test fun aWidgetSecretIsBoundToItsWorkspace() {
        val presenter = SecretPresenter(scope, clip, open = { SecretPresenter.Owner("a1", "w2") })
        val items = listOf(SecretPresenter.Item("Secret", Secret("wsec_X")))
        assertEquals(ShowResult.Stale, presenter.offer("Widget secret", SecretPresenter.Kind.WidgetSecret, items, owner = SecretPresenter.Owner("a1", "w1")))
        assertNull(presenter.shown.value)
        assertEquals(ShowResult.Shown, presenter.offer("Widget secret", SecretPresenter.Kind.WidgetSecret, items, owner = SecretPresenter.Owner("a1", "w2")))
    }

    @Test fun aPhoneWebhookUrlNeedsNoSavedConfirmAndAWidgetSecretDoes() {
        val presenter = SecretPresenter(scope, clip)
        presenter.show("Webhook", SecretPresenter.Kind.PhoneWebhookUrl, listOf(SecretPresenter.Item("URL", Secret("https://x/hook"))))
        assertFalse(presenter.shown.value!!.needsSavedConfirm)
        presenter.dismiss()
        presenter.show("Secret", SecretPresenter.Kind.WidgetSecret, listOf(SecretPresenter.Item("Secret", Secret("s"))))
        assertTrue(presenter.shown.value!!.needsSavedConfirm)
    }
}

class ChannelCatalogTest {
    @Test fun mailboxesAreHiddenFromViewers() {
        assertFalse(SettingsCatalog.isVisible(SettingsPage.Mailboxes, SettingsContext(Role.Viewer), onlyBuilt = false))
        assertTrue(SettingsCatalog.isVisible(SettingsPage.Mailboxes, SettingsContext(Role.Agent), onlyBuilt = false))
    }
}
