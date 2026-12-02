package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.SettingsText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The procedures store on the procedures model server (`ProceduresServer`, from `internal/ai/procedures.go`). */
class ProceduresStoreTest : AgentRig() {
    private val server = ProceduresServer(desk)
    private fun store() = ProceduresStore(desk.client, bound, gate(), scope).also { runBlocking { it.load() } }
    private fun ids(s: ProceduresStore) = s.list.state.value.items.map { it["id"]!!.jsonPrimitive.content }
    private fun defaults() = AgentSpecs.procedurePage.create.mapNotNull { f -> f.createDefault?.let { f.key to it } }.toMap()
    private fun fill(name: String = "Refunds") = defaults() + mapOf("name" to FieldValue.Text(name), "when" to FieldValue.Text("A customer asks for a refund"), "instructions" to FieldValue.Text("Ask for the order number."))
    private fun seed() { server.seed("p1", "Refunds"); server.seed("p2", "Shipping", whenLine = "Where is my parcel", botIds = listOf("b2")) }

    @Test fun aNewProcedureSendsEnabledBothChannelsAndEveryBot() = runBlocking {
        seed(); val s = store()
        s.list.open(null)
        assertNull(s.list.save(fill()))
        val sent = server.bodyOf("POST")
        assertEquals(JsonPrimitive(true), sent["enabled"])
        assertEquals(JsonArray(listOf(JsonPrimitive("chat"), JsonPrimitive("email"))), sent["channels"])
        val stored = server.procedures.values.last()
        assertEquals("the stored record is the Go default: on, both channels, every bot", JsonPrimitive(true), stored["enabled"])
        assertEquals(JsonArray(listOf(JsonPrimitive("chat"), JsonPrimitive("email"))), stored["channels"])
        assertEquals(JsonArray(emptyList()), stored["bot_ids"])
        assertTrue(ids(s).contains(stored["id"]!!.jsonPrimitive.content))
    }

    @Test fun aNameIsCleanedLikeTheServerAndNotRefused() = runBlocking {
        seed(); val s = store()
        s.list.open(null)
        assertNull(s.list.save(fill("Refund\u0001 a​b")))
        assertEquals("Refund a b", server.procedures.values.last()["name"]!!.jsonPrimitive.content)
        assertNotNull(s.list.save(fill("   ")))
        assertNotNull(s.list.save(fill("x".repeat(81))))
        assertEquals(1, desk.requests("POST /v1/ai/procedures").size)
    }

    @Test fun whenIsOneLineThreeToThreeHundred() = runBlocking {
        seed(); val s = store()
        s.list.open(null)
        for (bad in listOf("ab", "x".repeat(301), "\u0001​")) assertNotNull(bad, s.list.save(fill() + ("when" to FieldValue.Text(bad))))
        assertTrue(desk.requests("POST /v1/ai/procedures").isEmpty())
        assertNull(s.list.save(fill() + ("when" to FieldValue.Text("x".repeat(300)))))
    }

    @Test fun instructionsCountCharactersAndKeepTabAndNewline() = runBlocking {
        seed(); val s = store()
        s.list.open(null)
        assertNull(s.list.save(fill() + ("instructions" to FieldValue.Text("é".repeat(8000)))))
        s.list.open(null)
        assertNotNull(s.list.save(fill() + ("instructions" to FieldValue.Text("x".repeat(8001)))))
        assertNotNull(s.list.save(fill() + ("instructions" to FieldValue.Text("  \n  "))))
        assertNull(s.list.save(fill("Two") + ("instructions" to FieldValue.Text("a\n\tb\u0001"))))
        assertEquals("a\n\tb", server.procedures.values.last()["instructions"]!!.jsonPrimitive.content)
    }

    @Test fun channelsAreSentWholeAndEmptyMeansAutomationsOnly() = runBlocking {
        seed(); val s = store()
        s.list.open("p1")
        assertNull(s.list.save(mapOf("channels" to FieldValue.Multi(emptyList()))))
        assertEquals("""{"channels":[]}""", server.writes.last().substringAfter("PATCH p1 "))
        assertEquals("a fresh read came first", 1, desk.requests("GET /v1/ai/procedures/p1").size)
    }

