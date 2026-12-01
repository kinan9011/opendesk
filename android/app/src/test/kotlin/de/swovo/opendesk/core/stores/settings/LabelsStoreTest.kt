package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.settings.FakeClipboard
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.spec.FieldValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Labels and label groups on the Inbox server model (`InboxServer`, written from `labels.go`). */
class LabelsStoreTest : StoreTestBase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var role = Role.Admin
    private val server = InboxServer(desk)
    private fun store(): LabelsStore = LabelsStore(desk.client, bound, Gate { role }, scope).also { runBlocking { it.load() } }
    private fun tagWrites() = server.writes.filter { it.contains("/v1/tags") }

    @Test fun ungroupingSendsGroupIdNull() = runBlocking {
        server.seedGroup("g1", "Area"); server.seedTag("t1", "Billing", group = "g1")
        val s = store()
        assertNull(s.tags.change("t1", mapOf("group_id" to FieldValue.Pick(null))))
        assertEquals("""{"group_id":null}""", tagWrites().single().substringAfter("/v1/tags/t1 "))
        assertEquals(JsonNull, server.tags["t1"]!!["group_id"])
        assertEquals(JsonNull, s.tags.state.value.items.single()["group_id"])
    }

    @Test fun groupingSendsTheIdAsAString() = runBlocking {
        server.seedGroup("g1", "Area"); server.seedTag("t1", "Billing")
        val s = store()
        assertNull(s.tags.change("t1", mapOf("group_id" to FieldValue.Pick("g1"))))
        assertEquals("""{"group_id":"g1"}""", tagWrites().single().substringAfter("/v1/tags/t1 "))
    }

    @Test fun renameSendsOnlyName() = runBlocking {
        server.seedTag("t1", "Billing")
        val s = store()
        assertNull(s.tags.change("t1", mapOf("name" to FieldValue.Text(" Invoices "), "color" to FieldValue.Pick("gray"), "description" to FieldValue.Text(""))))
        assertEquals("""{"name":"Invoices"}""", tagWrites().single().substringAfter("/v1/tags/t1 "))
    }

    @Test fun archiveSendsOnlyArchived() = runBlocking {
        server.seedTag("t1", "Billing")
        val s = store()
        assertNull(s.tags.change("t1", mapOf("archived" to FieldValue.Flag(true))))
        assertEquals("""{"archived":true}""", tagWrites().single().substringAfter("/v1/tags/t1 "))
        assertEquals(true, s.tags.state.value.items.single()["archived"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test fun appliesToIsSentWholeAfterAFreshRead() = runBlocking {
        server.seedTag("t1", "Billing", appliesTo = listOf("tickets"))
        val s = store()
        assertNull(s.tags.change("t1", mapOf("applies_to" to FieldValue.Multi(listOf("tickets", "contacts")))))
        assertEquals("the list is read just before it is replaced", 1, desk.requests("GET /v1/tags/t1").size)
        assertEquals("""{"applies_to":["tickets","contacts"]}""", tagWrites().single().substringAfter("/v1/tags/t1 "))
    }

    @Test fun anAppliesToTheServerRefusesNeverLeavesTheStore() = runBlocking {
        server.seedTag("t1", "Billing")
        val s = store()
        assertEquals("a label has to apply to something", "Choose at least 1 for Applies to.", s.tags.change("t1", mapOf("applies_to" to FieldValue.Multi(emptyList()))))
        assertTrue("nothing was sent", tagWrites().isEmpty())
    }

    @Test fun reorderSendsEveryIdOnceAndA422ReloadsTheList() = runBlocking {
        server.seedTag("t1", "A"); server.seedTag("t2", "B"); server.seedTag("t3", "C")
        val s = store()
        assertNull(s.tags.move("t3", -1))
        val ids = Json.parseToJsonElement(desk.requests("POST /v1/tags/reorder").single().bodyText).jsonObject["ids"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("t1", "t3", "t2"), ids)
        assertEquals("what is shown is what the server holds", listOf("t1", "t3", "t2"), s.tags.state.value.items.map { it["id"]!!.jsonPrimitive.content })
        // Somebody deletes a label elsewhere: the order the phone sends names an id the server no longer has.
        server.tags.remove("t2")
        assertEquals(SettingsText.REORDER_STALE, s.tags.move("t3", 1))
        assertEquals("the list was read again, not guessed", listOf("t1", "t3"), s.tags.state.value.items.map { it["id"]!!.jsonPrimitive.content })
    }

    @Test fun aGoneLabelLeavesEveryList() = runBlocking {
        server.seedTag("t1", "A"); server.seedTag("t2", "B")
        val s = store()
        assertTrue(s.tags.open("t1"))
        server.tags.remove("t1")
        assertEquals(SettingsText.GONE, s.tags.save(mapOf("name" to FieldValue.Text("Renamed"))))
        assertEquals(listOf("t2"), s.tags.state.value.items.map { it["id"]!!.jsonPrimitive.content })
        assertNull("its form closed", s.tags.state.value.open)
    }

    @Test fun deleteIs204AndA404IsSuccessToo() = runBlocking {
        server.seedTag("t1", "A"); server.seedTag("t2", "B")
        val s = store()
        assertNull(s.tags.delete("t1"))
        server.tags.remove("t2")
        assertNull("already gone is gone", s.tags.delete("t2"))
        assertTrue(s.tags.state.value.items.isEmpty())
    }

    @Test fun mergeCarriesOneKeyPerAttemptAndThenReloadsTheList() = runBlocking {
        server.seedTag("t1", "A"); server.seedTag("t2", "B")
        val s = store()
        server.failNext = 500 to "internal"
        assertNotNull(s.merge("t1", "t2"))
        assertNull(s.merge("t1", "t2"))
        val keys = desk.requests("POST /v1/tags/t1/merge").map { it.headers["Idempotency-Key"] }
        assertEquals(2, keys.size); assertNotNull(keys[0]); assertEquals("a retry of the same merge reuses its key", keys[0], keys[1])
        assertEquals(listOf("t2"), s.tags.state.value.items.map { it["id"]!!.jsonPrimitive.content })
    }

    @Test fun aDuplicateNameShowsTheServersLine() = runBlocking {
        server.seedTag("t1", "Billing")
        val s = store()
        s.tags.open(null)
        val line = s.tags.save(mapOf("name" to FieldValue.Text("billing")))
        assertNotNull(line); assertTrue("line=$line", line!!.contains("already exists"))
        assertEquals("nothing was added", 1, s.tags.state.value.items.size)
    }

    @Test fun aCreateSendsOnlyWhatWasSetAndKeepsTheFormClosedAfter() = runBlocking {
        server.seedGroup("g1", "Area")
        val s = store()
        s.tags.open(null)
        assertNull(s.tags.save(mapOf("name" to FieldValue.Text("  New "), "color" to FieldValue.Pick("teal"), "group_id" to FieldValue.Pick("g1"), "description" to FieldValue.Text(""))))
        assertEquals("""{"name":"New","color":"teal","group_id":"g1"}""", tagWrites().single().substringAfter("/v1/tags "))
        assertNull(s.tags.state.value.open)
        assertEquals(1, s.tags.state.value.items.size)
    }

    @Test fun aViewerSeesNoControlsAndNothingIsSent() = runBlocking {
        role = Role.Agent
        server.seedTag("t1", "Billing")
        val s = store()
        assertFalse(s.tags.canWrite())
        assertEquals(RefusalText.Write, s.tags.change("t1", mapOf("archived" to FieldValue.Flag(true))))
        assertEquals(RefusalText.Write, s.tags.delete("t1"))
        assertEquals(RefusalText.Write, s.merge("t1", "t2"))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun a403RemovesTheControlsAndAReauth403DoesNot() = runBlocking {
        server.seedTag("t1", "Billing")
        val s = store()
        server.failNext = 403 to "reauth_required"
        assertNotNull(s.tags.change("t1", mapOf("archived" to FieldValue.Flag(true))))
        assertTrue("asking for a sign-in is no refusal", s.tags.canWrite())
        server.failNext = 403 to "forbidden"
        assertNotNull(s.tags.change("t1", mapOf("archived" to FieldValue.Flag(true))))
        assertFalse("the control is gone", s.tags.canWrite())
    }

    @Test fun theGroupsFollowTheSameRules() = runBlocking {
        server.seedGroup("g1", "Area")
        val s = store()
        assertNull(s.groups.change("g1", mapOf("color" to FieldValue.Pick("red"), "exclusive" to FieldValue.Flag(true))))
        assertEquals("""{"color":"red","exclusive":true}""", server.writes.single().substringAfter("/v1/tag-groups/g1 "))
        assertNull(s.groups.change("g1", mapOf("color" to FieldValue.Pick(null))))
        assertEquals("""{"color":null}""", server.writes.last().substringAfter("/v1/tag-groups/g1 "))
    }

    // S5: a label moves among the labels of its group that are shown; the server lists a group's labels together.
    @Test fun aLastLabelOfAGroupHasNowhereToGoDownAndNothingIsSent() = runBlocking {
        server.seedGroup("gA", "A", 0); server.seedGroup("gB", "B", 1)
        server.seedTag("a1", "A1", group = "gA", position = 0); server.seedTag("a2", "A2", group = "gA", position = 1)
        server.seedTag("b1", "B1", group = "gB", position = 2)
        val s = store()
        assertEquals("the list is group by group", listOf("a1", "a2", "b1"), s.tags.state.value.items.map { it["id"]!!.jsonPrimitive.content })
        val sameGroup = { o: kotlinx.serialization.json.JsonObject -> o["group_id"]!!.jsonPrimitive.content == "gA" }
        assertNull(s.tags.move("a2", 1, sameGroup))
        assertTrue("nothing was sent: it would not have moved", desk.requests("POST /v1/tags/reorder").isEmpty())
        assertNull(s.tags.move("a2", -1, sameGroup))
        assertEquals(listOf("a2", "a1", "b1"), s.tags.state.value.items.map { it["id"]!!.jsonPrimitive.content })
    }

    @Test fun aLabelNeverChangesPlacesWithAHiddenArchivedNeighbour() = runBlocking {
        server.seedTag("x1", "X1", position = 0); server.seedTag("x2", "X2", position = 1, archived = true); server.seedTag("x3", "X3", position = 2)
        val s = store()
        val shown = { o: kotlinx.serialization.json.JsonObject -> o["archived"]!!.jsonPrimitive.content != "true" }
        assertNull(s.tags.move("x1", 1, shown))
        val visible = s.tags.state.value.items.filter(shown).map { it["id"]!!.jsonPrimitive.content }
        assertEquals("what the person sees moved", listOf("x3", "x1"), visible)
        assertEquals("the archived one kept its own place between", listOf("x3", "x2", "x1"), s.tags.state.value.items.map { it["id"]!!.jsonPrimitive.content })
    }

    @Test fun theModelListsLabelsTheWayTheServerDoes() = runBlocking {
        server.seedGroup("gA", "A", 5); server.seedGroup("gB", "B", 1)
        server.seedTag("u1", "U", position = 0); server.seedTag("a1", "A1", group = "gA", position = 1); server.seedTag("b1", "B1", group = "gB", position = 2)
        assertEquals("group position first, ungrouped last", listOf("b1", "a1", "u1"), store().tags.state.value.items.map { it["id"]!!.jsonPrimitive.content })
    }

    // N7: only the server's "not all of this workspace" 422 is a stale order.
    @Test fun aRefusalThatIsNotAStaleOrderIsShownAsItsOwnLineWithoutReloading() = runBlocking {
        server.seedTag("t1", "A"); server.seedTag("t2", "B")
        val s = store()
        val reads = desk.requests("GET /v1/tags").size
        server.failNext = 422 to "validation_failed"
        val line = s.tags.move("t2", -1)
        assertNotNull(line); assertTrue("not the stale line", line != SettingsText.REORDER_STALE)
        assertEquals("no reload", reads, desk.requests("GET /v1/tags").size)
    }

    // M1: a label made without choosing "applies to" is shown and sent as applying to everything, as the server makes it.
    @Test fun aCreateThatLeavesAppliesToOutAppliesToEverything() = runBlocking {
        val s = store()
        s.tags.open(null)
        assertNull(s.tags.save(mapOf("name" to FieldValue.Text("New"))))
        assertEquals(listOf("tickets", "contacts", "companies"), server.tags.values.single()["applies_to"]!!.let { (it as kotlinx.serialization.json.JsonArray).map { e -> e.jsonPrimitive.content } })
    }
}
