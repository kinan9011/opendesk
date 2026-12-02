package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.agent.OverviewRules
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.SettingsText
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** The agent overview store on its model server (`OverviewServer`, from `agent_api.go`, `setup_api.go` and `agent_review.go`). */
class AgentOverviewStoreTest : AgentRig() {
    private val server = OverviewServer(desk)
    private val day = LocalDate.of(2026, 3, 10)
    private fun store() = AgentOverviewStore(desk.client, bound, gate(), scope) { day }
    private fun loaded(): AgentOverviewStore = store().also { runBlocking { it.load() } }

    @Test fun theReportAsksTheRangeAsDatesEndingToday() = runBlocking {
        val s = loaded()
        val q = desk.requests("GET /v1/ai/agent/report").last().url
        assertEquals("2026-02-09", q.queryParameter("from"))
        assertEquals("2026-03-10", q.queryParameter("to"))
        s.setRange(OverviewRules.Range.Week)
        val w = desk.requests("GET /v1/ai/agent/report").last().url
        assertEquals("2026-03-04", w.queryParameter("from"))
        assertEquals(10, s.state.value.report!!.conversations)
    }

    @Test fun theFiguresAreTheServers() = runBlocking {
        val r = loaded().state.value.report!!
        assertEquals(1.25, r.usd, 0.0); assertEquals(3, r.up); assertEquals(1, r.down); assertEquals(6, r.resolved)
        assertEquals("shop__lookup_order", r.tools.single().tool)
    }

    @Test fun aLateReportForAnotherRangeIsDropped() = runBlocking {
        server.byRange = true
        val release = java.util.concurrent.CountDownLatch(1); server.holdNextReport = release
        val s = store()
        val slow = async(kotlinx.coroutines.Dispatchers.IO) { s.loadReport() }          // the month: held at the server
        desk.await { desk.requests("GET /v1/ai/agent/report").isNotEmpty() }
        s.setRange(OverviewRules.Range.Quarter)                                          // the quarter answers first
        assertEquals(90, s.state.value.report!!.conversations)
        release.countDown(); slow.await()                                                // the month's answer arrives last
        assertEquals(OverviewRules.Range.Quarter, s.state.value.range)
        assertEquals(2, desk.requests("GET /v1/ai/agent/report").size)
        assertEquals("the quarter's figures, not the slow month's", 90, s.state.value.report!!.conversations)
        assertEquals("2025-12-11", desk.requests("GET /v1/ai/agent/report").last().url.queryParameter("from"))
    }

    @Test fun aFailedReportIsAnErrorRowNotZeros() = runBlocking {
        server.failNext = 500 to "internal"
        val s = store(); s.loadReport()
        assertNull(s.state.value.report); assertNotNull(s.state.value.reportError); assertTrue(s.state.value.reportLoaded)
    }

    @Test fun aFailedSetupDoesNotHideTheReportAndIsItsOwnError() = runBlocking {
        desk.on("GET /v1/ai/agent/setup") { json(500, """{"code":"internal","detail":"boom"}""") }
        val s = loaded()
        assertNotNull(s.state.value.report); assertNotNull(s.state.value.setupError); assertNull(s.state.value.setup)
        assertNull(s.state.value.reviewError)
    }

    @Test fun aFailedReviewIsItsOwnErrorNeverNothingToReview() = runBlocking {
        desk.on("GET /v1/ai/agent/review") { json(500, """{"code":"internal","detail":"boom"}""") }
        val s = loaded()
        assertNotNull(s.state.value.reviewError); assertTrue(s.state.value.review.isEmpty()); assertNotNull(s.state.value.report)
    }

    @Test fun dismissRemovesOnlyAfterTheAnswerAndA404RemovesToo() = runBlocking {
        server.seedReview("m1"); server.seedReview("m2")
        val s = loaded()
        assertEquals(2, s.state.value.review.size)
        assertNull(s.dismiss("m1"))
        assertEquals(listOf("m2"), s.state.value.review.map { it.id })
        server.review.remove("m2")
        assertEquals("That reply isn't here any more.", s.dismiss("m2"))
        assertTrue(s.state.value.review.isEmpty())
    }

    @Test fun aFailedDismissLeavesTheRowAndSaysSo() = runBlocking {
        server.seedReview("m1")
        val s = loaded()
        server.failNext = 500 to "internal"
        assertNotNull(s.dismiss("m1"))
        assertEquals(listOf("m1"), s.state.value.review.map { it.id })
        assertFalse("m1" in s.state.value.busy)
    }

