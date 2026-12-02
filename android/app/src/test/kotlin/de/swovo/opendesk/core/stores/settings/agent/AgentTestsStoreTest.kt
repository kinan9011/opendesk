package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.SettingsText
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The agent tests store on the tests model server (`TestsServer`, from `internal/ai/agent_tests.go` and `agent_test_runs.go`): saved test conversations, runs (which cost AI balance) and their results. */
class AgentTestsStoreTest : AgentRig() {
    private val server = TestsServer(desk)
    private val tools = ToolsServer(desk)
    private val procedures = ProceduresServer(desk)
    private fun store() = AgentTestsStore(desk.client, bound, gate(), scope).also { runBlocking { it.load() } }
    private fun ids(s: AgentTestsStore) = s.tests.state.value.items.map { it["id"]!!.jsonPrimitive.content }
    private fun rows(vararg r: Pair<String, String>) = FieldValue.Records(r.map { (a, b) -> buildJsonObject { put("role", a); put("text", b) } })
    private fun exp(vararg r: Pair<String, String>) = FieldValue.Records(r.map { (a, b) -> buildJsonObject { put("kind", a); put("value", b) } })
    private fun fill(m: FieldValue = rows("visitor" to "Can I get a refund?"), e: FieldValue = exp("mentions" to "14 days")) = mapOf("messages" to m, "expectations" to e)
    private fun seed() { server.seedTest("t1", "Refund"); server.seedTest("t2", "Shipping", listOf("visitor" to "Where is my parcel?"), listOf("handoff" to "")) }
    private fun runJson(id: String, status: String) = """{"run":{"id":"$id","status":"$status","draft":false,"test_ids":["t1"],"total":1,"passed":0,"failed":0,"errored":0,"usd":0.0,"error":null}}"""

    @Test fun aNewTestSendsMessagesAndExpectationsAndNoVisitor() = runBlocking {
        seed(); val s = store()
        s.tests.open(null)
        assertNull(s.tests.save(fill() + ("name" to FieldValue.Text("Refund policy"))))
        val sent = server.bodyOf("POST")
        assertEquals(setOf("name", "messages", "expectations"), sent.keys)
        assertFalse("no visitor on a create", "visitor" in sent)
        assertEquals(buildJsonObject { put("role", "visitor"); put("text", "Can I get a refund?") }, sent["messages"]!!.jsonArray[0])
        assertTrue(ids(s).contains(server.tests.keys.last()))
    }

    @Test fun aNameLeftBlankIsNotSentAndTheServerTakesTheFirstMessage() = runBlocking {
        seed(); val s = store()
        s.tests.open(null)
        assertNull(s.tests.save(fill() + ("name" to FieldValue.Text("   "))))
        assertFalse("name" in server.bodyOf("POST"))
        assertEquals("Can I get a refund?", server.tests.values.last()["name"]!!.jsonPrimitive.content)
    }

    @Test fun theLastMessageMustBeTheVisitorsAndTooLongOrTooManyAreRefusedLocally() = runBlocking {
        seed(); val s = store()
        s.tests.open(null)
        val bad = listOf(
            rows("visitor" to "hi", "agent" to "hello"), rows(), rows("bot" to "x"), rows("visitor" to "  "), rows("visitor" to "x".repeat(4001)),
            rows(*Array(7) { "visitor" to "x" }),
        )
        for (b in bad) assertNotNull(b.toString(), s.tests.save(fill(m = b)))
        assertNull("4000 two-byte characters are fine", s.tests.save(fill(m = rows("visitor" to "é".repeat(4000)))))
        assertEquals(1, desk.requests("POST /v1/ai/agent/tests").size)
    }

