package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
class WidgetExtrasPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun widget(files: Boolean, topics: String = "[]") = obj("""{"id":"w1","name":"Site","brand_id":"b1","key":"wk_w1","team_id":null,"settings":{"enabled":true,"attachments":$files,"attachment_types":["png"],"offset_x":20,"offset_y":20,"topics":$topics},"install":{"snippet":"x"}}""")
    private val list = ListActions({ log += "open:$it" }, { log += "close" }, { e -> log += "save:" + e.entries.joinToString { (k, v) -> "$k=$v" }; null }, { id, _ -> log += "change:$id"; null }, { id -> log += "delete:$id"; null }, { _, _ -> null })
    private val actions = BrandWidgetActions(list, list, { null }, { null }, { _, _, _ -> null }, { null }, { }, { })
    private fun page(w: JsonObject) = rule.setContent {
        OpendeskTheme { BrandsPage(SpecListState(listOf(obj("""{"id":"b1","name":"Acme","slug":"acme","is_default":true,"color":"","locale":"","help_center":{"enabled":true,"title":"","url":"https://a.test"},"mailbox_count":0,"widget_count":1}""")), loaded = true), SpecListState(listOf(w), loaded = true, open = OpenRecord("w1", 1, w)), listOf("t1" to "Team one", "t2" to "Team two"), true, actions, "k") }
    }

    @Test fun theFileTypesAreDrawnOnlyWhileFilesAreOn() {
        page(widget(files = false))
        rule.onNodeWithTag("widget-form-settings.attachment_types-png").assertDoesNotExist()
    }

    @Test fun theFileTypesAreChipsGroupedByTheirNameWhenFilesAreOn() {
        page(widget(files = true))
        rule.onNodeWithTag("widget-form-settings.attachment_types-png").performScrollTo().assertExists()
        rule.onNodeWithTag("widget-form-settings.attachment_types-pdf").performScrollTo().assertExists()
    }

    @Test fun theTopicsEditorAddsRemovesEditsAndPicksATeam() {
        page(widget(files = true, topics = """[{"id":"tp_1","label":"Billing","team_id":null}]"""))
        rule.onNodeWithTag("widget-topics-0-label").performScrollTo().assertExists()
        rule.onNodeWithTag("widget-topics-add").performScrollTo().performClick()
        rule.onNodeWithTag("widget-topics-1-label").performScrollTo().performTextInput("Sales")
        rule.onNodeWithTag("widget-topics-1-team-t2").performScrollTo().performClick()
        rule.onNodeWithTag("widget-topics-0-remove").performScrollTo().performClick()
        rule.onNodeWithTag("widget-topics-0-label").assertExists().assertTextContains("Sales")
        rule.onNodeWithTag("widget-topics-0-team-t2").assertIsSelected()
        rule.onNodeWithTag("widget-topics-1-label").assertDoesNotExist()
    }

    @Test fun aFileTypePickedBeforeFilesWereTurnedOffIsNotSent() {
        page(widget(files = true))
        rule.onNodeWithTag("widget-form-settings.attachment_types-pdf").performScrollTo().performClick()
        rule.onNodeWithTag("widget-form-settings.attachments").performScrollTo().performClick()
        rule.onNodeWithTag("widget-form-settings.attachment_types-pdf").assertDoesNotExist()
        rule.onNodeWithTag("widget-form-save").performScrollTo().performClick(); rule.waitForIdle()
        assertTrue(log.toString(), log.single().contains("settings.attachments") && !log.single().contains("attachment_types"))
    }

    @Test fun noMoreThanEightTopicsCanBeAdded() {
        page(widget(files = true, topics = (1..8).joinToString(",", "[", "]") { """{"id":"tp_$it","label":"Topic $it","team_id":null}""" }))
        rule.onNodeWithTag("widget-topics-add").assertDoesNotExist()
    }

    @Test fun savingTheEditedTopicsSendsTheWholeList() {
        page(widget(files = true, topics = """[{"id":"tp_1","label":"Billing","team_id":null}]"""))
        rule.onNodeWithTag("widget-topics-add").performScrollTo().performClick()
        rule.onNodeWithTag("widget-topics-1-label").performScrollTo().performTextInput("Sales")
        rule.onNodeWithTag("widget-form-save").performScrollTo().performClick(); rule.waitForIdle()
        assertTrue(log.toString(), log.single().startsWith("save:settings.topics="))
        assertTrue(log.single().contains("Billing") && log.single().contains("Sales"))
        assertEquals("only the stored topic has an id; the new one has none", 1, Regex("\"id\"").findAll(log.single()).count())
    }

    @Test fun noControlIsInert() {
        page(widget(files = true, topics = """[{"id":"tp_1","label":"Billing","team_id":null}]"""))
        rule.onNodeWithTag("widget-form-settings.attachment_types-pdf").performScrollTo().assertIsNotSelected().performClick().assertIsSelected()
        rule.onNodeWithTag("widget-topics-0-team-t1").performScrollTo().assertIsNotSelected().performClick().assertIsSelected()
        rule.onNodeWithTag("widget-topics-0-team-none").assertIsNotSelected()
        rule.onNodeWithTag("widget-topics-add").performScrollTo().performClick()
        rule.onNodeWithTag("widget-topics-1-label").assertExists()
        rule.onNodeWithTag("widget-topics-1-remove").performScrollTo().performClick()
        rule.onNodeWithTag("widget-topics-1-label").assertDoesNotExist()
        assertEquals(emptyList<String>(), log)
    }
}
