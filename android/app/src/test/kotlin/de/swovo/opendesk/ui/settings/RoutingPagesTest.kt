package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.Holiday
import de.swovo.opendesk.core.stores.settings.Hours
import de.swovo.opendesk.core.stores.settings.HoursEdit
import de.swovo.opendesk.core.stores.settings.HoursState
import de.swovo.opendesk.core.stores.settings.OpenRange
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonState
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
class RoutingPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun line(e: Map<String, FieldValue>, g: Int) = e.entries.sortedBy { it.key }.joinToString { (k, v) -> "$k=$v" } + "@$g"

    // ---- assignment ----
    private val assignment = obj("""{"mode":"none","rules":[{"target_type":"team","target_id":"team1","mode":"none"}],"auto_away_minutes":0,"new_ticket_notify":"auto","followup_keeps_assignee":false,"chat_mode":"none","chat_skill_id":null}""")
    private fun assignmentPage(canWrite: Boolean = true, state: SpecSingletonState = SpecSingletonState(assignment, 3, loaded = true)) = rule.setContent {
        OpendeskTheme { AssignmentPage(state, listOf("m1" to "Support inbox"), listOf("team1" to "Support", "team2" to "Billing"), canWrite, { e, g -> log += line(e, g); null }) }
    }

    @Test fun aViewerSeesTheRulesAsRowsAndNoInputs() {
        assignmentPage(canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        rule.onNodeWithTag("assignment-form-save").assertDoesNotExist()
        rule.onNodeWithTag("assignment-form-mode").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetText))
        rule.onNodeWithTag("rule-add-mailbox-m1").assertDoesNotExist()
    }

    @Test fun aRuleIsAddedForATargetThatHasNoneAndSentWhole() {
        assignmentPage()
        rule.onNodeWithTag("rule-add-team-team1").assertDoesNotExist() // team1 has its rule already
        rule.onNodeWithTag("rule-add-mailbox-m1").performClick()
        rule.onNodeWithTag("rule-1-load_balanced").performClick()
        rule.onNodeWithTag("assignment-form-save").assertIsEnabled().performClick(); rule.waitForIdle()
        assertEquals(1, log.size)
        assertTrue(log.single().startsWith("rules=Records(items=[{\"target_type\":\"team\",\"target_id\":\"team1\",\"mode\":\"none\"}, {\"target_type\":\"mailbox\",\"target_id\":\"m1\",\"mode\":\"load_balanced\"}])@3"))
    }

    @Test fun removingTheLastRuleSendsAnEmptyListNotNothing() {
        assignmentPage()
        rule.onNodeWithTag("rule-remove-0").performClick()
        rule.onNodeWithTag("assignment-form-save").assertIsEnabled().performClick(); rule.waitForIdle()
        assertEquals(listOf("rules=Records(items=[])@3"), log)
    }

    @Test fun awayAfterFiveMinutesStopsTheSave() {
        assignmentPage()
        rule.onNodeWithTag("assignment-form-auto_away_minutes").performTextClearance(); rule.onNodeWithTag("assignment-form-auto_away_minutes").performTextInput("5")
        rule.onNodeWithTag("assignment-form-save").assertIsNotEnabled()
        rule.onNodeWithText("Away after is 0 (off) or 10 to 1440 minutes.").assertIsDisplayed()
    }

    @Test fun theChatSkillIsShownAndNeverAnInput() {
        assignmentPage()
        rule.onNodeWithTag("assignment-form-chat_skill_id").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetText))
    }

    @Test fun aRecordReadAgainStartsTheFormClean() {
        var state by mutableStateOf(SpecSingletonState(assignment, 3, loaded = true))
        rule.setContent { OpendeskTheme { AssignmentPage(state, emptyList(), listOf("team1" to "Support"), true, { e, g -> log += line(e, g); null }) } }
        rule.onNodeWithTag("rule-remove-0").performClick()
        rule.onNodeWithTag("assignment-form-save").assertIsEnabled()
        state = SpecSingletonState(assignment, 4, loaded = true)
        rule.waitForIdle()
        rule.onNodeWithTag("assignment-form-save").assertIsNotEnabled()
    }

    // ---- triage ----
    private val triage = obj("""{"auto_triage":false,"fields":["priority"],"assign_after_triage":false,"threshold":0.8,"engine":{"provider":"llm"},"available":true}""")
    private fun triagePage(canWrite: Boolean = true, available: Boolean = true) = rule.setContent {
        val record = if (available) triage else JsonObject(triage + ("available" to kotlinx.serialization.json.JsonPrimitive(false)))
        OpendeskTheme { TriagePage(SpecSingletonState(record, 1, loaded = true), canWrite, { e, g -> log += line(e, g); null }) }
    }

    @Test fun thresholdIsTypedAsADecimalAndSentAsANumber() {
        triagePage()
        rule.onNodeWithTag("triage-form-threshold").performTextClearance(); rule.onNodeWithTag("triage-form-threshold").performTextInput("0.75")
        rule.onNodeWithTag("triage-form-save").assertIsEnabled().performClick(); rule.waitForIdle()
        assertEquals(listOf("threshold=Real(value=0.75)@1"), log)
    }

    @Test fun aThresholdOutOfRangeStopsTheSave() {
        triagePage()
        rule.onNodeWithTag("triage-form-threshold").performTextClearance(); rule.onNodeWithTag("triage-form-threshold").performTextInput("0.2")
        rule.onNodeWithTag("triage-form-save").assertIsNotEnabled()
    }

    @Test fun anUnavailableEngineOffersNoSwitch() {
        triagePage(available = false)
        rule.onNodeWithTag("triage-unavailable").assertIsDisplayed()
        rule.onNodeWithTag("triage-form-save").assertDoesNotExist()
        rule.onNodeWithTag("triage-form-auto_triage").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }

    @Test fun theFieldsAreChipsOfTheFourAndSentWhole() {
        triagePage()
        rule.onNodeWithTag("triage-form-fields-team").performClick()
        rule.onNodeWithTag("triage-form-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("fields=Multi(values=[priority, team])@1"), log)
    }

    // ---- automations ----
    private val auto = obj("""{"id":"a1","name":"Tag billing","trigger":"ticket_created","conditions":[{"field":"subject","op":"contains","value":"inv‮oice"}],"actions":[{"type":"add_tag","value":"billing"},{"type":"send_reply","value":"${"x".repeat(500)}"}],"enabled":true,"position":0,"run_count":4}""")
    private fun automations(state: SpecListState = SpecListState(listOf(auto), loaded = true), canWrite: Boolean = true) = rule.setContent {
        OpendeskTheme {
            AutomationsPage(state, canWrite, ListActions(
                open = { log += "open:$it" }, close = { log += "close" }, save = { e -> log += "save:" + line(e, 0); null }, change = { id, e -> log += "change:$id:" + line(e, 0); null },
                delete = { log += "delete:$it"; null }, move = { _, _ -> null },
            ), { log += "web" })
        }
    }

    @Test fun aRuleSummaryIsPlainBoundedText() {
        val lines = ruleSummary(auto)
        assertEquals("If subject contains invoice", lines[0])
        assertEquals("Then add tag billing", lines[1])
        assertTrue("one long value is cut", lines[2].length <= 82 && lines[2].endsWith("…"))
        val many = obj("""{"conditions":[],"actions":[${(1..9).joinToString(",") { """{"type":"add_note","value":"$it"}""" }}]}""")
        assertEquals(7, ruleSummary(many).size); assertEquals("and 3 more", ruleSummary(many).last())
    }

    @Test fun theListShowsTheSummaryAndOffersTheWebForRules() {
        automations()
        rule.onNodeWithTag("automation-a1-rule-0").assertTextContains("If subject contains invoice")
        rule.onNodeWithTag("automation-new-web").performClick(); rule.onNodeWithTag("automation-rules-web-a1").performClick()
        assertEquals(listOf("web", "web"), log)
    }

    @Test fun theSwitchAndDeleteAreTheStoresOwnCalls() {
        automations()
        rule.onNodeWithTag("automation-toggle-a1").performClick()
        rule.onNodeWithTag("automation-delete-a1").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("change:a1:enabled=Flag(value=false)@0", "delete:a1"), log)
    }

    @Test fun theFormTakesNameWhenAndOnOnly() {
        automations(SpecListState(listOf(auto), loaded = true, open = OpenRecord("a1", 1, auto)))
        rule.onNodeWithTag("automation-form-name").performTextInput("X")
        rule.onNodeWithTag("automation-form-trigger-agent_replied").performClick()
        rule.onNodeWithTag("automation-form-conditions").assertDoesNotExist(); rule.onNodeWithTag("automation-form-actions").assertDoesNotExist()
        rule.onNodeWithTag("automation-form-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("save:name=Text(value=XTag billing), trigger=Pick(value=agent_replied)@0"), log)
    }

    @Test fun aViewerSeesNoAutomationControls() {
        automations(canWrite = false)
        for (tag in listOf("automation-new-web", "automation-edit-a1", "automation-toggle-a1", "automation-delete-a1", "automation-rules-web-a1")) rule.onNodeWithTag(tag).assertDoesNotExist()
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
    }

    // ---- business hours ----
    private val hours = Hours(false, "Europe/Berlin", Hours.WEEKDAYS.associateWith { if (it in listOf("sat", "sun")) emptyList() else listOf(OpenRange("09:00", "17:00")) }, listOf(Holiday("2026-12-25", "Christmas")))
    private fun hoursPage(canWrite: Boolean = true, state: HoursState = HoursState(hours, 2, loaded = true)) = rule.setContent {
        OpendeskTheme { BusinessHoursPage(state, canWrite, { e, g -> log += "$e@$g"; null }) }
    }

    @Test fun anEditedRangeSendsOnlyThatDay() {
        hoursPage()
        rule.onNodeWithTag("hours-mon-0-end").performTextClearance(); rule.onNodeWithTag("hours-mon-0-end").performTextInput("16:30")
        rule.onNodeWithTag("hours-save").assertIsEnabled().performClick(); rule.waitForIdle()
        assertEquals(listOf("HoursEdit(enabled=null, timezone=null, days={mon=[OpenRange(start=09:00, end=16:30)]}, holidays=null)@2"), log)
    }

    @Test fun aRangeTheServerWouldRefuseStopsTheSaveWithItsReason() {
        hoursPage()
        rule.onNodeWithTag("hours-mon-0-end").performTextClearance(); rule.onNodeWithTag("hours-mon-0-end").performTextInput("08:00")
        rule.onNodeWithTag("hours-save").assertIsNotEnabled()
        rule.onNodeWithText("On Mon, each range must end after it starts.").assertIsDisplayed()
        rule.onNodeWithTag("hours-mon-0-end").performTextClearance(); rule.onNodeWithTag("hours-mon-0-end").performTextInput("17:10")
        rule.onNodeWithText("Opening times are HH:MM on the quarter hour, like 09:00 or 17:30.").assertIsDisplayed()
    }

    @Test fun aDayTakesThreeRangesAtMost() {
        hoursPage()
        rule.onNodeWithTag("hours-mon-add").performClick(); rule.onNodeWithTag("hours-mon-add").performClick()
        rule.onNodeWithTag("hours-mon-add").assertDoesNotExist()
        rule.onNodeWithTag("hours-mon-2-start").assertIsDisplayed()
    }

    @Test fun aClosedDayCanBeOpenedAndAnOpenOneClosed() {
        hoursPage()
        rule.onNodeWithTag("hours-sat-closed").assertIsDisplayed()
        rule.onNodeWithTag("hours-sat-add").performClick()
        rule.onNodeWithTag("hours-sun-closed").assertIsDisplayed()
        rule.onNodeWithTag("hours-fri-0-remove").performClick()
        rule.onNodeWithTag("hours-fri-closed").assertIsDisplayed()
        rule.onNodeWithTag("hours-save").assertIsEnabled().performClick(); rule.waitForIdle()
        assertTrue(log.single().contains("days={sat=[OpenRange(start=09:00, end=17:00)], fri=[]}"))
    }

    @Test fun aHolidayNeedsAnIsoDate() {
        hoursPage()
        rule.onNodeWithTag("holiday-add").performClick()
        rule.onNodeWithTag("holiday-1-date").performTextInput("1.1.2027")
        rule.onNodeWithTag("hours-save").assertIsNotEnabled()
        rule.onNodeWithText("Holiday dates are YYYY-MM-DD.").assertIsDisplayed()
    }

    @Test fun theTimeZoneCanBeTypedOrTakenFromThePhone() {
        hoursPage()
        rule.onNodeWithTag("hours-timezone").performTextClearance(); rule.onNodeWithTag("hours-timezone").performTextInput("Mars/Base")
        rule.onNodeWithTag("hours-save").assertIsNotEnabled()
        rule.onNodeWithTag("hours-timezone-phone").performClick()
        rule.onNodeWithTag("hours-save").assertIsEnabled()
    }

    @Test fun aViewerReadsTheHoursAndSeesNoInputs() {
        hoursPage(canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        rule.onNodeWithTag("hours-save").assertDoesNotExist(); rule.onNodeWithTag("hours-mon-add").assertDoesNotExist(); rule.onNodeWithTag("holiday-add").assertDoesNotExist()
        rule.onNodeWithTag("hours-mon-0").assertIsDisplayed()
    }

    @Test fun aRecordReadAgainStartsTheHoursFormClean() {
        var state by mutableStateOf(HoursState(hours, 2, loaded = true))
        rule.setContent { OpendeskTheme { BusinessHoursPage(state, true, { _, _ -> null }) } }
        rule.onNodeWithTag("hours-mon-0-end").performTextClearance(); rule.onNodeWithTag("hours-mon-0-end").performTextInput("16:00")
        rule.onNodeWithTag("hours-save").assertIsEnabled()
        state = HoursState(hours, 3, loaded = true); rule.waitForIdle()
        rule.onNodeWithTag("hours-save").assertDoesNotExist() // clean again: the save bar is gone
    }

    // S6: the decimal box follows the record, not the text typed before the record was read again.
    @Test fun aThresholdBoxFollowsARecordThatWasRoundedOrReadAgain() {
        var state by mutableStateOf(SpecSingletonState(triage, 1, loaded = true))
        rule.setContent { OpendeskTheme { TriagePage(state, true, { _, _ -> null }) } }
        rule.onNodeWithTag("triage-form-threshold").performTextClearance(); rule.onNodeWithTag("triage-form-threshold").performTextInput("0.755")
        rule.onNodeWithTag("triage-form-save").assertIsEnabled()
        // The server rounded it and the record came back with a new generation.
        state = SpecSingletonState(JsonObject(triage + ("threshold" to kotlinx.serialization.json.JsonPrimitive(0.76))), 2, loaded = true)
        rule.waitForIdle()
        rule.onNodeWithTag("triage-form-threshold").assertTextContains("0.76", substring = true)
        rule.onNodeWithTag("triage-form-save").assertIsNotEnabled()
    }

    // N4: the engine row says which engine.
    @Test fun theEngineRowShowsItsProvider() {
        triagePage()
        rule.onNodeWithText("llm").assertIsDisplayed()
    }

    // N8: an untouched part of the hours never blocks a save.
    @Test fun aHolidayNameTheServerAcceptedDoesNotBlockEditingADay() {
        val emoji = "\uD83C\uDF84".repeat(60) // 60 characters, 120 UTF-16 units: fine for the server
        val odd = hours.copy(holidays = listOf(Holiday("2026-12-25", emoji)))
        rule.setContent { OpendeskTheme { BusinessHoursPage(HoursState(odd, 2, loaded = true), true, { e, g -> log += "$e@$g"; null }) } }
        rule.onNodeWithTag("hours-mon-0-end").performTextClearance(); rule.onNodeWithTag("hours-mon-0-end").performTextInput("16:00")
        rule.onNodeWithTag("hours-save").assertIsEnabled()
    }
}