    @Test fun eachExpectationKindHasItsValueRule() = runBlocking {
        seed(); val s = store()
        s.tests.open(null)
        val bad = listOf(exp(), exp("mentions" to " "), exp("mentions" to "x".repeat(1001)), exp("uses_tool" to "bad tool"), exp("uses_procedure" to "not an id"), exp("unknown" to "x"), exp(*Array(11) { "mentions" to "m$it" }))
        for (b in bad) assertNotNull(b.toString(), s.tests.save(fill(e = b)))
        assertTrue(desk.requests("POST /v1/ai/agent/tests").isEmpty())
        assertNull(s.tests.save(fill(e = exp("handoff" to "ignored", "uses_tool" to "linear__search", "cites_knowledge" to ""))))
        assertEquals("a kind without a value sends none", "", server.tests.values.last()["expectations"]!!.jsonArray[0].jsonObject["value"]!!.jsonPrimitive.content)
    }

    @Test fun handoffAndNoHandoffTogetherAreRefusedLocally() = runBlocking {
        seed(); val s = store()
        s.tests.open(null)
        assertNotNull(s.tests.save(fill(e = exp("handoff" to "", "no_handoff" to ""))))
        assertTrue(desk.requests("POST /v1/ai/agent/tests").isEmpty())
    }

    @Test fun aTestWithNoMessagesOrNoExpectationsIsNotSent() = runBlocking {
        seed(); val s = store()
        s.tests.open(null)
        assertNotNull(s.tests.save(mapOf("messages" to rows("visitor" to "hi"))))
        assertNotNull(s.tests.save(mapOf("expectations" to exp("handoff" to ""))))
        assertNotNull(s.tests.save(emptyMap()))
        assertTrue(desk.requests("POST /v1/ai/agent/tests").isEmpty())
    }

    @Test fun messagesAndExpectationsAreSentWholeAfterAFreshRead() = runBlocking {
        seed(); val s = store()
        s.tests.open("t1")
        assertNull(s.tests.save(mapOf("messages" to rows("visitor" to "Hi", "agent" to "Hello", "visitor" to "A refund?"), "expectations" to exp("mentions" to "14 days", "no_handoff" to ""))))
        val sent = server.bodyOf("PATCH t1")
        assertEquals(3, sent["messages"]!!.jsonArray.size)
        assertEquals(2, sent["expectations"]!!.jsonArray.size)
        assertEquals(1, desk.requests("GET /v1/ai/agent/tests/t1").size)
    }

