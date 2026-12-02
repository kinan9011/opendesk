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
        assertEquals(listOf("BrandPictureStores.kt", "BrandsAndWidgetsStore.kt", "CategoriesStore.kt", "ChannelSpecs.kt", "MailAccountsStore.kt", "MailboxCreateStore.kt", "MailboxesStore.kt", "PhoneStore.kt", "SupportChannelsStore.kt", "SupportDestinationsStore.kt"), channelStores.map { it.name })
    }

    @Test fun everySecretCredentialBoxIsAPasswordBox() {
        assertTrue(Regex("""if \(spec\.secret\) FieldKind\.Password else FieldKind\.Name""").containsMatchIn(text("ui/settings/CredentialFields.kt")))
        assertTrue(Regex("""is SecretField -> OdTextField\([^\n]*FieldKind\.Password""").containsMatchIn(text("ui/settings/SpecForm.kt")))
    }

    @Test fun theSpecEngineHasNoCreateForMailboxesAndRoutingRules() {
        // A new mailbox is the create store's own call (its rules, its passwords, `verify`): the spec form engine has no create path for either page.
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

    /** A tripwire (the behaviour is in `SupportDestinationsStoreTest.conditionsAreNeverInAnyBody`): the destination files never write a `conditions` key and never touch a credential. */
    @Test fun noConditionsKeyAndNoCredentialInTheDestinationFiles() {
        for (f in listOf("core/settings/channels/DestinationRules.kt", "core/stores/settings/channels/SupportDestinationsStore.kt", "ui/settings/SupportDestinationPages.kt")) {
            val t = text(f)
            assertTrue("$f never writes conditions", !Regex("""put(JsonArray)?\(\s*"conditions"""").containsMatchIn(t) && !Regex("""putJsonArray\("conditions"""").containsMatchIn(t))
            assertTrue("$f has no credential", !Regex("""(?i)credential""").containsMatchIn(t))
        }
    }

    /** A tripwire (the behaviour is in `BrandImagesStoreTest.anImageUrlIsNeverRequested`): the picture and address files only ever call the brand routes and open or fetch no address. */
    @Test fun noPictureOrAddressIsEverFetchedOrOpened() {
        val store = text("core/stores/settings/channels/BrandPictureStores.kt")
        assertTrue("no read at all in the picture and address stores", !Regex("""api\.get""").containsMatchIn(store))
        assertTrue("only brand routes", Regex("""v1/[a-z-]+""").findAll(store).all { it.value == "v1/brands" })
        for (f in listOf("core/stores/settings/channels/BrandPictureStores.kt", "ui/settings/BrandPicturesSection.kt", "core/images/ImageUpload.kt")) {
            val t = text(f)
            assertTrue("$f opens or fetches no address", !Regex("""Uri\.parse|LinkAnnotation|openUrl|HttpUrl|URL\(""").containsMatchIn(t))
        }
    }

    /** A tripwire (the behaviour is in `MailboxCreateStoreTest`): a new mailbox always asks the server to sign in first, is keyed by a digest of its body, and no password reaches a key, a state or a saveable. */
    @Test fun aNewMailboxAlwaysVerifiesAndIsKeyedByADigest() {
        val rules = text("core/settings/channels/MailboxCreateRules.kt"); val store = text("core/stores/settings/channels/MailboxCreateStore.kt"); val page = text("ui/settings/MailboxCreatePages.kt")
        assertTrue("verify is always true", Regex("""put\("verify", true\)""").containsMatchIn(rules) && !Regex("""put\("verify", (false|draft)""").containsMatchIn(rules))
        assertTrue("the key is a salted digest", Regex("""val digest = ToolsStore\.saltedDigest\(salt, body\.toString\(\)\)""").containsMatchIn(store) && Regex("""forBody\(digest\)""").containsMatchIn(store) && !Regex("""forBody\(body""").containsMatchIn(store))
        val blank = store.indexOf("passwords[k] = \"\""); val send = store.indexOf("sender.attempt")
        assertTrue("the passwords are blanked before anything waits", blank in 0 until send)
        assertTrue("the password boxes are plain remember state, never saved", !Regex("""rememberSaveable""").containsMatchIn(page) && Regex("""FieldKind\.Password""").findAll(page).count() == 2)
    }

    /** A tripwire: the forwarding address of a new mailbox carries its token, so it goes to the clipboard flagged sensitive. */
    @Test fun theForwardingAddressIsCopiedAsSensitive() {
        val glue = File(root, "app/SettingsSection.kt").readText()
        val create = glue.substringAfter("MailboxCreateActions(").substringBefore("SettingsPage.Brands")
        assertTrue(Regex("""copySensitive\(context, text\)""").containsMatchIn(create) && !Regex("""copyPlain""").containsMatchIn(create))
    }
}
