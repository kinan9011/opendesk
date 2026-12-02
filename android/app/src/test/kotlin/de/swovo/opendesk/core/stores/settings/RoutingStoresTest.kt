package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun rule(type: String, id: String, mode: String) = buildJsonObject { put("target_type", type); put("target_id", id); put("mode", mode) }

/** Assignment and triage on the Inbox server model (`InboxServer`, from `routing.go`). */
class AssignmentAndTriageStoreTest : StoreTestBase() {
    private var role = Role.Admin
    private val server = InboxServer(desk)
    private fun assignment() = SpecSingletonStore(desk.client, bound, Gate { role }, InboxSpecs.assignment).also { runBlocking { it.load() } }
    private fun triage() = SpecSingletonStore(desk.client, bound, Gate { role }, InboxSpecs.triage).also { runBlocking { it.load() } }
    private fun last() = server.writes.last()
    private fun SpecSingletonStore.gen() = state.value.generation

    @Test fun modeAloneSendsOnlyMode() = runBlocking {
        val s = assignment()
        assertNull(s.change(mapOf("mode" to FieldValue.Pick("round_robin"), "chat_mode" to FieldValue.Pick("none"), "auto_away_minutes" to FieldValue.Whole(0)), s.gen()))
        assertEquals("""{"mode":"round_robin"}""", last().substringAfter("/v1/assignment "))
        assertEquals("the record is what the server answered", "round_robin", (s.state.value.record!!["mode"] as JsonPrimitive).content)
    }

    @Test fun rulesAreSentWholeFromAFreshRead() = runBlocking {
        val s = assignment()
        assertNull(s.change(mapOf("rules" to FieldValue.Records(listOf(rule("mailbox", "m1", "round_robin"), rule("team", "team1", "load_balanced")))), s.gen()))
        assertEquals(1, desk.requests("GET /v1/assignment").size - 1) // the load, then one fresh read before the replacement
        assertEquals("""{"rules":[{"target_type":"mailbox","target_id":"m1","mode":"round_robin"},{"target_type":"team","target_id":"team1","mode":"load_balanced"}]}""", last().substringAfter("/v1/assignment "))
    }

    @Test fun aRuleListSomeoneElseChangedIsNotOverwritten() = runBlocking {
        val s = assignment()
        server.assignment = JsonObject(server.assignment + ("rules" to JsonArray(listOf(rule("team", "team1", "none")))))
        assertEquals(SettingsText.CHANGED, s.change(mapOf("rules" to FieldValue.Records(listOf(rule("mailbox", "m1", "none")))), s.gen()))
        assertTrue(server.writes.isEmpty())
        assertEquals("the form is seeded again from what is there", 1, (s.state.value.record!!["rules"] as JsonArray).size)
    }