    @Test fun aSecondDismissWhileItRunsSendsNothing() = runBlocking {
        server.seedReview("m1"); server.seedReview("m2")
        val s = loaded()
        val hold = java.util.concurrent.CountDownLatch(1)
        desk.on("POST /v1/ai/agent/review/m1/dismiss") { hold.await(10, java.util.concurrent.TimeUnit.SECONDS); Answers.empty204() }
        val first = async(kotlinx.coroutines.Dispatchers.IO) { s.dismiss("m1") }
        desk.await { desk.requests("POST /v1/ai/agent/review/m1/dismiss").isNotEmpty() }
        assertEquals(SettingsText.BUSY, s.dismiss("m2"))
        hold.countDown(); first.await()
        assertTrue(desk.requests("POST /v1/ai/agent/review/m2/dismiss").isEmpty())
    }

    @Test fun improveSendsOnlyTheKeysGivenAndTheReplyLeavesTheQueue() = runBlocking {
        server.seedReview("m1")
        val s = loaded()
        assertNull(s.improve("m1", "  Where is my order?  ", " It ships in two days. ", saveTest = false))
        val b = bodyOf("POST /v1/ai/agent/improve")
        assertEquals(setOf("question", "answer", "message_id"), b.keys)
        assertEquals("Where is my order?", b["question"]!!.jsonPrimitive.content)
        assertEquals("It ships in two days.", b["answer"]!!.jsonPrimitive.content)
        assertTrue(s.state.value.review.isEmpty())
        assertNull(s.improve(null, "Do you ship to Norway?", "Yes.", saveTest = true))
        val c = bodyOf("POST /v1/ai/agent/improve")
        assertEquals(setOf("question", "answer", "save_test"), c.keys)
    }

    @Test fun improveRefusesWhatTheServerRefusesBeforeSending() = runBlocking {
        val s = loaded()
        assertNotNull(s.improve(null, "ab", "x", false)); assertNotNull(s.improve(null, "abc", "   ", false)); assertNotNull(s.improve(null, "x".repeat(4001), "a", false)); assertNotNull(s.improve(null, "abc", "y".repeat(4001), false))
        assertNull(s.improve(null, "é".repeat(4000), "ö".repeat(4000), false))
        assertEquals(1, desk.requests("POST /v1/ai/agent/improve").size)
    }

    @Test fun improveIsOneAttemptAndAReplayedAnswerRunsOnce() = runBlocking {
        server.seedReview("m1")
        val s = loaded()
        desk.loseAnswers.set(8) // the server commits it and the answer never arrives
        assertNotNull("the answer was lost: the caller is told", s.improve("m1", "Where is my order?", "Soon.", false))
        assertEquals("the server ran it", 1, server.improved.size)
        desk.loseAnswers.set(0)
        assertNull(s.improve("m1", "Where is my order?", "Soon.", false))
        val keys = desk.requests("POST /v1/ai/agent/improve").map { it.headers["Idempotency-Key"] }.distinct()
        assertEquals("one key for every try", 1, keys.size); assertNotNull(keys[0])
        assertEquals("the retry replayed: still run once", 1, server.improved.size)
        assertTrue(desk.replayed.get() >= 1)
    }

    @Test fun aChangedAnswerIsANewAttempt() = runBlocking {
        val s = loaded()
        server.snippetsAvailable = false
        assertEquals(OverviewText.KNOWLEDGE_UNAVAILABLE, s.improve(null, "Do you ship?", "Yes.", false))
        server.snippetsAvailable = true
        assertNull(s.improve(null, "Do you ship?", "Yes, worldwide.", false))
        val keys = desk.requests("POST /v1/ai/agent/improve").map { it.headers["Idempotency-Key"] }
        assertTrue(keys[0] != keys[1])
    }

    @Test fun theKeyHoldsOnlyADigestNeverTheTypedText() = runBlocking {
        val s = loaded()
        assertNull(s.improve(null, "A secret question about Acme", "A secret answer for Acme", false))
        val key = desk.requests("POST /v1/ai/agent/improve").last().headers["Idempotency-Key"]!!
        assertFalse(key.contains("Acme"))
        val field = s.javaClass.getDeclaredField("improveKey").also { it.isAccessible = true }.get(s)
        val held = field.javaClass.declaredFields.onEach { it.isAccessible = true }.mapNotNull { runCatching { it.get(field) }.getOrNull() }.joinToString("|") { it.toString() }
        assertFalse("the key object holds no typed text: $held", held.contains("Acme"))
    }