    @Test fun aChannelListSomeoneElseChangedIsNotOverwritten() = runBlocking {
        seed(); val s = store()
        s.list.open("p1")
        server.seed("p1", "Refunds", channels = listOf("chat"))
        assertEquals(SettingsText.CHANGED, s.list.save(mapOf("channels" to FieldValue.Multi(listOf("email")))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun botIdsComeFromTheBotsListAndAnUnknownIdIsNeverSent() = runBlocking {
        seed(); val s = store()
        assertEquals(listOf("b1" to "Ollie", "b2" to "Support"), s.bots.value.items)
        s.list.open("p1")
        assertNotNull(s.list.save(mapOf("bot_ids" to FieldValue.Multi(listOf("b9")))))
        assertTrue("nothing left the app: not even the fresh read", desk.requests("PATCH /v1/ai/procedures/p1").isEmpty() && desk.requests("GET /v1/ai/procedures/p1").isEmpty())
        assertNull(s.list.save(mapOf("bot_ids" to FieldValue.Multi(listOf("b2")))))
        assertEquals("""{"bot_ids":["b2"]}""", server.writes.last().substringAfter("PATCH p1 "))
    }

    @Test fun aBotsListThatFailedToLoadOffersNoBotsAndSaysSo() {
        seed(); server.botsFail = true
        val s = store()
        assertNotNull(s.bots.value.error)
        assertTrue(s.bots.value.items.isEmpty())
        assertTrue(s.bots.value.loaded)
        assertNull("the procedures themselves read fine", s.list.state.value.error)
    }

    @Test fun editSendsOnlyChangedKeysAndTheSwitchOnlyEnabled() = runBlocking {
        seed(); val s = store()
        s.list.open("p1")
        assertNull(s.list.save(mapOf("name" to FieldValue.Text(" New name "), "enabled" to FieldValue.Flag(true), "channels" to FieldValue.Multi(listOf("chat", "email")))))
        assertEquals("""{"name":"New name"}""", server.writes.last().substringAfter("PATCH p1 "))
        assertNull(s.list.change("p1", mapOf("enabled" to FieldValue.Flag(false))))
        assertEquals("""{"enabled":false}""", server.writes.last().substringAfter("PATCH p1 "))
    }

    @Test fun aLimitOfFiftyShowsTheFixedLine() = runBlocking {
        for (i in 1..50) server.seed("x$i", "P$i")
        val s = store()
        s.list.open(null)
        assertEquals("the server's own line: it names nothing of the workspace", "A workspace can have at most 50 procedures.", s.list.save(fill()))
    }

    @Test fun deleteAGoneProcedureIsSuccessAndAFailedDeleteLeavesTheRow() = runBlocking {
        seed(); val s = store()
        server.failNext = 500 to "internal"
        assertNotNull(s.list.delete("p1"))
        assertTrue(ids(s).contains("p1"))
        server.procedures.remove("p1")
        assertNull(s.list.delete("p1"))
        assertFalse(ids(s).contains("p1"))
    }

    @Test fun aRealtimeEventReloadsTheList() = runBlocking {
        seed(); val s = store()
        server.seed("p3", "Third")
        s.handle(Desk.event("ai_procedure.created"))
        desk.await { ids(s).size == 3 }
        server.procedures.remove("p3")
        s.handle(RealtimeUpdate.Resync)
        desk.await { ids(s).size == 2 }
    }

    @Test fun aViewerOrAgentGetsNoControlsAndTheReadIsAnErrorRow() = runBlocking {
        seed(); server.role = "agent"; role = Role.Agent
        val s = store()
        assertFalse(s.canWrite())
        assertNotNull("the server refused the read: an error, not an empty list", s.list.state.value.error)
        assertEquals(RefusalText.Write, s.list.delete("p1"))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aSecondCreateWhileItRunsDoesNothing() = runBlocking {
        seed(); val s = store()
        server.delayMs = 400
        s.list.open(null)
        val first = CoroutineScope(Dispatchers.IO).async { s.list.save(fill()) }
        desk.await { desk.requests("POST /v1/ai/procedures").isNotEmpty() }
        assertEquals(SettingsText.BUSY, s.list.save(fill("Other")))
        assertNull(first.await())
        assertEquals(1, desk.requests("POST /v1/ai/procedures").size)
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        seed(); val s = store()
        workspace = null
        assertEquals(SettingsText.ENDED, s.list.change("p1", mapOf("enabled" to FieldValue.Flag(false))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aListThatFailedToLoadIsAnErrorRowNotNoProcedures() = runBlocking {
        seed()
        desk.on("GET /v1/ai/procedures") { de.swovo.opendesk.core.net.json(500, """{"code":"internal","detail":"boom"}""") }
        val s = ProceduresStore(desk.client, bound, gate(), scope)
        s.load()
        assertNotNull(s.list.state.value.error)
        assertTrue(s.list.state.value.loaded)
    }

    @Test fun aNewProcedureWithNoChannelTickedSendsAnEmptyListAndTheServerKeepsItEmpty() = runBlocking {
        seed(); val s = store()
        s.list.open(null)
        assertNull(s.list.save(fill() + ("channels" to FieldValue.Multi(emptyList()))))
        assertEquals("""[]""", server.bodyOf("POST")["channels"].toString())
        assertEquals("only an automation runs it: the server must not turn it into every chat and email", JsonArray(emptyList()), server.procedures.values.last()["channels"])
    }

    @Test fun theModelServerDefaultsAMissingChannelsKeyToChatAndEmailLikeGo() = runBlocking {
        seed()
        val body = buildJsonObject { put("name", "No key"); put("when", "A customer asks for a refund"); put("instructions", "Ask.") }
        desk.client.post<JsonObject>("v1/ai/procedures", body, bound.scope)
        assertEquals(JsonArray(listOf(JsonPrimitive("chat"), JsonPrimitive("email"))), server.procedures.values.last()["channels"])
    }
}
