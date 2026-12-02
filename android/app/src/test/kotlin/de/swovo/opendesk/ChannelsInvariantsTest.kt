package de.swovo.opendesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Rules about the Channels settings sources, checked on the text (lesson 40: each is a floor, and each has a mutant that makes it fail; the behaviour tests are the proof).
 * The generic rules (no saved state, intent, log or address parsed from an answer; no inert control; lazy keys are ids; one overlay) are `SettingsInvariantsTest`'s and already cover these files.
 */
class ChannelsInvariantsTest {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private val root = File(main, "kotlin/de/swovo/opendesk")
    private fun text(rel: String) = File(root, rel).readLines().filterNot { l -> l.trim().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") } }.joinToString("\n")
    private val channelStores = File(root, "core/stores/settings/channels").listFiles { f -> f.extension == "kt" }.orEmpty().sortedBy { it.name }

    @Test fun theChannelSourcesWereFound() {
        assertEquals(listOf("BrandsAndWidgetsStore.kt", "CategoriesStore.kt", "ChannelSpecs.kt", "MailAccountsStore.kt", "MailboxesStore.kt", "PhoneStore.kt", "SupportChannelsStore.kt"), channelStores.map { it.name })
    }

    @Test fun everySecretCredentialBoxIsAPasswordBox() {
        assertTrue(Regex("""if \(spec\.secret\) FieldKind\.Password else FieldKind\.Name""").containsMatchIn(text("ui/settings/CredentialFields.kt")))
        assertTrue(Regex("""is SecretField -> OdTextField\([^\n]*FieldKind\.Password""").containsMatchIn(text("ui/settings/SpecForm.kt")))
    }

    @Test fun mailboxesAndRoutingRulesHaveNoNativeCreate() {
        val specs = text("core/stores/settings/channels/ChannelSpecs.kt")
        assertTrue(Regex("""val mailboxPage = SpecPage\(create = emptyList\(\)""").containsMatchIn(specs))
        assertTrue(Regex("""val rulePage = SpecPage\(create = emptyList\(\)""").containsMatchIn(specs))
        for (page in listOf("ui/settings/MailboxPages.kt", "ui/settings/RoutingRulePages.kt")) assertTrue("$page opens no new record", !Regex("""\.open\(null\)""").containsMatchIn(text(page)))
    }

    @Test fun everyChannelCreateAndConnectCarriesAnIdempotencyKey() {
        for ((file, call) in listOf("BrandsAndWidgetsStore.kt" to """api\.post<JsonObject>\("v1/widgets", body, bound\.scope, idempotencyKey = createKey\.forBody\(body\.toString\(\)\)\)""", "PhoneStore.kt" to """api\.post<JsonObject>\("v1/phone/connections", body, bound\.scope, idempotencyKey = connectKey\.forBody\(digest\)\)""")) {
            assertTrue("$file sends its create with a key", Regex(call).containsMatchIn(text("core/stores/settings/channels/$file")))
        }
    }

    @Test fun aCredentialCarryingRequestIsKeyedByADigestNeverByItsBody() {
        val phone = text("core/stores/settings/channels/PhoneStore.kt")
        assertTrue(Regex("""val digest = Digest\.sha256\(body\.toString\(\)\)""").containsMatchIn(phone))
        assertTrue("forBody takes the digest only", Regex("""forBody\(digest\)""").containsMatchIn(phone) && !Regex("""forBody\(body""").containsMatchIn(phone))
    }

    @Test fun aWebhookAddressIsCutBeforeAListKeepsItAndGoesOnlyToTheOverlay() {
        assertTrue(Regex("""sanitize = \{ JsonObject\(it - "webhook_url"\) \}""").containsMatchIn(text("core/stores/settings/channels/ChannelSpecs.kt")))
        assertTrue(Regex("""fun clean\(record: JsonObject\) = JsonObject\(record - "webhook_url"\)""").containsMatchIn(text("core/stores/settings/channels/PhoneStore.kt")))
        assertEquals("the page never reads the address from a record", 0, Regex("""webhook_url""").findAll(text("ui/settings/PhonePages.kt")).count())
    }

    @Test fun everyChannelWebRowGoesThroughWebTargetOnly() {
        val glue = text("app/SettingsSection.kt")
        for (page in listOf("Mailboxes", "Brands", "Routing", "SupportChannels")) assertTrue("$page opens its own-origin web page", glue.contains("WebTarget.settings(state.instance, SettingsPage.$page)"))
    }
}
