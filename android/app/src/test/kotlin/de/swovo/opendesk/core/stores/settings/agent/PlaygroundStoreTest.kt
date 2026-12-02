package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.stores.settings.SettingsText
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The playground store on the playground model server (`PlaygroundServer`, from `internal/ai/agent_api.go`): a streamed answer, shown as plain text, never resent, and nothing of it kept beyond the screen. */
class PlaygroundStoreTest : AgentRig() {
    private val server = PlaygroundServer(desk)
    private fun store() = PlaygroundStore(desk.client, bound, gate())
    private fun done(html: String, vararg extra: Pair<String, kotlinx.serialization.json.JsonElement>) = "done" to buildJsonObject {
        put("text_html", html); put("sources", JsonArray(emptyList())); put("handoff", false); put("action", JsonNull); put("procedures", JsonArray(emptyList())); put("usd", 0.03); extra.forEach { (k, v) -> put(k, v) }
    }
    private fun delta(t: String) = "delta" to buildJsonObject { put("text", t) }
    private fun errorEvent(code: String, detail: String) = "error" to buildJsonObject { put("status", 502); put("code", code); put("detail", detail) }
    /** The answer is under way: announced AND its request is at the server (so the job a Stop cancels exists whatever the scheduler did between the two). */
    private fun awaitRunning(s: PlaygroundStore) = desk.await { s.state.value.streaming && desk.requests("POST /v1/ai/agent/playground").isNotEmpty() }
    private fun roles(s: PlaygroundStore) = s.state.value.messages.map { it.role to it.text }

    @Test fun aSendStreamsTheTextAndEndsOnDone() = runBlocking {
        val s = store()
        assertNull(s.send("Hi"))
        assertEquals(listOf("visitor" to "Hi", "agent" to "Hello there"), roles(s))
        assertFalse(s.state.value.streaming)
        assertEquals(0.03, s.state.value.messages.last().usd!!, 0.0)
        assertEquals("""{"messages":[{"role":"visitor","text":"Hi"}]}""", server.lastBody().toString())
    }

    @Test fun theDoneTextReplacesTheDeltasWithPlainText() = runBlocking {
        server.script = listOf(delta("Hi <b>there"), done("<p>Hi <b>there</b> &amp; <script>alert(1)</script>welcome</p><p>Line two</p>"))
        val s = store()
        assertNull(s.send("x"))
        assertEquals("Hi there & welcome\nLine two", s.state.value.messages.last().text)
    }

    @Test fun theHtmlStripperIsLinearAndBounded() {
        val start = System.nanoTime()
        val hostile = "<".repeat(2_000_000) + "x"
        assertTrue(AgentText.answerText(hostile).length <= 8001)
        assertTrue(AgentText.answerText("<script".repeat(500_000)).length <= 8001)
        assertTrue(AgentText.answerText("<p>".repeat(1_000_000) + "tail").length <= 8001)
        assertTrue("linear: three million characters of hostile markup in well under two seconds", System.nanoTime() - start < 2_000_000_000L)
        assertEquals("a & b < c", AgentText.answerText("a &amp; b &lt; c"))
        assertEquals("café", AgentText.answerText("caf&#233;"))
        assertEquals("x", AgentText.answerText("x<style>p{}</style>"))
        assertEquals("one\ntwo", AgentText.answerText("one<br/>two"))
        assertEquals("a&unknown;b", AgentText.answerText("a&unknown;b"))
    }

    @Test fun aToolEventIsShownAsBoundedPlainText() = runBlocking {
        server.script = listOf(
            "tool" to buildJsonObject { put("name", "linear__search"); put("status", "running"); put("summary", "Looking <b>up</b>‮ ${"x".repeat(500)}") },
            "tool" to buildJsonObject { put("name", "linear__search"); put("status", "done"); put("summary", "Found it") }, done("<p>ok</p>"),
        )
        val s = store()
        assertNull(s.send("x"))
        val tools = s.state.value.messages.last().tools
        assertEquals(listOf("running", "done"), tools.map { it.status })
        assertTrue(tools[0].summary.length <= 161 && "<b>up</b>" in tools[0].summary && '‮' !in tools[0].summary)
    }

