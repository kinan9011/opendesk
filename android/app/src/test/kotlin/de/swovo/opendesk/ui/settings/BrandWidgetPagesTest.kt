package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class BrandWidgetPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun brand(id: String, name: String, isDefault: Boolean = false, mailboxes: Int = 0, widgets: Int = 0) =
        obj("""{"id":"$id","name":"$name","slug":"s-$id","is_default":$isDefault,"color":"","locale":"","help_center":{"enabled":true,"title":"","url":"https://s-$id.help.test"},"mailbox_count":$mailboxes,"widget_count":$widgets}""")
    private fun widget(id: String, name: String, brand: String, snippet: String = "<script src=\"https://app.test/widget/v1.js\" data-key=\"wk_$id\" async></script>", enabled: Boolean = true) =
        obj("""{"id":"$id","name":"$name","brand_id":"$brand","key":"wk_$id","team_id":null,"settings":{"enabled":$enabled,"greeting":"Hi"},"install":{"snippet":${kotlinx.serialization.json.JsonPrimitive(snippet)}}}""")

    private val list = ListActions({ log += "open:$it" }, { log += "close" }, { e -> log += "save:${e.keys}"; null }, { id, _ -> log += "change:$id"; null }, { id -> log += "delete:$id"; null }, { _, _ -> null })
    private val actions = BrandWidgetActions(
        list, list, { id -> log += "default:$id"; null }, { id -> log += "deleteBrand:$id"; null }, { n, b, t -> log += "create:$n:$b:$t"; null },
        { id -> log += "rotate:$id"; null }, { log += "copy:$it" }, { log += "web" },
    )

    private fun page(brands: List<JsonObject>, widgets: List<JsonObject> = emptyList(), canWrite: Boolean = true, openWidget: OpenRecord? = null, key: Any = "s1") = rule.setContent {
        OpendeskTheme { BrandsPage(SpecListState(brands, loaded = true), SpecListState(widgets, loaded = true, open = openWidget), listOf("t1" to "Team one"), canWrite, actions, key) }
    }

    @Test fun aNonAdminGetsNoControls() {
        page(listOf(brand("b1", "Acme", true)), listOf(widget("w1", "Site", "b1")), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (tag in listOf("brand-new", "brand-edit-b1", "brand-widget-new-b1", "widget-edit-w1", "widget-rotate-w1", "widget-delete-w1", "brands-web")) rule.onNodeWithTag(tag).assertDoesNotExist()
    }

    @Test fun theDefaultBrandCannotBeDeletedOrMadeDefaultAndABrandWithMailboxesSaysWhy() {
        page(listOf(brand("b1", "Acme", true), brand("b2", "Other", mailboxes = 2), brand("b3", "Free")))
        rule.onNodeWithTag("brand-delete-b1").assertDoesNotExist(); rule.onNodeWithTag("brand-default-b1").assertDoesNotExist()
        rule.onNodeWithTag("brand-delete-b2").assertDoesNotExist(); rule.onNodeWithTag("brand-inuse-b2").assertIsDisplayed()
        rule.onNodeWithTag("brand-delete-b3").assertIsDisplayed()
    }

    @Test fun deleteConfirmNamesTheWidgetsThatGo() {
        page(listOf(brand("b1", "Acme", true), brand("b2", "Other", widgets = 2)))
        rule.onNodeWithTag("brand-delete-b2").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Its 2 chat widgets", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("deleteBrand:b2"), log)
    }

    @Test fun theSnippetIsPlainTextAndCopyIsTheNormalClipboard() {
        val w = widget("w1", "Site", "b1")
        page(listOf(brand("b1", "Acme", true)), listOf(w), openWidget = OpenRecord("w1", 1, w))
        rule.onNodeWithTag("widget-snippet").assertIsDisplayed()
        rule.onNodeWithText("<script src=\"https://app.test/widget/v1.js\"", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("widget-snippet-copy").performClick()
        assertEquals(listOf("copy:<script src=\"https://app.test/widget/v1.js\" data-key=\"wk_w1\" async></script>"), log)
    }

    @Test fun aHostileSnippetIsNeverRenderedAsMarkup() {
        val hostile = "<img src=x onerror=alert(1)><a href=\"javascript:evil()\">go</a>‮"
        val w = widget("w1", "Site", "b1", snippet = hostile)
        page(listOf(brand("b1", "Acme", true)), listOf(w), openWidget = OpenRecord("w1", 1, w))
        // Shown as the characters it is made of (the bidi override is dropped), never parsed.
        rule.onNodeWithText("<img src=x onerror=alert(1)><a href=\"javascript:evil()\">go</a>", substring = true).assertIsDisplayed()
    }

    @Test fun rotateAsksFirstAndSaysTheOldSecretStops() {
        page(listOf(brand("b1", "Acme", true)), listOf(widget("w1", "Site", "b1")))
        rule.onNodeWithTag("widget-rotate-w1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("stops verifying signed-in visitors at once", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("confirm-plan-cancel").performClick(); rule.waitForIdle()
        assertTrue("cancelled: nothing was rotated", log.isEmpty())
        rule.onNodeWithTag("widget-rotate-w1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("rotate:w1"), log)
    }

    @Test fun aNewWidgetNeedsANameAndSendsItsBrandAndTeam() {
        page(listOf(brand("b1", "Acme", true)))
        rule.onNodeWithTag("brand-widget-new-b1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("widget-new-create").assertIsNotEnabled()
        rule.onNodeWithTag("widget-new-name").performTextInput("Shop chat")
        rule.onNodeWithTag("widget-new-team-t1").performClick()
        rule.onNodeWithTag("widget-new-create").performClick(); rule.waitForIdle()
        assertEquals(listOf("create:Shop chat:b1:t1"), log)
    }

    @Test fun aTypedWidgetNameDoesNotSurviveAnotherStore() {
        var key by mutableStateOf<Any>("s1")
        rule.setContent { OpendeskTheme { BrandsPage(SpecListState(listOf(brand("b1", "Acme", true)), loaded = true), SpecListState(loaded = true), emptyList(), true, actions, key) } }
        rule.onNodeWithTag("brand-widget-new-b1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("widget-new-name").performTextInput("Typed in A")
        key = "s2"
        rule.waitForIdle()
        rule.onNodeWithTag("widget-new-name").assertDoesNotExist()
    }

    @Test fun hostileNamesAreShownAsPlainText() {
        page(listOf(brand("b1", "Ac‮me​", true)), listOf(widget("w1", "Si‮te", "b1")))
        rule.onNodeWithText("Acme", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Site", substring = true).assertIsDisplayed()
    }

    @Test fun anOffWidgetSaysSoAndTheWebRowOpensTheWeb() {
        page(listOf(brand("b1", "Acme", true)), listOf(widget("w1", "Site", "b1", enabled = false)))
        rule.onNodeWithText("Chat is off", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("brands-web").performClick()
        assertEquals(listOf("web"), log)
    }

    // ---- F: a double tap on Create makes one widget and shows no false error ----
    @Test fun aSecondTapOnCreateWhileItRunsDoesNothing() {
        val gate = kotlinx.coroutines.CompletableDeferred<String?>()
        var creates = 0
        val slow = BrandWidgetActions(list, list, { null }, { null }, { n, b, t -> creates++; gate.await() }, { null }, {}, {})
        rule.setContent { OpendeskTheme { BrandsPage(SpecListState(listOf(brand("b1", "Acme", true)), loaded = true), SpecListState(loaded = true), emptyList(), true, slow, "s1") } }
        rule.onNodeWithTag("brand-widget-new-b1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("widget-new-name").performTextInput("Shop chat")
        rule.onNodeWithTag("widget-new-create").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("widget-new-create").performClick(); rule.waitForIdle()
        assertEquals(1, creates)
        gate.complete(null); rule.waitForIdle()
    }
}
