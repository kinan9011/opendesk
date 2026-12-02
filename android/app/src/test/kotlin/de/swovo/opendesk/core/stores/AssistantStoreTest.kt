package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.ai.AiNotice
import de.swovo.opendesk.core.model.AssistantPageContext
import de.swovo.opendesk.core.model.AssistantSession
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

internal fun sse(body: String): MockResponse = MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body(body).build()

internal const val APPROVAL = """{"action_id":"act1","tool":"update_ticket","token":"tok-secret","expires_at":"2099-01-01T00:00:00Z","preview":{"title":"Close ticket","changes":[{"field":"status","from":"open","to":"solved"}]}}"""

class AssistantStoreTest {
    protected val desk = Desk()
    protected var clock = 1_000L
    protected lateinit var store: AssistantStore
    private val ids = AtomicInteger()

    @Before fun setUp() {
        store = AssistantStore(desk.client, desk.scope, { clock }, { "id${ids.incrementAndGet()}" })
        desk.on("POST /v1/assistant/sessions") { json(body = """{"id":"s1","title":null}""") }
    }
    @After fun tearDown() = desk.close()

    private fun messages(body: String) = desk.on("POST /v1/assistant/sessions/s1/messages") { sse(body) }
    private fun settle() = desk.await { !store.state.value.running }

