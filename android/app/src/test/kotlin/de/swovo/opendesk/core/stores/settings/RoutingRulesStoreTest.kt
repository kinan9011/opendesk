package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.channels.ChannelSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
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

/** C3: routing rules on the model server (`RoutingServer`, from `internal/helpdesk/routing/api.go`). */
class RoutingRulesStoreTest : ChannelRig() {
    private val routing = RoutingServer(server)
    private fun store() = SpecListStore(desk.client, bound, gate(), scope, ChannelSpecs.routingRules).also { runBlocking { it.load() } }
    private fun ids(s: SpecListStore) = s.state.value.items.map { it["id"]!!.jsonPrimitive.content }
    private fun body(prefix: String) = routing.bodyOf(prefix)
    private fun seed3() { routing.seed("r1", "First"); routing.seed("r2", "Second"); routing.seed("r3", "Third") }

    @Test fun theSwitchSendsOnlyEnabled() = runBlocking {
        seed3(); val s = store()
        assertNull(s.change("r1", mapOf("enabled" to FieldValue.Flag(false))))
        assertEquals(buildJsonObject { put("enabled", false) }, body("PATCH r1"))
    }

    @Test fun renameSendsOnlyNameAndMirrorsTheServersRule() = runBlocking {
        seed3(); val s = store()
        assertNull(s.change("r1", mapOf("name" to FieldValue.Text("  Billing questions "))))
        assertEquals(buildJsonObject { put("name", "Billing questions") }, body("PATCH r1"))
        for (bad in listOf("", "  ", "x".repeat(81), "a<b", "tab\there")) assertNotNull(bad, s.change("r1", mapOf("name" to FieldValue.Text(bad))))
        assertNull("80 characters is the limit, counted as characters", s.change("r1", mapOf("name" to FieldValue.Text("😀".repeat(80)))))
    }

    @Test fun changingTheTeamSendsOnlyTeamIdAndATeamOutsideTheWorkspaceIsTheServersLine() = runBlocking {
        seed3(); val s = store()
        assertNull(s.change("r1", mapOf("team_id" to FieldValue.Pick("team2"))))
        assertEquals(buildJsonObject { put("team_id", "team2") }, body("PATCH r1"))
        assertNotNull(s.change("r1", mapOf("team_id" to FieldValue.Pick("ffffffff-0000-4000-8000-000000000000"))))
        assertNotNull("a rule cannot lose its team", s.change("r1", mapOf("team_id" to FieldValue.Pick(null))))
    }

    @Test fun matchIsAllOrAny() = runBlocking {
        seed3(); val s = store()
        assertNull(s.change("r1", mapOf("match" to FieldValue.Pick("any"))))
        assertEquals(buildJsonObject { put("match", "any") }, body("PATCH r1"))
        assertNotNull(s.change("r1", mapOf("match" to FieldValue.Pick("some"))))
    }

    @Test fun conditionsAreNeverSent() = runBlocking {
        seed3(); val s = store()
        assertNull(s.change("r1", mapOf("conditions" to FieldValue.Records(listOf(buildJsonObject { put("field", "subject") })), "name" to FieldValue.Text("Else"))))
        assertEquals(setOf("name"), body("PATCH r1").keys)
        assertTrue("the conditions are still the server's", routing.rules["r1"]!!["conditions"].toString().contains("refund"))
    }

    @Test fun reorderSendsEveryRuleIdAndAStaleOrderReloads() = runBlocking {
        seed3(); val s = store()
        assertNull(s.move("r3", -1))
        assertEquals(listOf("r1", "r3", "r2"), ids(s))
        assertEquals("REORDER r1,r3,r2", routing.writes.last())
        // Someone deleted a rule meanwhile: the server refuses the partial order with its own words and the list is read again.
        routing.rules.remove("r2")
        val reads = desk.requests("GET /v1/routing-rules").size
        assertEquals(SettingsText.REORDER_STALE, s.move("r1", 1))
        assertEquals(reads + 1, desk.requests("GET /v1/routing-rules").size)
        assertEquals(listOf("r1", "r3"), ids(s))
    }

