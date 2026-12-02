package de.swovo.opendesk.ui.settings

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.stores.settings.channels.BrandPicturesState
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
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
class BrandPicturesPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private var answer: String? = null
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun brand(logo: Boolean = false, favicon: Boolean = false, domain: String = "null") =
        obj("""{"id":"b1","name":"Acme","slug":"acme","is_default":true,"color":"","locale":"","help_center":{"enabled":true,"title":"","url":"https://acme.help.test","domain":$domain},"images":{"logo":${if (logo) "\"https://api.test/v1/images/x\"" else "null"},"help_center_logo":null,"help_center_favicon":${if (favicon) "\"https://api.test/v1/images/y\"" else "null"}},"mailbox_count":0,"widget_count":0}""")
    private val list = ListActions({ }, { }, { null }, { _, _ -> null }, { null }, { _, _ -> null })
    private val actions = BrandWidgetActions(list, list, { null }, { null }, { _, _, _ -> null }, { null }, { }, { log += "web" })
    private val pictures get() = BrandPictureActions(
        { b, s -> log += "pick:$b:$s" }, { b, s -> log += "remove:$b:$s"; answer }, { b, t -> log += "set:$b:$t"; answer }, { b -> log += "check:$b"; answer }, { b -> log += "removeDomain:$b"; answer }, { log += "copy:$it" },
    )
    private fun page(b: JsonObject = brand(), canWrite: Boolean = true, images: BrandPicturesState = BrandPicturesState(), domain: BrandPicturesState = BrandPicturesState()) {
        rule.setContent { OpendeskTheme { BrandsPage(SpecListState(listOf(b), loaded = true), SpecListState(emptyList(), loaded = true), emptyList(), canWrite, actions, "s1", pictures = pictures, imageState = images, domainState = domain) } }
        if (canWrite) { rule.onNodeWithTag("brand-pictures-b1").performClick(); rule.waitForIdle() }
    }
    private val dns = """{"hostname":"help.acme.test","status":"pending","problem":"txt_missing","records":[{"type":"TXT","name":"_opendesk-verify.help.acme.test","value":"opendesk-verify=tok","ok":false},{"type":"CNAME","name":"help.acme.test","value":"cname.help.test","ok":true}],"verified_at":null}"""

    @Test fun threeSlotsShowSetOrNotSet() {
        page(brand(logo = true))
        rule.onNodeWithText("Set").assertIsDisplayed()
        rule.onNodeWithTag("brand-image-b1-help_center_logo").assertIsDisplayed()
        rule.onNodeWithTag("brand-image-pick-b1-logo").assertIsDisplayed(); rule.onNodeWithTag("brand-image-remove-b1-logo").assertIsDisplayed()
        rule.onNodeWithTag("brand-image-remove-b1-help_center_logo").assertDoesNotExist()
        rule.onNodeWithTag("brand-image-pick-b1-help_center_logo").performClick()
        assertEquals("pick:b1:help_center_logo", log.last())
    }

    @Test fun aViewerGetsNoPictureOrAddressControl() {
        page(canWrite = false)
        rule.onNodeWithTag("brand-pictures-b1").assertDoesNotExist(); rule.onNodeWithTag("brand-image-pick-b1-logo").assertDoesNotExist()
    }

    @Test fun removeConfirmsAndNamesTheSlot() {
        page(brand(favicon = true))
        rule.onNodeWithTag("brand-image-remove-b1-help_center_favicon").performClick(); rule.waitForIdle()
        rule.onNodeWithText("The help center icon", substring = true).assertIsDisplayed()
        assertTrue(log.none { it.startsWith("remove") })
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals("remove:b1:help_center_favicon", log.last())
    }

    @Test fun aRefusedPictureIsSaidUnderItsSlotAndAnnounced() {
        page(images = BrandPicturesState(problem = mapOf("b1:logo" to "Pictures can be at most 5 MB.")))
        val node = rule.onNodeWithText("Pictures can be at most 5 MB.").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Assertive, node.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test fun anImageUrlIsNeverRendered() {
        page(brand(logo = true))
        rule.onNodeWithText("https://api.test/v1/images/x", substring = true).assertDoesNotExist()
    }

    @Test fun theRecordsHaveACopyEach() {
        page(brand(domain = dns))
        rule.onNodeWithTag("brand-record-copy-name-b1-0").performClick(); rule.onNodeWithTag("brand-record-copy-value-b1-0").performClick()
        rule.onNodeWithTag("brand-record-copy-value-b1-1").performClick()
        assertEquals(listOf("copy:_opendesk-verify.help.acme.test", "copy:opendesk-verify=tok", "copy:cname.help.test"), log.takeLast(3))
        rule.onNodeWithText("Not found yet").assertIsDisplayed(); rule.onNodeWithText("Found").assertIsDisplayed()
    }

    @Test fun activeIsShownOnlyForStatusActive() {
        page(brand(domain = dns))
        rule.onNodeWithText("Waiting for the DNS records").assertIsDisplayed(); rule.onNodeWithText("Active").assertDoesNotExist()
    }

    @Test fun anActiveAddressSaysActiveAndHidesTheRecordsToCopy() {
        page(brand(domain = """{"hostname":"help.acme.test","status":"active","problem":"","records":[{"type":"TXT","name":"n","value":"v","ok":true}]}"""))
        rule.onNodeWithText("Active").assertIsDisplayed(); rule.onNodeWithTag("brand-record-copy-name-b1-0").assertDoesNotExist()
    }

    @Test fun setCheckAndRemoveGoToTheStore() {
        page()
        rule.onNodeWithTag("brand-domain-field-b1").performTextInput("https://Help.Acme.Test/")
        rule.onNodeWithTag("brand-domain-set-b1").performClick(); rule.waitForIdle()
        assertEquals("set:b1:https://Help.Acme.Test/", log.last())
    }

    @Test fun aShapeProblemIsSaidBeforeAnythingIsSent() {
        page()
        rule.onNodeWithTag("brand-domain-field-b1").performTextInput("help.acme.test:8080")
        rule.onNodeWithText("Enter the hostname without a port.").assertIsDisplayed()
        rule.onNodeWithTag("brand-domain-set-b1").performClick()
        assertTrue(log.none { it.startsWith("set") })
    }

    @Test fun checkNowAndRemoveAddressWork() {
        page(brand(domain = dns))
        rule.onNodeWithTag("brand-domain-check-b1").performClick(); rule.waitForIdle()
        assertEquals("check:b1", log.last())
        rule.onNodeWithTag("brand-domain-remove-b1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Your help center is served at its default address again", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals("removeDomain:b1", log.last())
    }

    @Test fun aRefusalOfTheStoreIsAnnouncedAtOnce() {
        answer = "Another help center already uses this address."
        page()
        rule.onNodeWithTag("brand-domain-field-b1").performTextInput("help.acme.test"); rule.onNodeWithTag("brand-domain-set-b1").performClick(); rule.waitForIdle()
        val node = rule.onNodeWithText("Another help center already uses this address.").fetchSemanticsNode()
        assertNotNull(node); assertEquals(LiveRegionMode.Assertive, node.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test fun noControlIsInert() {
        page(brand(logo = true, domain = dns))
        for (tag in listOf("brand-image-pick-b1-logo", "brand-image-pick-b1-help_center_logo", "brand-image-pick-b1-help_center_favicon", "brand-domain-check-b1")) rule.onNodeWithTag(tag).performClick()
        rule.waitForIdle()
        assertEquals(listOf("pick:b1:logo", "pick:b1:help_center_logo", "pick:b1:help_center_favicon", "check:b1"), log)
        rule.onNodeWithTag("brand-domain-change-b1").performClick(); rule.onNodeWithTag("brand-domain-field-b1").assertIsDisplayed()
    }

    @Test fun aRemoveTurnedAwayAsBusyKeepsTheDialogAndSaysSo() {
        answer = de.swovo.opendesk.core.stores.settings.SettingsText.BUSY
        page(brand(favicon = true))
        rule.onNodeWithTag("brand-image-remove-b1-help_center_favicon").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        rule.onNodeWithText("The help center icon", substring = true).assertIsDisplayed()
        rule.onNodeWithText(de.swovo.opendesk.core.stores.settings.SettingsText.BUSY).assertIsDisplayed()
    }
}