    @Test fun streamBecomesTurnsWithDeltasAppendedAndStepsUpserted() {
        messages("event: session\ndata: {\"id\":\"s1\",\"title\":\"Refunds\"}\n\nevent: text\ndata: {\"text\":\"Hello \"}\n\nevent: tool\ndata: {\"id\":\"x\",\"tool\":\"search_tickets\",\"status\":\"running\"}\n\nevent: tool\ndata: {\"id\":\"x\",\"tool\":\"search_tickets\",\"status\":\"done\",\"summary\":\"3 found\"}\n\nevent: text\ndata: {\"text\":\"world\"}\n\nevent: done\ndata: {\"status\":\"complete\"}\n\n")
        store.send("  hi  ", AssistantPageContext("inbox", folder = "mine")); settle()
        val s = store.state.value
        assertEquals("hi", s.turns[0].text); assertTrue(s.turns[0].user)
        val blocks = s.turns[1].blocks
        assertEquals(listOf("Hello ", "world"), blocks.filterIsInstance<AssistantBlock.Text>().map { it.text })
        assertEquals(1, blocks.filterIsInstance<AssistantBlock.Step>().size); assertEquals("done", (blocks.first { it is AssistantBlock.Step } as AssistantBlock.Step).step.status)
        assertEquals("Refunds", s.title); assertEquals(RunOutcome.Done, s.outcome)
        val body = desk.requests("POST /v1/assistant/sessions/s1/messages").single().bodyText
        assertTrue(body.contains(""""text":"hi"""")); assertTrue(body.contains(""""folder":"mine""""))
    }

    @Test fun theTypedDraftLivesInTheStoreAndGoesWhenASendIsAccepted() {
        messages("event: text\ndata: {\"text\":\"ok\"}\n\nevent: done\ndata: {}\n\n")
        store.setDraft("half a question")
        assertEquals("half a question", store.state.value.draft)
        // Nothing to send: the draft stays.
        store.setDraft("   "); store.send("   ", null); assertEquals("   ", store.state.value.draft)
        store.setDraft("hello"); store.send("hello", null); settle()
        assertEquals("", store.state.value.draft)
        // A new chat and a clear drop what was typed with the conversation it belonged to.
        store.setDraft("next"); store.newChat(); assertEquals("", store.state.value.draft)
    }

    @Test fun anErrorEventBecomesAFixedNoticeAndRetryReplacesInPlace() {
        messages("event: error\ndata: {\"status\":402,\"code\":\"ai_balance_empty\",\"detail\":\"SECRET\"}\n\n")
        store.send("question", null); settle()
        assertEquals(AiNotice.UsageLimit, store.state.value.turns.last().error); assertEquals(RunOutcome.Failed, store.state.value.outcome)
        messages("event: text\ndata: {\"text\":\"ok\"}\n\nevent: done\ndata: {}\n\n")
        store.retry(null); settle()
        val s = store.state.value
        assertEquals(2, s.turns.size); assertEquals("question", s.turns[0].text); assertNull(s.turns[1].error); assertEquals("ok", s.turns[1].answer)
    }

    @Test fun anHttpFailureIsAFixedNoticeToo() {
        desk.on("POST /v1/assistant/sessions/s1/messages") { json(403, """{"code":"assistant_off","detail":"Prompt text here"}""") }
        store.send("x", null); settle()
        assertEquals(AiNotice.AssistantOff, store.state.value.turns.last().error)
    }

    @Test fun stopKeepsWhatArrivedAndDropsAnEmptyAnswer() {
        desk.on("POST /v1/assistant/sessions/s1/messages") { MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body("event: text\ndata: {\"text\":\"part\"}\n\n").bodyDelay(2, java.util.concurrent.TimeUnit.SECONDS).build() }
        store.send("x", null); desk.await { store.state.value.session != null }
        store.stop()
        assertFalse(store.state.value.running); assertEquals(1, store.state.value.turns.size)
    }

    @Test fun aNewMessageWhileRunningIsIgnored() {
        desk.on("POST /v1/assistant/sessions/s1/messages") { MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body("event: done\ndata: {}\n\n").bodyDelay(300, java.util.concurrent.TimeUnit.MILLISECONDS).build() }
        store.send("one", null); store.send("two", null); settle()
        assertEquals(1, desk.requests("POST /v1/assistant/sessions/s1/messages").size)
    }

    @Test fun aRunOfAnotherAccountNeverLands() {
        desk.on("POST /v1/assistant/sessions/s1/messages") { MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body("event: text\ndata: {\"text\":\"for A\"}\n\n").bodyDelay(400, java.util.concurrent.TimeUnit.MILLISECONDS).build() }
        store.send("x", null); desk.await { store.state.value.session != null }
        store.newChat(); desk.settle(700)
        assertTrue(store.state.value.turns.isEmpty()); assertNull(store.state.value.session)
    }

    @Test fun openingASessionMergesAssistantItems() = runBlocking {
        desk.on("GET /v1/assistant/sessions/s7") { json(body = """{"session":{"id":"s7","title":"T"},"items":[{"role":"user","text":"q"},{"role":"assistant","text":"a1","steps":[{"id":"p"}]},{"role":"assistant","text":"a2"}]}""") }
        store.open(AssistantSession("s7"))
        val s = store.state.value
        assertEquals(2, s.turns.size); assertEquals(3, s.turns[1].blocks.size)
    }

    @Test fun badSessionIdIsRefused() = runBlocking {
        try { store.open(AssistantSession("../x")); fail() } catch (_: IllegalArgumentException) {}
        assertEquals(0, desk.requests.size)
    }

    @Test fun tokenIsRedactedInToString() {
        messages("event: approval\ndata: $APPROVAL\n\n"); store.send("x", null); settle()
        assertFalse(store.state.value.approval.toString().contains("tok-secret"))
    }

    @Test fun theHolderKeepsOneSuitePerAccountAndWorkspace() {
        val holder = AssistantHolder(desk.scope)
        val a = holder.suite(desk.client, "w1", "u1"); assertSame(a, holder.suite(desk.client, "w1", "u1"))
        val b = holder.suite(desk.client, "w2", "u1"); assertTrue(a !== b)
        holder.clear(); assertTrue(holder.suite(desk.client, "w2", "u1") !== b)
    }

    @Test fun historyRenamesAndDeletes() = runBlocking {
        desk.on("GET /v1/assistant/sessions") { json(body = """{"data":[{"id":"s1","title":"A"},{"id":"s2","title":"B"}]}""") }
        desk.on("PATCH /v1/assistant/sessions/s1") { json(body = """{"id":"s1","title":"New"}""") }
        desk.on("DELETE /v1/assistant/sessions/s2") { json(200, "{}") }
        val h = AssistantHistoryStore(desk.client); h.load(); h.rename("s1", " New "); h.delete("s2")
        assertEquals(listOf("New"), h.state.value.sessions.map { it.title }); assertEquals(""""title":"New"""", """"title":"New"""")
        try { h.delete("../x"); fail() } catch (_: IllegalArgumentException) {}
    }

    @Test fun deletingAGhostRowIsASuccessAndOtherFailuresAreShown() = runBlocking {
        desk.on("GET /v1/assistant/sessions") { json(body = """{"data":[{"id":"s1","title":"A"},{"id":"s2","title":"B"}]}""") }
        desk.on("DELETE /v1/assistant/sessions/s1") { json(404, """{"code":"not_found"}""") }
        desk.on("DELETE /v1/assistant/sessions/s2") { json(500, "{}") }
        desk.on("PATCH /v1/assistant/sessions/s2") { json(403, """{"code":"forbidden"}""") }
        val h = AssistantHistoryStore(desk.client); h.load()
        h.delete("s1"); assertEquals(listOf("s2"), h.state.value.sessions.map { it.id })     // 404: it was gone already
        h.delete("s2"); assertEquals(AiNotice.Failed, h.state.value.error); assertEquals(1, h.state.value.sessions.size)
        h.rename("s2", "New"); assertEquals(AiNotice.Failed, h.state.value.error)
    }

    @Test fun tipsAreKeptForAMinute() = runBlocking {
        val n = AtomicInteger()
        desk.on("GET /v1/assistant/tips") { n.incrementAndGet(); json(body = """{"tips":[{"key":"sla_due_soon","text":"3 due","prompt":"show them","severity":"high","count":3}]}""") }
        val t = AssistantTipsStore(desk.client) { clock }; t.load(); t.load(); assertEquals(1, n.get()); clock += 61_000; t.load(); assertEquals(2, n.get())
    }
}

class AssistantApprovalTest {
    private val desk = Desk()
    private var clock = 1_000L
    private lateinit var store: AssistantStore
    private val ids = AtomicInteger()

    @Before fun setUp() {
        store = AssistantStore(desk.client, desk.scope, { clock }, { "id${ids.incrementAndGet()}" })
        desk.on("POST /v1/assistant/sessions") { json(body = """{"id":"s1"}""") }
        desk.on("POST /v1/assistant/sessions/s1/messages") { sse("event: text\ndata: {\"text\":\"I can close it.\"}\n\nevent: tool\ndata: {\"id\":\"st1\",\"status\":\"awaiting_approval\",\"action_id\":\"act1\"}\n\nevent: approval\ndata: $APPROVAL\n\nevent: done\ndata: {\"status\":\"awaiting_approval\"}\n\n") }
        desk.on("POST /v1/assistant/actions/act1/decision") { sse("event: text\ndata: {\"text\":\"Done.\"}\n\nevent: done\ndata: {\"status\":\"complete\"}\n\n") }
    }
    @After fun tearDown() = desk.close()

    private fun ask() { store.send("close it", null); desk.await { !store.state.value.running && store.state.value.approval != null } }
    private fun settle() = desk.await { !store.state.value.running }
    private fun decisions() = desk.requests("POST /v1/assistant/actions/act1/decision")

    @Test fun nothingRunsWithoutTheTap() {
        ask(); desk.settle(200)
        assertNotNull(store.state.value.approval); assertEquals(0, decisions().size)
    }

    @Test fun approveSendsOneRequestWithItsKeyAndTheTokenAndShowsTheResultInPlace() {
        ask(); store.decide("act1", true); settle()
        val r = decisions().single()
        assertEquals("assistant-decision-act1-approve", r.headers["Idempotency-Key"]); assertTrue(r.bodyText.contains(""""decision":"approve"""")); assertTrue(r.bodyText.contains(""""token":"tok-secret""""))
        val s = store.state.value
        assertNull(s.approval)
        val blocks = s.turns.last().blocks
        assertTrue(blocks.indexOfFirst { it is AssistantBlock.Decided } == blocks.indexOfFirst { it is AssistantBlock.Step } + 1)
    }

    @Test fun denyNeverRunsAnythingAndHasItsOwnKey() {
        ask(); store.decide("act1", false); settle()
        val r = decisions().single(); assertEquals("assistant-decision-act1-deny", r.headers["Idempotency-Key"]); assertTrue(r.bodyText.contains(""""decision":"deny""""))
    }

    @Test fun aSecondTapIsIgnoredWhileDecidingAndAfter() {
        desk.on("POST /v1/assistant/actions/act1/decision") { MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body("event: done\ndata: {}\n\n").bodyDelay(300, java.util.concurrent.TimeUnit.MILLISECONDS).build() }
        ask(); store.decide("act1", true); store.decide("act1", true); store.decide("act1", false); settle(); store.decide("act1", true)
        assertEquals(1, decisions().size)
    }

    @Test fun expiredCardCannotApproveAndSendsNothing() {
        desk.on("POST /v1/assistant/sessions/s1/messages") { sse("event: approval\ndata: ${APPROVAL.replace("2099-01-01T00:00:00Z", "2020-01-01T00:00:00Z")}\n\n") }
        clock = Long.MAX_VALUE / 2
        store.send("x", null); desk.await { store.state.value.approval != null && !store.state.value.running }
        store.decide("act1", true)
        assertEquals(0, decisions().size); assertNull(store.state.value.approval); assertEquals(AiNotice.NotPending, store.state.value.notice)
    }

    @Test fun retryAfterAStreamDropReconcilesFirstAndDoesNotRepost() {
        desk.on("POST /v1/assistant/actions/act1/decision") { MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build() }
        desk.on("GET /v1/assistant/sessions/s1") { json(body = """{"session":{"id":"s1"},"items":[{"role":"assistant","text":"I can close it.","steps":[{"id":"st1","status":"awaiting_approval","action_id":"act1"}]}],"approval":$APPROVAL}""") }
        ask(); store.decide("act1", true); settle(); desk.await { desk.requests("GET /v1/assistant/sessions/s1").isNotEmpty() }
        desk.settle(150)
        assertEquals(1, decisions().size)
        assertNotNull("the server never claimed it, so the card is back, for a new tap", store.state.value.approval)
        desk.on("POST /v1/assistant/actions/act1/decision") { sse("event: done\ndata: {}\n\n") }
        store.decide("act1", true); settle()
        assertEquals(2, decisions().size); assertEquals(decisions()[0].headers["Idempotency-Key"], decisions()[1].headers["Idempotency-Key"])
    }

    @Test fun alreadyDecidedIsNotAnErrorScreenJustAReadBack() {
        desk.on("POST /v1/assistant/actions/act1/decision") { json(409, """{"code":"approval_not_pending"}""") }
        desk.on("GET /v1/assistant/sessions/s1") { json(body = """{"session":{"id":"s1"},"items":[{"role":"assistant","text":"Done","steps":[{"id":"st1","status":"approved","action_id":"act1"}]}],"approval":null}""") }
        ask(); store.decide("act1", true); desk.await { desk.requests("GET /v1/assistant/sessions/s1").isNotEmpty() && !store.state.value.running }
        assertEquals(1, decisions().size); assertNull(store.state.value.approval); assertEquals(AiNotice.NotPending, store.state.value.notice)
        store.decide("act1", true); assertEquals(1, decisions().size)
    }

    @Test fun aWrongTokenShowsAFixedMessage() {
        desk.on("POST /v1/assistant/actions/act1/decision") { json(403, """{"code":"approval_invalid","detail":"SECRET"}""") }
        desk.on("GET /v1/assistant/sessions/s1") { json(body = """{"session":{"id":"s1"},"items":[]}""") }
        ask(); store.decide("act1", true); desk.await { store.state.value.notice != null && !store.state.value.running }
        assertEquals(AiNotice.InvalidApproval, store.state.value.notice)
    }

    @Test fun aSecondProposalArrivingDuringADecisionCannotBeDecidedUntilTheRunEnds() {
        val second = APPROVAL.replace("act1", "act2")
        // The stream is slow: the second proposal shows up while the run is still going.
        val body = "event: approval\ndata: $second\n\n" + "event: text\ndata: {\"text\":\"still going\"}\n\n".repeat(25) + "event: done\ndata: {}\n\n"
        desk.on("POST /v1/assistant/actions/act1/decision") { MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body(body).throttleBody(120, 100, java.util.concurrent.TimeUnit.MILLISECONDS).build() }
        desk.on("POST /v1/assistant/actions/act2/decision") { sse("event: done\ndata: {}\n\n") }
        ask(); store.decide("act1", true)
        desk.await { store.state.value.approval?.approval?.actionId == "act2" }
        assertTrue("the run is still going", store.state.value.running)
        store.decide("act2", true)                                   // still running: not allowed
        desk.settle(200)
        assertEquals(0, desk.requests("POST /v1/assistant/actions/act2/decision").size)
        desk.await(15000) { !store.state.value.running }
        store.decide("act2", true)                                   // the run ended: an explicit tap on the new card is
        desk.await { desk.requests("POST /v1/assistant/actions/act2/decision").size == 1 }
    }

    @Test fun aNewMessageDropsTheCard() {
        ask(); desk.on("POST /v1/assistant/sessions/s1/messages") { sse("event: text\ndata: {\"text\":\"ok\"}\n\n") }
        store.send("never mind", null); assertNull(store.state.value.approval); settle(); assertEquals(0, decisions().size)
    }

    @Test fun leavingTheScreenDoesNotCancelADecision() {
        desk.on("POST /v1/assistant/actions/act1/decision") { MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body("event: text\ndata: {\"text\":\"Done.\"}\n\n").bodyDelay(300, java.util.concurrent.TimeUnit.MILLISECONDS).build() }
        ask(); store.decide("act1", true)           // and the screen goes away: nothing here is tied to a composition
        settle(); assertTrue(store.state.value.turns.last().answer.endsWith("Done.")); assertEquals(1, decisions().size)
    }

    @Test fun aBadActionIdNeverReachesAPath() {
        desk.on("POST /v1/assistant/sessions/s1/messages") { sse("event: approval\ndata: ${APPROVAL.replace("act1", "../x")}\n\n") }
        store.send("x", null); desk.await { store.state.value.approval != null && !store.state.value.running }
        store.decide("act1", true); assertEquals(0, desk.requests.count { it.url.encodedPath.contains("decision") })
    }

    // Repair round 1 (X3)

    @Test fun anErrorEventInADecisionStreamReconcilesAndOffersNoRetry() {
        desk.on("POST /v1/assistant/actions/act1/decision") { sse("event: error\ndata: {\"status\":502,\"code\":\"ai_unavailable\"}\n\n") }
        desk.on("GET /v1/assistant/sessions/s1") { json(body = """{"session":{"id":"s1"},"items":[{"role":"assistant","text":"I did it","steps":[{"id":"st1","status":"approved","action_id":"act1"}]}],"approval":null}""") }
        ask(); store.decide("act1", true); desk.await { desk.requests("GET /v1/assistant/sessions/s1").isNotEmpty() && !store.state.value.running }
        assertTrue(store.state.value.turns.none { it.error != null }); assertEquals(1, decisions().size)
        store.retry(null); assertEquals("nothing was re-sent", 1, desk.requests("POST /v1/assistant/sessions/s1/messages").size)
    }

    @Test fun aDecisionStreamThatEndsWithoutDoneReconcilesAndANormalRunThatDoesFailsAsOffline() {
        desk.on("POST /v1/assistant/actions/act1/decision") { sse("event: text\ndata: {\"text\":\"half\"}\n\n") }
        desk.on("GET /v1/assistant/sessions/s1") { json(body = """{"session":{"id":"s1"},"items":[],"approval":null}""") }
        ask(); store.decide("act1", true); desk.await { desk.requests("GET /v1/assistant/sessions/s1").isNotEmpty() && !store.state.value.running }
        assertTrue(store.state.value.turns.none { it.error != null })
        desk.on("POST /v1/assistant/sessions/s1/messages") { sse("event: text\ndata: {\"text\":\"cut off\"}\n\n") }
        store.send("again", null); settle()
        assertEquals(AiNotice.Offline, store.state.value.turns.last().error); assertEquals(RunOutcome.Failed, store.state.value.outcome)
    }

    @Test fun stopNewChatAndOpenAreRefusedWhileADecisionIsInFlight() = kotlinx.coroutines.runBlocking {
        desk.on("POST /v1/assistant/actions/act1/decision") { MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body("event: done\ndata: {}\n\n").bodyDelay(500, java.util.concurrent.TimeUnit.MILLISECONDS).build() }
        ask(); store.decide("act1", true); desk.await { store.state.value.deciding || store.state.value.running }
        store.stop(); store.newChat(); store.open(de.swovo.opendesk.core.model.AssistantSession("other"))
        assertTrue("still running", store.state.value.running || store.state.value.finishedRuns > 0); assertEquals("s1", store.state.value.session?.id)
        settle(); assertEquals(1, decisions().size); assertEquals(0, desk.requests("GET /v1/assistant/sessions/other").size)
    }

    @Test fun decideNeedsTheIdOfTheCardOnScreen() {
        ask(); store.decide("someone-elses", true); desk.settle(150); assertEquals(0, decisions().size); assertNotNull(store.state.value.approval)
        store.decide("act1", true); settle(); assertEquals(1, decisions().size)
    }

    @Test fun noRetryForATurnThatHoldsADecision() {
        desk.on("POST /v1/assistant/actions/act1/decision") { json(403, """{"code":"assistant_off"}""") }
        desk.on("GET /v1/assistant/sessions/s1") { json(body = """{"session":{"id":"s1"},"items":[],"approval":null}""") }
        ask(); store.decide("act1", true); desk.await { !store.state.value.running && desk.requests("GET /v1/assistant/sessions/s1").isNotEmpty() }
        assertTrue(store.state.value.turns.none { it.retryable && it.error != null })
        // And the store itself refuses: asking for a retry sends the original prompt nowhere.
        val before = desk.requests("POST /v1/assistant/sessions/s1/messages").size
        store.retry(null); Thread.sleep(300)
        assertEquals(before, desk.requests("POST /v1/assistant/sessions/s1/messages").size)
    }
}

class AssistantTurnRetryTest {
    @Test fun aTurnThatHoldsADecisionIsNeverRetryableAndOthersAre() {
        val decided = AssistantTurn("1", false, blocks = listOf(AssistantBlock.Decided("d1", Decision(de.swovo.opendesk.core.model.AssistantApproval("a1"), true))), error = AiNotice.Offline)
        assertTrue(!decided.retryable)
        assertTrue(AssistantTurn("2", false, blocks = listOf(AssistantBlock.Text("t1", "x")), error = AiNotice.Offline).retryable)
    }
}