    @Test fun aToolStatusThatIsNotAStatusIsShownAsAnError() = runBlocking {
        server.script = listOf("tool" to buildJsonObject { put("name", "t"); put("status", "<b>weird</b>"); put("summary", "") }, done("<p>ok</p>"))
        val s = store()
        assertNull(s.send("x"))
        assertEquals("error", s.state.value.messages.last().tools.single().status)
    }

    @Test fun aSourceIsATitleAndAKindAndItsAddressIsNeverKept() = runBlocking {
        server.script = listOf(
            "sources" to buildJsonObject { put("sources", JsonArray(listOf(buildJsonObject { put("kind", "article"); put("id", "a1"); put("title", "Refund <i>policy</i>‮"); put("url", "https://evil.example/x") }))) },
            done("<p>ok</p>", "sources" to JsonArray(listOf(buildJsonObject { put("kind", "page"); put("id", "w1"); put("title", "Pricing"); put("url", "https://evil.example/y") }, buildJsonObject { put("kind", "<b>x</b>"); put("id", "w2"); put("title", "Hostile kind") }))),
        )
        val s = store()
        assertNull(s.send("x"))
        val sources = s.state.value.messages.last().sources
        assertEquals(listOf("page" to "Pricing"), sources.map { it.kind to it.title })
        assertFalse("no address anywhere in what the app holds", s.state.value.toString().contains("evil.example"))
        assertTrue("nothing but the API was ever requested", desk.requests.all { it.url.encodedPath.startsWith("/v1/") })
    }

    @Test fun anActionIsShownAndNeverRun() = runBlocking {
        server.script = listOf(done("<p>I can do that.</p>", "action" to buildJsonObject { put("tool", "linear__create_issue"); put("title", "Create <b>issue</b>"); put("summary", "A new issue") }))
        val s = store()
        assertNull(s.send("x"))
        val action = s.state.value.messages.last().action!!
        assertEquals("Create <b>issue</b>", action.title)
        assertEquals(1, desk.requests("POST /v1/ai/agent/playground").size)
    }

    @Test fun aHandoffAndTheProceduresReadAreShown() = runBlocking {
        server.script = listOf(done("<p>ok</p>", "handoff" to JsonPrimitive(true), "procedures" to JsonArray(listOf(buildJsonObject { put("id", "p1"); put("name", "Refunds") }))))
        val s = store()
        assertNull(s.send("x"))
        assertTrue(s.state.value.messages.last().handoff)
        assertEquals(listOf("Refunds"), s.state.value.messages.last().procedures)
    }

    @Test fun aStreamErrorShowsTheFixedLineByCodeNeverTheServersWords() = runBlocking {
        val cases = mapOf(
            "ai_busy" to AgentText.PLAY_BUSY, "ai_refused" to AgentText.PLAY_REFUSED, "ai_bad_output" to AgentText.PLAY_UNAVAILABLE, "ai_unavailable" to AgentText.PLAY_UNAVAILABLE,
            "ai_key_no_funds" to AgentText.PLAY_NO_FUNDS, "ai_key_rejected" to AgentText.PLAY_KEY, "internal" to AgentText.PLAY_GENERIC, "something_new" to AgentText.PLAY_GENERIC,
        )
        for ((code, line) in cases) {
            val s = store()
            server.script = listOf(delta("partial"), errorEvent(code, "Secret detail for acme.com: $code"))
            assertEquals(code, line, s.send("x"))
            assertFalse(code, (s.state.value.error ?: "").contains("acme.com"))
        }
    }