    @Test fun aRepeatedIdAndAnUnknownIdAreTheOtherStaleWords() = runBlocking {
        seed3(); val s = store()
        desk.on("POST /v1/routing-rules/reorder") { de.swovo.opendesk.core.net.json(422, """{"code":"validation_failed","detail":"ids must not repeat"}""") }
        assertEquals(SettingsText.REORDER_STALE, s.move("r1", 1))
        desk.on("POST /v1/routing-rules/reorder") { de.swovo.opendesk.core.net.json(422, """{"code":"validation_failed","detail":"ids must be routing rule ids"}""") }
        assertEquals(SettingsText.REORDER_STALE, s.move("r1", 1))
    }

    @Test fun aRefusalThatIsNotAStaleOrderIsItsOwnLine() = runBlocking {
        seed3(); val s = store()
        desk.on("POST /v1/routing-rules/reorder") { de.swovo.opendesk.core.net.json(422, """{"code":"validation_failed","detail":"something else is wrong"}""") }
        val reads = desk.requests("GET /v1/routing-rules").size
        val line = s.move("r1", 1)
        assertNotNull(line); assertNotEquals(SettingsText.REORDER_STALE, line)
        assertEquals("no reload", reads, desk.requests("GET /v1/routing-rules").size)
    }

    @Test fun theFirstCannotGoUpAndTheLastCannotGoDownAndNothingIsSent() = runBlocking {
        seed3(); val s = store()
        assertNull(s.move("r1", -1)); assertNull(s.move("r3", 1))
        assertTrue(routing.writes.isEmpty())
    }

    @Test fun deleteIsConfirmedByThePageAndAGoneOneIsSuccess() = runBlocking {
        seed3(); val s = store()
        routing.rules.remove("r2")
        assertNull(s.delete("r2"))
        assertEquals(listOf("r1", "r3"), ids(s))
    }

    @Test fun aFailedDeleteLeavesTheRule() = runBlocking {
        seed3(); val s = store()
        routing.failNext = 500 to "internal"
        assertNotNull(s.delete("r1"))
        assertEquals(listOf("r1", "r2", "r3"), ids(s))
    }

    @Test fun aViewerOrAgentGetsNoRoutingPage() = runBlocking {
        seed3()
        server.role = "agent"; role = Role.Agent
        val s = store()
        assertNotNull(s.state.value.error); assertTrue(s.state.value.items.isEmpty()); assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.change("r1", mapOf("enabled" to FieldValue.Flag(false))))
    }

    @Test fun noNativeCreateIsOffered() {
        assertTrue(ChannelSpecs.routingRules.page.create.isEmpty())
    }

    @Test fun aRealtimeEventReloadsTheList() = runBlocking {
        seed3(); val s = store()
        routing.seed("r4", "Fourth")
        s.handle(Desk.event("routing_rule.created"))
        desk.await { ids(s).size == 4 }
        routing.rules.remove("r4")
        s.handle(RealtimeUpdate.Resync)
        desk.await { ids(s).size == 3 }
    }

    @Test fun reorderIsDisabledWhileASaveIsInFlight() = runBlocking {
        seed3(); val s = store()
        desk.on("PATCH /v1/routing-rules/r1") { Thread.sleep(300); de.swovo.opendesk.core.net.json(200, Json.encodeToString(JsonObject.serializer(), routing.rules["r1"]!!)) }
        val slow = CoroutineScope(Dispatchers.IO).async { s.change("r1", mapOf("enabled" to FieldValue.Flag(false))) }
        delay(100)
        assertEquals(SettingsText.BUSY, s.move("r3", -1))
        assertNull(slow.await())
        assertTrue(routing.writes.none { it.startsWith("REORDER") })
    }
}