    @Test fun aConversationSomeoneElseChangedIsNotOverwritten() = runBlocking {
        seed(); val s = store()
        s.tests.open("t1")
        server.seedTest("t1", "Refund", listOf("visitor" to "Changed elsewhere"))
        assertEquals(SettingsText.CHANGED, s.tests.save(mapOf("messages" to rows("visitor" to "Mine"))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun editSendsOnlyChangedKeys() = runBlocking {
        seed(); val s = store()
        s.tests.open("t1")
        assertNull(s.tests.save(mapOf("name" to FieldValue.Text(" Refund 2 "), "messages" to rows("visitor" to "Can I get a refund?"))))
        assertEquals("""{"name":"Refund 2"}""", server.writes.last().substringAfter("PATCH t1 "))
    }

    // ---- the tools and procedures a test may name ----

    @Test fun theToolsAndProceduresATestMayNameAreReadForTheForm() {
        tools.seed("m1", "Linear", toolNames = listOf(Triple("search", true, false), Triple("weird.name v1", true, false)))
        procedures.seed("p1", "Refunds")
        val s = store()
        assertEquals("a tool name that cannot be a tool key is not offered", listOf("linear__search"), s.choices.value.tools)
        assertEquals(listOf("p1" to "Refunds"), s.choices.value.procedures)
        assertNull(s.choices.value.toolsError)
    }

    @Test fun aListThatFailedToLoadIsAnErrorAndOffersNoPicker() {
        desk.on("GET /v1/ai/mcp-servers") { de.swovo.opendesk.core.net.json(500, """{"code":"internal","detail":"boom"}""") }
        desk.on("GET /v1/ai/procedures") { de.swovo.opendesk.core.net.json(500, """{"code":"internal","detail":"boom"}""") }
        val s = store()
        assertNotNull(s.choices.value.toolsError)
        assertNotNull(s.choices.value.proceduresError)
        assertTrue(s.choices.value.tools.isEmpty() && s.choices.value.procedures.isEmpty())
        assertNull("the tests themselves read fine", s.tests.state.value.error)
    }

    // ---- runs: they cost AI balance ----

    @Test fun runAllSendsNoIdsAndOneRunSendsThatId() = runBlocking {
        seed(); val s = store()
        assertNull(s.runs.start(null))
        assertEquals("{}", server.writes.last().substringAfter("START "))
        server.runs.clear()
        assertNull(s.runs.start(listOf("t2")))
        assertEquals("""{"test_ids":["t2"]}""", server.writes.last().substringAfter("START "))
        assertEquals("the run is open", server.runs.keys.last(), s.runs.state.value.openId)
    }

    @Test fun aRunIsOneAttemptAndAReplayedAnswerNeverRunsTwice() = runBlocking {
        seed(); val s = store()
        desk.loseAnswers.set(8)
        assertNotNull(s.runs.start(null))
        assertEquals("the server started it", 1, server.runs.size)
        desk.loseAnswers.set(0)
        assertNull(s.runs.start(null))
        assertEquals("the retry replayed the stored answer: one run", 1, server.runs.size)
        assertTrue(desk.replayed.get() >= 1)
    }

    @Test fun aSecondTapOnRunWhileItRunsDoesNothing() = runBlocking {
        seed(); val s = store()
        server.delayMs = 400
        val first = io.async { s.runs.start(null) }
        desk.await { desk.requests("POST /v1/ai/agent/test-runs").isNotEmpty() }
        assertEquals(SettingsText.BUSY, s.runs.start(listOf("t1")))
        assertNull(first.await())
        assertEquals(1, desk.requests("POST /v1/ai/agent/test-runs").size)
    }

    @Test fun everyRefusalOfARunShowsAFixedLine() = runBlocking {
        seed(); val s = store()
        server.seedRun("rA", "running")
        assertEquals(AgentText.RUN_ACTIVE, s.runs.start(null))
        server.runs.clear(); server.tests.clear()
        assertEquals(AgentText.NO_TESTS, s.runs.start(null))
        seed()
        assertEquals(AgentText.TEST_GONE, s.runs.start(listOf("t1", "t9")))
        server.instanceEnabled = false
        assertEquals(AgentText.AI_DISABLED, s.runs.start(null))
        server.instanceEnabled = true; server.hourlyLimit = 0
        assertEquals(AgentText.RUN_RATE, s.runs.start(null))
    }

    @Test fun runProgressComesFromEventsAndAResyncReadsAgain() = runBlocking {
        seed(); server.seedRun("r1", "running"); val s = store()
        assertEquals("running", s.runs.state.value.runs.single()["status"]!!.jsonPrimitive.content)
        s.handle(Desk.event("ai_agent_test_run.updated", runJson("r1", "done")))
        desk.await { s.runs.state.value.runs.single()["status"]!!.jsonPrimitive.content == "done" }
        s.handle(Desk.event("ai_agent_test_run.created", runJson("r2", "queued")))
        desk.await { s.runs.state.value.runs.size == 2 }
        server.runs.remove("r2")
        s.handle(RealtimeUpdate.Resync)
        desk.await { s.runs.state.value.runs.size == 1 }
    }

    @Test fun aResultOfRunAIsNeverShownUnderRunB() = runBlocking {
        seed(); server.seedRun("rA"); server.seedRun("rB"); server.result("rA", "t1", "failed"); server.result("rB", "t2", "passed"); val s = store()
        server.runDetailDelayMs = 300
        val a = io.async { s.runs.open("rA") }
        delay(100)
        server.runDetailDelayMs = 0
        s.runs.open("rB")
        a.await()
        assertEquals("rB", s.runs.state.value.openId)
        assertEquals(listOf("t2"), (s.runs.state.value.detail!!["results"] as JsonArray).map { it.jsonObject["test_id"]!!.jsonPrimitive.content })
    }

    @Test fun aFailedRunDetailIsAnErrorNotNoResults() = runBlocking {
        seed(); server.seedRun("rA"); val s = store()
        desk.on("GET /v1/ai/agent/test-runs/rA") { de.swovo.opendesk.core.net.json(500, """{"code":"internal","detail":"boom"}""") }
        s.runs.open("rA")
        assertNotNull(s.runs.state.value.detailError)
        assertNull(s.runs.state.value.detail)
    }

    @Test fun aResultEventUpdatesTheOpenRunAndTheTestsLastResult() = runBlocking {
        seed(); server.seedRun("r1", "running"); val s = store()
        s.runs.open("r1")
        val result = """{"result":{"run_id":"r1","test_id":"t1","status":"failed","answer_html":"<p>No</p>","handoff":false,"tools":[],"sources":[],"procedures":[],"action":null,"checks":[],"error":null,"usd":0.01,"draft":false,"previous_status":"passed","finished_at":null}}"""
        s.handle(Desk.event("ai_agent_test_result.updated", result))
        desk.await { (s.runs.state.value.detail!!["results"] as JsonArray).size == 1 }
        desk.await { s.tests.state.value.items.first { it["id"]!!.jsonPrimitive.content == "t1" }["last_result"].let { it is JsonObject && it["status"]!!.jsonPrimitive.content == "failed" } }
        assertEquals("another test is untouched", JsonPrimitive("null").content.length, 4)
        val other = s.tests.state.value.items.first { it["id"]!!.jsonPrimitive.content == "t2" }["last_result"]
        assertTrue(other !is JsonObject)
    }

    @Test fun aResultOfAnotherRunIsNotShownUnderTheOpenOne() = runBlocking {
        seed(); server.seedRun("r1", "running"); server.seedRun("r2", "running"); val s = store()
        s.runs.open("r1")
        val result = """{"result":{"run_id":"r2","test_id":"t1","status":"failed","answer_html":"","handoff":false,"tools":[],"sources":[],"procedures":[],"action":null,"checks":[],"error":null,"usd":0.0,"draft":false,"previous_status":null,"finished_at":null}}"""
        s.handle(Desk.event("ai_agent_test_result.updated", result))
        delay(300)
        assertEquals(0, (s.runs.state.value.detail!!["results"] as JsonArray).size)
    }

    @Test fun cancelKeepsTheAnsweredResultsAndAFailedCancelIsSaidAndTheRunStays() = runBlocking {
        seed(); server.seedRun("r1", "running"); server.result("r1", "t1", "passed"); val s = store()
        s.runs.open("r1")
        server.failNext = 500 to "internal"
        assertNotNull(s.runs.cancel("r1"))
        assertEquals("running", s.runs.state.value.runs.single()["status"]!!.jsonPrimitive.content)
        assertNull(s.runs.cancel("r1"))
        assertEquals("cancelled", s.runs.state.value.runs.single()["status"]!!.jsonPrimitive.content)
        assertEquals("the answered result stays", 1, (s.runs.state.value.detail!!["results"] as JsonArray).size)
    }

    @Test fun anIdThatIsNotAnIdIsNeverPutInAPath() = runBlocking {
        seed(); val s = store()
        assertEquals(SettingsText.GONE, s.runs.cancel("../x"))
        s.runs.open("../x")
        assertNull(s.runs.state.value.openId)
        assertTrue(desk.requests.none { it.url.encodedPath.contains("..") })
    }

    // ---- tests: delete, events, roles ----

    @Test fun deleteAGoneTestIsSuccessAndAFailedDeleteLeavesTheRow() = runBlocking {
        seed(); val s = store()
        server.failNext = 500 to "internal"
        assertNotNull(s.tests.delete("t1"))
        assertTrue(ids(s).contains("t1"))
        server.tests.remove("t1")
        assertNull(s.tests.delete("t1"))
        assertFalse(ids(s).contains("t1"))
    }

    @Test fun aTestEventReloadsTheListButARunEventDoesNot() = runBlocking {
        seed(); val s = store()
        server.seedTest("t3", "Third")
        s.handle(Desk.event("ai_agent_test_run.updated", runJson("r1", "done")))
        delay(300)
        assertEquals(2, ids(s).size)
        s.handle(Desk.event("ai_agent_test.created"))
        desk.await { ids(s).size == 3 }
    }

    @Test fun aViewerOrAgentGetsNoControlsAndTheReadIsAnErrorRow() = runBlocking {
        seed(); server.role = "agent"; role = Role.Agent
        val s = store()
        assertFalse(s.canWrite())
        assertNotNull(s.tests.state.value.error)
        assertEquals(RefusalText.Write, s.runs.start(null))
        assertEquals(RefusalText.Write, s.runs.cancel("r1"))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        seed(); val s = store()
        workspace = null
        assertEquals(SettingsText.ENDED, s.runs.start(null))
        assertEquals(SettingsText.ENDED, s.tests.change("t1", mapOf("name" to FieldValue.Text("X"))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aListThatFailedToLoadIsAnErrorRowNotNoTests() = runBlocking {
        seed()
        desk.on("GET /v1/ai/agent/tests") { de.swovo.opendesk.core.net.json(500, """{"code":"internal","detail":"boom"}""") }
        val s = AgentTestsStore(desk.client, bound, gate(), scope)
        s.load()
        assertNotNull(s.tests.state.value.error)
        assertTrue(s.tests.state.value.loaded)
    }

    @Test fun anIdThatIsNotAnIdIsNeverSentInARunRequest() = runBlocking {
        seed(); val s = store()
        assertEquals(SettingsText.GONE, s.runs.start(listOf("t1", "../x")))
        assertTrue("nothing left the app", desk.requests("POST /v1/ai/agent/test-runs").isEmpty())
    }

    @Test fun aRunThatIsGoneIsSaidSoAndLeavesTheListAfterAFreshRead() = runBlocking {
        seed(); server.seedRun("r1", "running"); val s = store()
        server.runs.remove("r1")
        assertEquals(SettingsText.GONE, s.runs.cancel("r1"))
        assertTrue("the list was read again", s.runs.state.value.runs.isEmpty())
    }

    @Test fun onlyTheLastTwentyRunsAreKept() = runBlocking {
        seed(); for (i in 1..25) server.seedRun("r$i", "done"); server.unboundedRuns = true
        val s = store()
        assertEquals(20, s.runs.state.value.runs.size)
    }

    @Test fun aServerWhoseSlugIsNotASlugOffersNoToolsAndAGoodOneDoes() = runBlocking {
        seed(); tools.seed("m1", "Linear"); tools.seed("m2", "Bad Name!")
        val s = store()
        val offered = s.choices.value.tools
        assertTrue(offered.isNotEmpty() && offered.all { it.startsWith("linear__") })
    }

    @Test fun aFailedRunListForAnEndedWorkspaceWritesNoError() = runBlocking {
        seed()
        desk.on("GET /v1/ai/agent/test-runs") { Thread.sleep(300); de.swovo.opendesk.core.net.json(500, """{"code":"internal","detail":"boom"}""") }
        val s = AgentTestsStore(desk.client, bound, gate(), scope)
        val job = io.async { s.runs.load() }
        desk.await { desk.requests("GET /v1/ai/agent/test-runs").isNotEmpty() }
        workspace = null
        job.await()
        assertNull(s.runs.state.value.error)
    }

    @Test fun aFailedRunDetailForAnEndedWorkspaceWritesNoError() = runBlocking {
        seed(); server.seedRun("r1", "done"); server.runDetailDelayMs = 300
        val s = store()
        desk.on("GET /v1/ai/agent/test-runs/r1") { Thread.sleep(300); de.swovo.opendesk.core.net.json(500, """{"code":"internal","detail":"boom"}""") }
        val job = io.async { s.runs.open("r1") }
        desk.await { desk.requests("GET /v1/ai/agent/test-runs/r1").isNotEmpty() }
        workspace = null
        job.await()
        assertNull(s.runs.state.value.detailError)
    }
}