    @Test fun aTestLimitAndTheOtherRefusalsMapToFixedLines() = runBlocking {
        val s = loaded()
        server.tests = 200
        assertEquals(OverviewText.TEST_LIMIT, s.improve(null, "Do you ship?", "Yes.", saveTest = true))
        server.failNext = 503 to "knowledge_unavailable"
        assertEquals(OverviewText.KNOWLEDGE_UNAVAILABLE, s.improve(null, "Do you ship?", "Yes.", false))
    }

    @Test fun anImproveForAGoneReplyRemovesItAndSaysSo() = runBlocking {
        server.seedReview("m1")
        val s = loaded()
        server.review.remove("m1")
        assertEquals(OverviewText.REPLY_GONE, s.improve("m1", "Where is my order?", "Soon.", false))
        assertTrue(s.state.value.review.isEmpty())
    }

    @Test fun aRefusedWriteTakesTheControlsAway() = runBlocking {
        server.seedReview("m1")
        val s = loaded()
        assertTrue(s.canWrite())
        server.failNext = 403 to "forbidden"
        assertNotNull(s.dismiss("m1"))
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.dismiss("m1"))
        assertEquals(RefusalText.Write, s.improve(null, "abc", "d", false))
    }

    @Test fun anAgentRoleHasNoWriteControl() = runBlocking {
        role = Role.Agent
        assertFalse(store().canWrite())
        assertEquals(RefusalText.Write, store().dismiss("m1"))
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        server.seedReview("m1")
        val s = loaded()
        workspace = null
        assertEquals(SettingsText.ENDED, s.dismiss("m1"))
        assertEquals(SettingsText.ENDED, s.improve(null, "abc", "d", false))
        assertTrue(desk.requests("POST /v1/ai/agent/review/m1/dismiss").isEmpty() && desk.requests("POST /v1/ai/agent/improve").isEmpty())
    }

    @Test fun aViewerOrAgentReadIsRefusedAndShownAsAnErrorNotZeros() = runBlocking {
        server.role = "agent"
        val s = loaded()
        assertNotNull(s.state.value.reportError); assertNotNull(s.state.value.setupError); assertNotNull(s.state.value.reviewError)
        assertNull(s.state.value.report)
    }

    @Test fun theServersHrefAndTitleOfAKnownStepAreNeverUsedAndAnUnknownStepHasNoPage() = runBlocking {
        val setup = loaded().state.value.setup!!
        assertEquals(listOf("ai_on", "knowledge", "something_new"), setup.steps.map { it.id })
        assertEquals(SettingsPage.Knowledge, OverviewRules.step("knowledge")!!.page)
        assertNull(OverviewRules.step("something_new"))
        assertFalse(setup.steps.any { it.title.contains("evil") })
        assertTrue(OverviewSetup::class.java.declaredFields.none { it.name.contains("href", true) })
    }

    @Test fun anotherRangeAnswerOfAnotherWorkspaceIsNotShown() = runBlocking {
        val s = store()
        workspace = null
        s.loadReport()
        assertNull(s.state.value.report)
    }

    @Test fun anEventForTheReviewQueueReloadsItAndResyncReloadsEverything() = runBlocking {
        val s = loaded()
        assertTrue(s.state.value.review.isEmpty())
        server.seedReview("m9")
        s.handle(Desk.event("ai_agent_review.updated"))
        desk.await { s.state.value.review.any { it.id == "m9" } }
        server.seedReview("m10")
        s.handle(de.swovo.opendesk.core.realtime.RealtimeUpdate.Resync)
        desk.await { s.state.value.review.size == 2 }
    }

    @Test fun theQuestionsAndAnswersAreCleanedAndBounded() = runBlocking {
        server.seedReview("m1", question = "Hi\u0000 <b>there</b>‮ " + "x".repeat(900), answer = "a".repeat(5000))
        val item = loaded().state.value.review.single()
        assertFalse(item.question.contains('\u0000')); assertFalse(item.question.contains('‮'))
        assertTrue(item.question.length <= 501); assertTrue(item.answer.length <= 1001)
    }

    @Test fun noTypedTextIsKeptAfterTheStoreStops() = runBlocking {
        server.seedReview("m1")
        val s = loaded()
        s.stop()
        assertTrue(s.state.value.review.isEmpty()); assertNull(s.state.value.report)
    }
}
