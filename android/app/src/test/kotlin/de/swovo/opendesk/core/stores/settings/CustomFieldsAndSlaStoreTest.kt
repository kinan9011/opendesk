package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun option(id: String?, label: String, color: String? = null) = buildJsonObject { if (id != null) put("id", id); put("label", label); if (color != null) put("color", color) }

/** Custom fields on the Inbox server model (`InboxServer`, from `fields.go`). */
class CustomFieldsStoreTest : StoreTestBase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var role = Role.Admin
    private val server = InboxServer(desk)
    private fun store(): CustomFieldsStore = CustomFieldsStore(desk.client, bound, Gate { role }, scope).also { runBlocking { it.load() } }
    private fun ids(s: SpecListStore) = s.state.value.items.map { it["id"]!!.jsonPrimitive.content }
    private fun last() = server.writes.last()

    @Test fun theListsAreOfTheirOwnEntity() = runBlocking {
        server.seedField("f1", "ticket", "Plan", "text"); server.seedField("f2", "contact", "Birthday", "date")
        val s = store()
        assertEquals(listOf("f1"), ids(s.of("ticket")!!)); assertEquals(listOf("f2"), ids(s.of("contact")!!)); assertTrue(ids(s.of("company")!!).isEmpty())
    }

    @Test fun aPatchNeverCarriesTypeEntityOrKey() = runBlocking {
        server.seedField("f1", "ticket", "Plan", "text")
        val s = store().of("ticket")!!
        val line = s.change("f1", mapOf("type" to FieldValue.Pick("number"), "entity" to FieldValue.Pick("contact"), "key" to FieldValue.Text("other")))
        assertNull(line)
        assertTrue("create-only keys are not editable: nothing was sent", server.writes.isEmpty() && desk.requests("PATCH /v1/custom-fields/f1").isEmpty())
        assertNull(s.change("f1", mapOf("name" to FieldValue.Text("Plan name"))))
        assertEquals("""{"name":"Plan name"}""", last().substringAfter("/v1/custom-fields/f1 "))
    }

    @Test fun optionsAreSentWholeWithTheirIdsKept() = runBlocking {
        server.seedField("f1", "ticket", "Tier", "select", options = listOf(Triple("gold", "Gold", "amber"), Triple("silver", "Silver", "gray")))
        val s = store().of("ticket")!!
        val items = s.state.value.items.single()["options"]!!.jsonArray.map { it.jsonObject }
        // Rename the first, keep the second as it is, add a third without an id.
        val edited = listOf(JsonObject(items[0] + ("label" to JsonPrimitive("Golden"))), items[1], option(null, "Bronze", "orange"))
        assertNull(s.change("f1", mapOf("options" to FieldValue.Records(edited))))
        assertEquals(1, desk.requests("GET /v1/custom-fields/f1").size)
        val sent = Json.parseToJsonElement(last().substringAfter("/v1/custom-fields/f1 ")).jsonObject["options"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("gold", "silver", null), sent.map { it["id"]?.jsonPrimitive?.content })
        assertEquals(listOf("gold", "silver", "bronze"), server.fields["f1"]!!["options"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
    }

    @Test fun aWholeCollectionIsNeverSentOverSomeoneElsesEdit() = runBlocking {
        server.seedField("f1", "ticket", "Tier", "select", options = listOf(Triple("gold", "Gold", "amber")))
        val s = store().of("ticket")!!
        s.open("f1")
        server.fields["f1"] = JsonObject(server.fields["f1"]!! + ("options" to JsonArray(listOf(option("gold", "Gold", "amber"), option("silver", "Silver", "gray")))))
        assertEquals(SettingsText.CHANGED, s.save(mapOf("options" to FieldValue.Records(listOf(option("gold", "Golden", "amber"))))))
        assertTrue("the other person's second option is still there", server.writes.isEmpty() && server.fields["f1"]!!["options"]!!.jsonArray.size == 2)
    }

    @Test fun requiredOnSolveIsOfferedForTicketFieldsOnly() = runBlocking {
        server.seedField("f1", "contact", "Birthday", "date")
        val s = store()
        assertEquals("Required on solve is for ticket fields only.", s.of("contact")!!.change("f1", mapOf("required_on_solve" to FieldValue.Flag(true))))
        assertTrue(server.writes.isEmpty())
        server.seedField("f2", "ticket", "Plan", "text"); s.load()
        assertNull(s.of("ticket")!!.change("f2", mapOf("required_on_solve" to FieldValue.Flag(true))))
    }

    @Test fun optionsOnlyForSelectTypes() = runBlocking {
        server.seedField("f1", "ticket", "Plan", "text")
        val s = store().of("ticket")!!
        assertEquals("Only select fields have options.", s.change("f1", mapOf("options" to FieldValue.Records(listOf(option(null, "A"))))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aCreateCarriesTheEntityOfItsTabAndOnlyWhatWasSet() = runBlocking {
        val s = store().of("company")!!
        s.open(null)
        assertNull(s.save(mapOf("name" to FieldValue.Text(" Region "), "type" to FieldValue.Pick("select"), "options" to FieldValue.Records(listOf(option(null, "North"), option(null, "South", "teal"))), "description" to FieldValue.Text(""))))
        val body = Json.parseToJsonElement(last().substringAfter("/v1/custom-fields ")).jsonObject
        assertEquals(setOf("entity", "name", "type", "options"), body.keys)
        assertEquals("company", body["entity"]!!.jsonPrimitive.content)
        assertEquals("a field the server made", "region", server.fields.values.single()["key"]!!.jsonPrimitive.content)
    }

    @Test fun aCreateNeedsANameAndAType() = runBlocking {
        val s = store().of("ticket")!!
        s.open(null)
        assertEquals("Name is needed.", s.save(mapOf("type" to FieldValue.Pick("text"))))
        assertEquals("Choose Type.", s.save(mapOf("name" to FieldValue.Text("Plan"))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun createKeyFollowsTheBody() = runBlocking {
        val s = store().of("ticket")!!
        s.open(null)
        server.failNext = 500 to "internal"
        assertNotNull(s.save(mapOf("name" to FieldValue.Text("Plan"), "type" to FieldValue.Pick("text"))))
        assertNull(s.save(mapOf("name" to FieldValue.Text("Plan"), "type" to FieldValue.Pick("text"))))
        val keys = desk.requests("POST /v1/custom-fields").map { it.headers["Idempotency-Key"] }
        assertEquals(keys[0], keys[1])
        s.open(null)
        assertNull(s.save(mapOf("name" to FieldValue.Text("Other"), "type" to FieldValue.Pick("text"))))
        assertNotEquals(keys[1], desk.requests("POST /v1/custom-fields").last().headers["Idempotency-Key"])
    }

    @Test fun reorderCarriesTheEntityAndEveryIdOfItsTab() = runBlocking {
        server.seedField("f1", "ticket", "A", "text"); server.seedField("f2", "ticket", "B", "text"); server.seedField("f3", "contact", "C", "text")
        val s = store().of("ticket")!!
        assertNull(s.move("f2", -1))
        val body = Json.parseToJsonElement(desk.requests("POST /v1/custom-fields/reorder").single().let { it.body!!.utf8() }).jsonObject
        assertEquals("ticket", body["entity"]!!.jsonPrimitive.content)
        assertEquals(listOf("f2", "f1"), body["ids"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("f2", "f1"), ids(s))
    }

    @Test fun anOptionTheServerWouldRefuseNeverLeavesTheStore() = runBlocking {
        server.seedField("f1", "ticket", "Tier", "select")
        val s = store().of("ticket")!!
        assertEquals("Every option needs a name.", s.change("f1", mapOf("options" to FieldValue.Records(listOf(option(null, "  "))))))
        assertEquals("An option's colour is not in the list.", s.change("f1", mapOf("options" to FieldValue.Records(listOf(option(null, "A", "magenta"))))))
        assertEquals("An option's id is not in the right form.", s.change("f1", mapOf("options" to FieldValue.Records(listOf(option("Has Space", "A"))))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aViewerOrAnAgentIsNeverOfferedAWriteAndNothingIsSent() = runBlocking {
        role = Role.Viewer
        server.seedField("f1", "ticket", "Plan", "text")
        val s = store().of("ticket")!!
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.change("f1", mapOf("name" to FieldValue.Text("X"))))
        assertEquals(RefusalText.Write, s.delete("f1"))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aGoneFieldLeavesTheList() = runBlocking {
        server.seedField("f1", "ticket", "Plan", "text")
        val s = store().of("ticket")!!
        server.fields.remove("f1")
        assertEquals(SettingsText.GONE, s.change("f1", mapOf("name" to FieldValue.Text("X"))))
        assertTrue(ids(s).isEmpty())
    }
}

/** SLA policies on the Inbox server model (`InboxServer`, from `settings.go`). */
class SlaStoreTest : StoreTestBase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var role = Role.Admin
    private val server = InboxServer(desk)
    private fun store(): SpecListStore = SpecListStore(desk.client, bound, Gate { role }, scope, InboxSpecs.sla).also { runBlocking { it.load() } }
    private fun last() = server.writes.last()

    @Test fun anyPriorityIsNullAndAPriorityIsAString() = runBlocking {
        server.seedSla("s1", "Urgent first", priority = "urgent")
        val s = store()
        assertNull(s.change("s1", mapOf("priority" to FieldValue.Pick(null))))
        assertEquals("""{"priority":null}""", last().substringAfter("/v1/sla-policies/s1 "))
        assertNull(s.change("s1", mapOf("priority" to FieldValue.Pick("high"))))
        assertEquals("""{"priority":"high"}""", last().substringAfter("/v1/sla-policies/s1 "))
    }

    @Test fun minutesAreIntegersInRange() = runBlocking {
        server.seedSla("s1", "Standard")
        val s = store()
        assertEquals("First response must be between 1 and 525600.", s.change("s1", mapOf("first_response_minutes" to FieldValue.Whole(0))))
        assertEquals("Resolution must be between 1 and 525600.", s.change("s1", mapOf("resolution_minutes" to FieldValue.Whole(525_601))))
        assertEquals("First response is needed.", s.change("s1", mapOf("first_response_minutes" to FieldValue.Whole(null))))
        assertTrue(server.writes.isEmpty())
        assertNull(s.change("s1", mapOf("first_response_minutes" to FieldValue.Whole(525_600))))
        assertEquals("""{"first_response_minutes":525600}""", last().substringAfter("/v1/sla-policies/s1 "))
    }

    @Test fun theSwitchSendsOnlyEnabled() = runBlocking {
        server.seedSla("s1", "Standard")
        val s = store()
        assertNull(s.change("s1", mapOf("enabled" to FieldValue.Flag(false), "name" to FieldValue.Text("Standard"))))
        assertEquals("""{"enabled":false}""", last().substringAfter("/v1/sla-policies/s1 "))
    }

    @Test fun teamAnyIsNullOnlyWhenChanged() = runBlocking {
        server.seedSla("s1", "Standard", team = "team1")
        val s = store()
        assertNull("untouched: nothing", s.change("s1", emptyMap()))
        assertTrue(server.writes.isEmpty())
        assertNull(s.change("s1", mapOf("team_id" to FieldValue.Pick(null))))
        assertEquals("""{"team_id":null}""", last().substringAfter("/v1/sla-policies/s1 "))
        assertNull(s.change("s1", mapOf("team_id" to FieldValue.Pick("team1"))))
        assertEquals("""{"team_id":"team1"}""", last().substringAfter("/v1/sla-policies/s1 "))
    }

    @Test fun aTeamTheServerDoesNotKnowIsShownAsItsOwnLine() = runBlocking {
        server.seedSla("s1", "Standard")
        val s = store()
        val line = s.change("s1", mapOf("team_id" to FieldValue.Pick("gone-team")))
        assertEquals("team_id is not a team of this workspace", line)
        assertEquals("the policy is as it was", JsonNull, s.state.value.items.single()["team_id"])
    }

    @Test fun aCreateNeedsANameAndBothTimes() = runBlocking {
        val s = store()
        s.open(null)
        assertEquals("Name is needed.", s.save(mapOf("first_response_minutes" to FieldValue.Whole(30), "resolution_minutes" to FieldValue.Whole(60))))
        assertEquals("First response is needed.", s.save(mapOf("name" to FieldValue.Text("Std"), "resolution_minutes" to FieldValue.Whole(60))))
        assertNull(s.save(mapOf("name" to FieldValue.Text("Std"), "first_response_minutes" to FieldValue.Whole(30), "resolution_minutes" to FieldValue.Whole(60), "enabled" to FieldValue.Flag(false))))
        assertEquals("""{"name":"Std","first_response_minutes":30,"resolution_minutes":60,"enabled":false}""", last().substringAfter("/v1/sla-policies "))
        assertEquals(1, s.state.value.items.size)
    }

    @Test fun deleteIsA204AndAGonePolicyLeavesTheList() = runBlocking {
        server.seedSla("s1", "A"); server.seedSla("s2", "B")
        val s = store()
        assertNull(s.delete("s1"))
        server.sla.remove("s2")
        assertEquals(SettingsText.GONE, s.change("s2", mapOf("enabled" to FieldValue.Flag(false))))
        assertTrue(s.state.value.items.isEmpty())
    }

    @Test fun anAgentIsNeverOfferedAWriteAndNothingIsSent() = runBlocking {
        role = Role.Agent
        server.seedSla("s1", "A")
        val s = store()
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.change("s1", mapOf("enabled" to FieldValue.Flag(false))))
        assertTrue(server.writes.isEmpty())
    }

    // M1: the server starts a policy on; a create that does not say otherwise makes one that is on (the form draws it on).
    @Test fun aCreateThatDoesNotMentionOnMakesAPolicyThatIsOn() = runBlocking {
        val s = store()
        s.open(null)
        assertNull(s.save(mapOf("name" to FieldValue.Text("Std"), "first_response_minutes" to FieldValue.Whole(30), "resolution_minutes" to FieldValue.Whole(60))))
        assertEquals(true, (server.sla.values.single()["enabled"] as JsonPrimitive).content.toBoolean())
        assertEquals("""{"name":"Std","first_response_minutes":30,"resolution_minutes":60}""", last().substringAfter("/v1/sla-policies "))
    }
}