    @Test fun oneRuleOnlyPerTarget() = runBlocking {
        val s = assignment()
        assertEquals("Each mailbox and team takes one rule.", s.change(mapOf("rules" to FieldValue.Records(listOf(rule("team", "team1", "none"), rule("team", "team1", "round_robin")))), s.gen()))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun autoAwayRefusesTheGapFrom1To9() = runBlocking {
        val s = assignment()
        assertEquals("Away after is 0 (off) or 10 to 1440 minutes.", s.change(mapOf("auto_away_minutes" to FieldValue.Whole(5)), s.gen()))
        assertNull(s.change(mapOf("auto_away_minutes" to FieldValue.Whole(10)), s.gen()))
        assertEquals("""{"auto_away_minutes":10}""", last().substringAfter("/v1/assignment "))
    }

    @Test fun theChatSkillIsNeverSent() = runBlocking {
        val s = assignment()
        assertNull(s.change(mapOf("chat_skill_id" to FieldValue.Text("skill-1")), s.gen()))
        assertTrue(server.writes.isEmpty() && desk.requests("PATCH /v1/assignment").isEmpty())
    }

    @Test fun aTargetTheServerDoesNotKnowIsShownAsItsOwnLineAndNothingChanges() = runBlocking {
        val s = assignment()
        assertEquals("target_id is not a team of this workspace", s.change(mapOf("rules" to FieldValue.Records(listOf(rule("team", "nope", "none")))), s.gen()))
        assertEquals(0, (s.state.value.record!!["rules"] as JsonArray).size)
    }

    @Test fun aFormOfAnEarlierRecordIsRefused() = runBlocking {
        val s = assignment()
        val old = s.gen()
        s.load()
        assertEquals(SettingsText.CHANGED, s.change(mapOf("mode" to FieldValue.Pick("round_robin")), old))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun anAgentIsNeverOfferedAWriteAndNothingIsSent() = runBlocking {
        role = Role.Agent
        val s = assignment()
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.change(mapOf("mode" to FieldValue.Pick("round_robin")), s.gen()))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun thresholdIsAJsonNumber() = runBlocking {
        val s = triage()
        assertNull(s.change(mapOf("threshold" to FieldValue.Real(0.75)), s.gen()))
        assertEquals("""{"threshold":0.75}""", last().substringAfter("/v1/triage "))
        assertEquals("out of range is refused before it is sent", "Confidence needed to apply (0.5 to 0.99) must be between 0.5 and 0.99.", s.change(mapOf("threshold" to FieldValue.Real(1.0)), s.gen()))
        assertEquals(1, server.writes.size)
    }

    @Test fun fieldsAreASubsetOfTheFourAndSentWhole() = runBlocking {
        val s = triage()
        assertNull(s.change(mapOf("fields" to FieldValue.Multi(listOf("priority", "team"))), s.gen()))
        assertEquals("""{"fields":["priority","team"]}""", last().substringAfter("/v1/triage "))
        assertEquals(1, desk.requests("GET /v1/triage").size - 1)
        assertEquals("Choose What triage may set from the list.", s.change(mapOf("fields" to FieldValue.Multi(listOf("priority", "sentiment"))), s.gen()))
    }

    @Test fun switchesSendOnlyTheirOwnKey() = runBlocking {
        val s = triage()
        assertNull(s.change(mapOf("auto_triage" to FieldValue.Flag(true), "assign_after_triage" to FieldValue.Flag(false)), s.gen()))
        assertEquals("""{"auto_triage":true}""", last().substringAfter("/v1/triage "))
    }
}

/** Business hours on the Inbox server model (`PUT` replaces the whole object). */
class BusinessHoursStoreTest : StoreTestBase() {
    private var role = Role.Admin
    private val server = InboxServer(desk)
    private fun store() = BusinessHoursStore(desk.client, bound, Gate { role }).also { runBlocking { it.load() } }
    private fun r(a: String, b: String) = OpenRange(a, b)

    @Test fun theWholeObjectIsSentFromAFreshRead() = runBlocking {
        val s = store()
        assertNull(s.save(HoursEdit(days = mapOf("mon" to listOf(r("08:00", "12:00"), r("13:00", "17:30")))), s.state.value.generation))
        val sent = server.hours
        assertEquals(setOf("enabled", "timezone", "schedule", "holidays"), sent.keys)
        assertEquals(7, (sent["schedule"] as JsonObject).size)
        assertEquals(2, ((sent["schedule"] as JsonObject)["mon"] as JsonArray).size)
        assertEquals("the other days are as they were", 1, ((sent["schedule"] as JsonObject)["tue"] as JsonArray).size)
        assertEquals(1, desk.requests("GET /v1/business-hours").size - 1)
    }

    @Test fun aRangeNeedsTheServersPatternAndStartBeforeEnd() = runBlocking {
        val s = store(); val g = s.state.value.generation
        assertEquals("Opening times are HH:MM on the quarter hour, like 09:00 or 17:30.", s.save(HoursEdit(days = mapOf("mon" to listOf(r("9:00", "17:00")))), g))
        assertEquals("Opening times are HH:MM on the quarter hour, like 09:00 or 17:30.", s.save(HoursEdit(days = mapOf("mon" to listOf(r("09:10", "17:00")))), g))
        assertEquals("On Mon, each range must end after it starts.", s.save(HoursEdit(days = mapOf("mon" to listOf(r("17:00", "09:00")))), g))
        assertEquals("On Mon, opening ranges overlap.", s.save(HoursEdit(days = mapOf("mon" to listOf(r("09:00", "12:00"), r("11:45", "17:00")))), g))
        assertTrue("nothing was put", server.writes.isEmpty())
        assertNull(s.save(HoursEdit(days = mapOf("sun" to listOf(r("00:00", "24:00")))), g))
    }

    @Test fun threeRangesAtMost() = runBlocking {
        val s = store()
        assertEquals("At most 3 opening ranges a day.", s.save(HoursEdit(days = mapOf("mon" to listOf(r("01:00", "02:00"), r("03:00", "04:00"), r("05:00", "06:00"), r("07:00", "08:00")))), s.state.value.generation))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun holidaysAtMost100AndDatesAreIsoDays() = runBlocking {
        val s = store(); val g = s.state.value.generation
        assertEquals("Holiday dates are YYYY-MM-DD.", s.save(HoursEdit(holidays = listOf(Holiday("2026-13-01", "x"))), g))
        assertEquals("Holiday dates are YYYY-MM-DD.", s.save(HoursEdit(holidays = listOf(Holiday("1.1.2026", "x"))), g))
        assertEquals("At most 100 holidays.", s.save(HoursEdit(holidays = List(101) { Holiday("2026-01-%02d".format(it % 28 + 1), "h") }), g))
        assertEquals("Holiday names are up to 100 characters, without markup.", s.save(HoursEdit(holidays = listOf(Holiday("2026-12-25", "<b>x"))), g))
        assertTrue(server.writes.isEmpty())
        assertNull(s.save(HoursEdit(holidays = listOf(Holiday("2026-12-25", "Christmas"))), g))
    }

    @Test fun aTimeZoneThatIsNotOneIsRefusedBeforeItIsSent() = runBlocking {
        val s = store()
        assertEquals("Use a time zone like Europe/Berlin.", s.save(HoursEdit(timezone = "Mars/Base"), s.state.value.generation))
        assertNull(s.save(HoursEdit(timezone = "Europe/Berlin"), s.state.value.generation))
        assertEquals("Europe/Berlin", s.state.value.hours!!.timezone)
    }

    // Round 2 D (NIT-5): only a name of the zone database is a time zone; offsets and "Z" are refused as the server refuses them (time.LoadLocation).
    @Test fun offsetsAndOtherNonZoneNamesAreRefusedLocallyAndByTheModelServer() = runBlocking {
        val s = store()
        for (bad in listOf("+02:00", "Z", "UTC+2", "GMT+02:00", "Local", "europe/berlin", "")) {
            assertEquals("'$bad' is not a zone", "Use a time zone like Europe/Berlin.", s.save(HoursEdit(timezone = bad), s.state.value.generation))
        }
        assertTrue("none of them was sent", server.writes.isEmpty())
        for (good in listOf("Europe/Berlin", "UTC", "America/New_York")) assertNull(good, s.save(HoursEdit(timezone = good), s.state.value.generation))
        assertEquals("America/New_York", s.state.value.hours!!.timezone)
        // The model server refuses the same names with 422, so the two cannot drift apart unnoticed.
        for (bad in listOf("+02:00", "Z", "UTC+2")) {
            val current = s.state.value.hours!!
            val body = kotlinx.serialization.json.buildJsonObject { put("enabled", current.enabled); put("timezone", bad); put("schedule", kotlinx.serialization.json.buildJsonObject { }); put("holidays", kotlinx.serialization.json.JsonArray(emptyList())) }
            val err = runCatching { runBlocking { desk.client.put<kotlinx.serialization.json.JsonObject>("v1/business-hours", body, bound.scope) } }.exceptionOrNull()
            assertEquals("the model server refuses '$bad'", 422, (err as? de.swovo.opendesk.core.net.ApiError.Problem)?.status)
        }
    }

    @Test fun aChangeFromAnotherDeviceIsNotErased() = runBlocking {
        val s = store(); val g = s.state.value.generation
        // Another device adds a holiday after this form was opened; the person only edits Monday.
        server.hours = JsonObject(server.hours + ("holidays" to JsonArray(listOf(buildJsonObject { put("date", "2026-12-25"); put("name", "Christmas") }))))
        assertNull(s.save(HoursEdit(days = mapOf("mon" to listOf(r("10:00", "16:00")))), g))
        assertEquals("the holiday is still there", 1, (server.hours["holidays"] as JsonArray).size)
    }

    @Test fun aTouchedPartThatChangedMeanwhileIsRefused() = runBlocking {
        val s = store(); val g = s.state.value.generation
        server.hours = JsonObject(server.hours + ("holidays" to JsonArray(listOf(buildJsonObject { put("date", "2026-12-25"); put("name", "Christmas") }))))
        assertEquals(SettingsText.CHANGED, s.save(HoursEdit(holidays = listOf(Holiday("2026-12-24", "Eve"))), g))
        assertTrue(server.writes.isEmpty())
        assertEquals("seeded again from what is there", 1, s.state.value.hours!!.holidays.size)
    }

    @Test fun aFormOfAnEarlierRecordIsRefused() = runBlocking {
        val s = store(); val old = s.state.value.generation
        s.load()
        assertEquals(SettingsText.CHANGED, s.save(HoursEdit(enabled = true), old))
    }

    @Test fun anAgentIsNeverOfferedAWriteAndNothingIsSent() = runBlocking {
        role = Role.Agent
        val s = store()
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.save(HoursEdit(enabled = true), s.state.value.generation))
        assertTrue(server.writes.isEmpty())
    }

    // N8: the name is counted in characters, and only what was touched is checked.
    @Test fun aNameOfSixtyEmojiIsFineAndAnUntouchedOddValueNeverBlocks() = runBlocking {
        val emoji = "\uD83C\uDF84".repeat(60)
        server.hours = JsonObject(server.hours + ("holidays" to JsonArray(listOf(buildJsonObject { put("date", "2026-12-25"); put("name", emoji) }))))
        val s = store()
        assertNull("editing Monday is not blocked by a holiday nobody touched", s.save(HoursEdit(days = mapOf("mon" to listOf(r("10:00", "16:00")))), s.state.value.generation))
        assertNull("and the same name, touched, is within the server's 100 characters", s.save(HoursEdit(holidays = listOf(Holiday("2026-12-25", emoji + " "))), s.state.value.generation))
        assertEquals("Holiday names are up to 100 characters, without markup.", s.save(HoursEdit(holidays = listOf(Holiday("2026-12-25", "x".repeat(101)))), s.state.value.generation))
    }

    // N8: the rules apply to what was changed; a value the server holds that the client would not accept does not block saving something else.
    @Test fun onlyTheTouchedPartsAreChecked() {
        val odd = Hours(false, "Europe/Berlin", Hours.WEEKDAYS.associateWith { if (it == "tue") listOf(OpenRange("09:10", "10:00")) else emptyList() }, emptyList())
        assertNull("monday was changed, tuesday was not", Hours.problem(odd, HoursEdit(days = mapOf("mon" to emptyList()))))
        assertNull("a time zone nobody touched is not asked for", Hours.problem(odd.copy(timezone = "Mars/Base"), HoursEdit(days = mapOf("mon" to emptyList()))))
        assertNotNull("tuesday, touched, is checked", Hours.problem(odd, HoursEdit(days = mapOf("tue" to listOf(OpenRange("09:10", "10:00"))))))
        assertNotNull("with nothing said, everything is", Hours.problem(odd))
        assertNotNull(Hours.problem(odd.copy(timezone = "Mars/Base"), HoursEdit(timezone = "Mars/Base")))
    }
}

/** Automations on the Inbox server model: the rules themselves never come from the phone. */
class AutomationsStoreTest : StoreTestBase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var role = Role.Admin
    private val server = InboxServer(desk)
    private fun store() = SpecListStore(desk.client, bound, Gate { role }, scope, InboxSpecs.automations).also { runBlocking { it.load() } }
    private fun last() = server.writes.last()

    @Test fun theSwitchSendsOnlyEnabled() = runBlocking {
        server.seedAutomation("a1", "Tag billing")
        val s = store()
        assertNull(s.change("a1", mapOf("enabled" to FieldValue.Flag(false), "name" to FieldValue.Text("Tag billing"))))
        assertEquals("""{"enabled":false}""", last().substringAfter("/v1/automations/a1 "))
        assertEquals(false, (s.state.value.items.single()["enabled"] as JsonPrimitive).content.toBoolean())
    }

    @Test fun renameSendsOnlyName() = runBlocking {
        server.seedAutomation("a1", "Tag billing")
        val s = store()
        assertNull(s.change("a1", mapOf("name" to FieldValue.Text(" Tag invoices "))))
        assertEquals("""{"name":"Tag invoices"}""", last().substringAfter("/v1/automations/a1 "))
    }

    @Test fun conditionsAndActionsAreNeverInABody() = runBlocking {
        server.seedAutomation("a1", "Tag billing", conditions = listOf("subject" to "invoice"))
        val s = store()
        assertNull(s.change("a1", mapOf("conditions" to FieldValue.Records(emptyList()), "actions" to FieldValue.Records(emptyList()))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun leavingCallEndedWithCallConditionsIsNotOffered() = runBlocking {
        server.seedAutomation("a1", "After call", trigger = "call_ended", conditions = listOf("call_outcome" to "missed"))
        val s = store()
        assertEquals("This automation has call conditions, which need the call ended trigger.", s.change("a1", mapOf("trigger" to FieldValue.Pick("ticket_created"))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aTriggerTheActionsDoNotAllowIsRefusedBeforeItIsSent() = runBlocking {
        server.seedAutomation("a1", "Procedure", trigger = "ticket_created", actions = listOf("run_procedure"))
        server.seedAutomation("a2", "Merge", trigger = "ticket_created", actions = listOf("merge_into_open_ticket"))
        val s = store()
        assertEquals("This automation runs a procedure, which doesn't work when a ticket is updated.", s.change("a1", mapOf("trigger" to FieldValue.Pick("ticket_updated"))))
        assertEquals("This automation merges tickets, which only works when a ticket is created.", s.change("a2", mapOf("trigger" to FieldValue.Pick("agent_replied"))))
        assertTrue(server.writes.isEmpty())
        assertNull(s.change("a1", mapOf("trigger" to FieldValue.Pick("agent_replied"))))
        assertEquals("""{"trigger":"agent_replied"}""", last().substringAfter("/v1/automations/a1 "))
    }

    @Test fun aGoneAutomationLeavesTheList() = runBlocking {
        server.seedAutomation("a1", "A"); server.seedAutomation("a2", "B")
        val s = store()
        server.automations.remove("a1")
        assertEquals(SettingsText.GONE, s.change("a1", mapOf("enabled" to FieldValue.Flag(false))))
        assertEquals(listOf("a2"), s.state.value.items.map { (it["id"] as JsonPrimitive).content })
    }

    @Test fun deleteIsA204AndAViewerIsNeverOfferedAWrite() = runBlocking {
        server.seedAutomation("a1", "A")
        val s = store()
        role = Role.Agent
        assertFalse(s.canWrite()); assertEquals(RefusalText.Write, s.delete("a1")); assertTrue(server.writes.isEmpty())
        role = Role.Admin
        assertNull(s.delete("a1"))
        assertTrue(s.state.value.items.isEmpty())
    }
}