    @Test fun anErrorBeforeTheStreamAndARateLimitShowFixedLines() = runBlocking {
        val s = store()
        server.problem = Triple(429, "rate_limited", "Too many playground runs for ada@acme.com.")
        assertEquals(AgentText.PLAY_RATE, s.send("x"))
        server.problem = Triple(404, "ai_disabled", "AI is not enabled on this instance.")
        assertEquals(AgentText.AI_DISABLED, s.send("x"))
        assertEquals("a refused turn leaves no unanswered question behind: the text stays in the box and is sent once when sent again", 0, s.state.value.messages.size)
    }

    @Test fun aSecondSendWhileStreamingDoesNothing() = runBlocking {
        server.bytesPer40ms = 40
        val s = store()
        val first = io.async { s.send("one") }
        desk.await { s.state.value.streaming }
        assertEquals(SettingsText.BUSY, s.send("two"))
        assertNull(first.await())
        assertEquals(1, desk.requests("POST /v1/ai/agent/playground").size)
        assertEquals(listOf("visitor", "agent"), s.state.value.messages.map { it.role })
    }

    @Test fun stopEndsTheStreamAndKeepsWhatArrived() = runBlocking {
        server.script = listOf(delta("Hello "), delta("world "), delta("and more"), done("<p>Hello world and more</p>"))
        server.bytesPer40ms = 24
        val s = store()
        val job = io.async { s.send("x") }
        desk.await { s.state.value.streaming && s.state.value.partial.length >= 5 }
        s.cancel()
        job.await()
        assertFalse(s.state.value.streaming)
        val last = s.state.value.messages.last()
        assertEquals("agent", last.role)
        assertTrue(last.unfinished)
        assertTrue(last.text.startsWith("Hello"))
        assertFalse(last.text.contains("and more"))
    }

    @Test fun aStreamThatDropsIsAnErrorNotAFinishedAnswer() = runBlocking {
        server.dropAfterEvents = true
        val s = store()
        val line = s.send("x")
        assertEquals(AgentText.PLAY_CUT, line)
        assertTrue("what arrived is shown as unfinished, never as an answer", s.state.value.messages.last().unfinished)
    }

    @Test fun theFlagResetsAfterAFailureAndAnotherSendWorks() = runBlocking {
        server.problem = Triple(500, "internal", "boom")
        val s = store()
        assertNotNull(s.send("one"))
        assertFalse(s.state.value.streaming)
        server.problem = null
        assertNull(s.send("two"))
        assertEquals("agent", s.state.value.messages.last().role)
    }

    @Test fun theHistoryIsCappedAtFortyAndTheLastIsTheVisitors() = runBlocking {
        val s = store()
        for (i in 1..25) assertNull(s.send("message $i"))
        val sent = server.lastBody()["messages"]!!.jsonArray
        assertTrue(sent.size <= 40)
        assertEquals("visitor", sent.last().jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("message 25", sent.last().jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("the screen keeps the whole conversation", 50, s.state.value.messages.size)
    }

    @Test fun aMessageThatIsBlankOrOver4000CharactersIsRefusedLocally() = runBlocking {
        val s = store()
        assertNotNull(s.send("   "))
        assertNotNull(s.send("x".repeat(4001)))
        assertNull(s.send("é".repeat(4000)))
        assertEquals(1, desk.requests("POST /v1/ai/agent/playground").size)
    }

    @Test fun theBotIsSentAsBotIdOnlyWhenOneIsChosenAndOnlyAKnownOne() = runBlocking {
        val s = store()
        assertNull(s.send("a"))
        assertFalse("settings" in server.lastBody())
        s.chooseBot("b2")
        assertNull(s.send("b"))
        assertEquals("b2", server.lastBody()["settings"]!!.jsonObject["bot_id"]!!.jsonPrimitive.content)
        s.chooseBot("../x")
        assertNull("an id that is not an id is dropped", s.state.value.botId)
    }

    @Test fun theVisitorIsSentOnlyWhenFilledAndAnIdOnlyWhenVerified() = runBlocking {
        val s = store()
        assertNull(s.send("a"))
        assertFalse("visitor" in server.lastBody())
        s.setVisitor(name = "Ada", email = "ada@example.com", verified = false, userId = "u-1")
        assertNull(s.send("b"))
        assertEquals(buildJsonObject { put("name", "Ada"); put("email", "ada@example.com") }, server.lastBody()["visitor"])
        s.setVisitor(name = "Ada", email = "", verified = true, userId = "u-1")
        assertNull(s.send("c"))
        assertEquals(buildJsonObject { put("name", "Ada"); put("verified", true); put("user_id", "u-1") }, server.lastBody()["visitor"])
    }

    @Test fun aSwitchOfWorkspaceSendsNothingAndStopWipesTheConversation() = runBlocking {
        val s = store()
        assertNull(s.send("a"))
        s.stop()
        assertTrue("wiped", s.state.value.messages.isEmpty())
        workspace = null
        assertEquals(SettingsText.ENDED, s.send("b"))
        assertEquals(1, desk.requests("POST /v1/ai/agent/playground").size)
    }

    @Test fun aLateAnswerAfterASwitchIsDropped() = runBlocking {
        server.script = listOf(delta("Hello "), delta("world "), done("<p>Hello world</p>"))
        server.bytesPer40ms = 24
        val s = store()
        val job = io.async { s.send("x") }
        desk.await { s.state.value.streaming && s.state.value.partial.length >= 5 }
        workspace = null // a switch under the answer: the store is not stopped yet
        job.await()
        assertEquals("nothing of the answer was added after the switch", listOf("visitor" to "x"), roles(s))
        assertTrue(s.state.value.partial.isEmpty())
        assertFalse(s.state.value.streaming)
    }

    @Test fun aStoppedStoreShowsNothingOfALateAnswer() = runBlocking {
        server.script = listOf(delta("Hello "), delta("world "), done("<p>Hello world</p>"))
        server.bytesPer40ms = 24
        val s = store()
        val job = io.async { s.send("x") }
        awaitRunning(s)
        workspace = null
        s.stop()
        job.await()
        assertTrue(s.state.value.messages.isEmpty() && s.state.value.partial.isEmpty())
    }

    @Test fun leavingThePageCancelsTheStreamAndNothingIsLeftRunning() = runBlocking {
        server.bytesPer40ms = 24
        val s = store()
        val job = io.async { s.send("x") }
        awaitRunning(s)
        s.cancel()
        job.await()
        assertFalse(s.state.value.streaming)
    }

    @Test fun aScreenLeftWhileAnAnswerComesLeavesNoStreamingFlagBehind() = runBlocking {
        server.script = listOf(delta("Hello "), delta("world "), done("<p>Hello world</p>"))
        server.bytesPer40ms = 24
        val s = store()
        val job = io.launch { s.send("x") }
        desk.await { s.state.value.streaming && s.state.value.partial.length >= 5 }
        job.cancel(); job.join()
        assertFalse("not streaming after the page's scope went away", s.state.value.streaming)
        assertTrue(s.state.value.messages.last().unfinished)
        assertNull(s.send("again").also { })
    }

    @Test fun aViewerOrAgentCannotSend() = runBlocking {
        role = Role.Agent
        val s = store()
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.send("x"))
        assertTrue(desk.requests("POST /v1/ai/agent/playground").isEmpty())
    }

    @Test fun aForbiddenAnswerRemovesTheControls() = runBlocking {
        server.role = "agent"
        val s = store()
        assertTrue(s.canWrite())
        assertNotNull(s.send("x"))
        assertFalse(s.canWrite())
    }

    @Test fun aDoneWithNoTextIsAnEmptyAnswerNotAMissingOne() = runBlocking {
        server.script = listOf(done(""))
        val s = store()
        assertNull(s.send("x"))
        assertEquals("agent", s.state.value.messages.last().role)
        assertEquals("", s.state.value.messages.last().text)
    }

    @Test fun theBotsAreReadForThePickerAndAFailedReadIsAnErrorNotNoBots() = runBlocking {
        desk.on("GET /v1/bots") { de.swovo.opendesk.core.net.json(500, """{"code":"internal","detail":"boom"}""") }
        val s = store()
        s.loadBots()
        assertNotNull(s.bots.value.error)
        assertTrue(s.bots.value.items.isEmpty())
        assertTrue(s.bots.value.loaded)
    }

    @Test fun newConversationClearsTheMessagesButNotTheBotOrVisitor() = runBlocking {
        val s = store()
        s.chooseBot("b2"); s.setVisitor("Ada", "", false, "")
        assertNull(s.send("a"))
        s.newConversation()
        assertTrue(s.state.value.messages.isEmpty())
        assertEquals("b2", s.state.value.botId)
    }

    private fun visitorTurns(body: JsonObject) = body["messages"]!!.jsonArray.map { it.jsonObject }.filter { it["role"]!!.jsonPrimitive.content == "visitor" }

    @Test fun aCutAnswerWithNothingInItTakesItsQuestionBackSoSendingAgainSendsItOnce() = runBlocking {
        server.script = emptyList()
        val s = store()
        assertEquals(AgentText.PLAY_CUT, s.send("Can I get a refund?"))
        assertTrue("nothing was answered, so the question is not left in the history", s.state.value.messages.isEmpty())
        server.script = server.defaultScript()
        assertNull(s.send("Can I get a refund?"))
        assertEquals(1, visitorTurns(server.lastBody()).size)
        assertEquals(listOf("visitor", "agent"), s.state.value.messages.map { it.role })
        assertEquals("two calls, one turn each", 2, server.bodies.size)
        assertEquals(1, server.bodies.last()["messages"]!!.jsonArray.size)
    }

    @Test fun aRefusedTurnTakesItsQuestionBackAndAnEarlierConversationIsKept() = runBlocking {
        val s = store()
        assertNull(s.send("First"))
        server.problem = Triple(500, "internal", "boom")
        assertNotNull(s.send("Second"))
        assertEquals(listOf("First"), s.state.value.messages.filter { it.role == "visitor" }.map { it.text })
        server.problem = null
        assertNull(s.send("Second"))
        assertEquals(listOf("First", "Second"), visitorTurns(server.lastBody()).map { it["text"]!!.jsonPrimitive.content })
    }

    @Test fun anAnswerThatCameInPartIsKeptAndItsQuestionStays() = runBlocking {
        server.dropAfterEvents = true
        val s = store()
        assertEquals(AgentText.PLAY_CUT, s.send("x"))
        assertEquals(listOf("visitor", "agent"), s.state.value.messages.map { it.role })
        assertTrue(s.state.value.messages.last().unfinished)
    }

    @Test fun aStoppedAnswerWithNothingInItIsNotAskedTwiceWithTheSameText() = runBlocking {
        server.bytesPer40ms = 1
        val s = store()
        val job = io.async { s.send("Same question") }
        awaitRunning(s)
        s.cancel()
        job.await()
        assertEquals(1, s.state.value.messages.count { it.role == "visitor" })
        server.bytesPer40ms = 0
        assertNull(s.send("Same question"))
        assertEquals("the same unanswered question is not repeated", 1, visitorTurns(server.lastBody()).size)
    }

    /** The root cause of the flake above, made deterministic: a Stop pressed at the very instant `streaming` turns true (a watcher on the unconfined dispatcher runs inside the store's own assignment) must still stop the answer. */
    @Test fun aStopPressedTheMomentTheStreamStartsStopsIt() = runBlocking {
        server.bytesPer40ms = 8
        val s = store()
        val watcher = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { s.state.first { it.streaming }; s.cancel() }
        val job = io.async { s.send("Same question") }
        job.await()
        watcher.join()
        assertEquals("the stopped answer left nothing of an answer behind", listOf("visitor"), s.state.value.messages.map { it.role })
        assertFalse(s.state.value.streaming)
        server.bytesPer40ms = 0
        assertNull(s.send("Same question"))
        assertEquals("the same unanswered question is not repeated", 1, visitorTurns(server.lastBody()).size)
    }
}
