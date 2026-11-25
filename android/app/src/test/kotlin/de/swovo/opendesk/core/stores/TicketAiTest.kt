package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.ai.AiNotice
import de.swovo.opendesk.core.model.SuggestedReply
import de.swovo.opendesk.core.model.SuggestionField
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TicketAiTest {
    private val desk = Desk()
    private val ai = TicketAi("t1", desk.client)
    @After fun tearDown() = desk.close()

    @Test fun summaryFillsTheStateAndSendsNothingAboutTheTicket() = runBlocking {
        desk.on("POST /v1/tickets/t1/ai/summary") { json(body = """{"summary":"Wants a refund","key_points":["paid twice"],"sentiment":"negative"}""") }
        ai.summarize()
        assertEquals("Wants a refund", ai.state.value.summary!!.body); assertEquals("{}", desk.requests("POST /v1/tickets/t1/ai/summary").single().bodyText)
    }

    @Test fun requestBodiesCarryOnlyWhatWasAsked() = runBlocking {
        desk.on("POST /v1/tickets/t1/ai/draft") { json(body = """{"body_html":"<p>Hi</p>","body_text":"Hi there"}""") }
        desk.on("POST /v1/ai/rewrite") { json(body = """{"html":"<p>Shorter</p>"}""") }
        desk.on("POST /v1/ai/translate") { json(body = """{"html":"<p>Bonjour</p>","source_language":"en"}""") }
        desk.on("POST /v1/tickets/t1/ai/ask") { json(body = """{"answer_html":"<p>Because</p>","sources":[{"article_id":"a","title":"Refunds","url":"https://x"}]}""") }
        desk.on("POST /v1/tickets/t1/ai/triage") { json(body = """{}""") }
        assertEquals("Hi there", ai.draft("  friendly  ")); assertEquals("Shorter", ai.rewrite("my <b>text</b>", RewriteMode.Shorter)); assertEquals("Bonjour", ai.translate("hello", "fr"))
        ai.ask("why?"); ai.triage(true)
        assertEquals("""{"instructions":"friendly"}""", desk.requests("POST /v1/tickets/t1/ai/draft").single().bodyText)
        assertEquals("""{"html":"<p>my &lt;b&gt;text&lt;/b&gt;</p>","mode":"shorter"}""", desk.requests("POST /v1/ai/rewrite").single().bodyText)
        assertEquals("""{"html":"<p>hello</p>","target":"fr"}""", desk.requests("POST /v1/ai/translate").single().bodyText)
        assertEquals("""{"question":"why?"}""", desk.requests("POST /v1/tickets/t1/ai/ask").single().bodyText)
        assertEquals("""{"apply":true}""", desk.requests("POST /v1/tickets/t1/ai/triage").single().bodyText)
        assertEquals("Because", ai.state.value.answer)
    }

    @Test fun aDraftWithNoInstructionsSendsAnEmptyObject() = runBlocking {
        desk.on("POST /v1/tickets/t1/ai/draft") { json(body = """{"body_html":"<p>Only <b>html</b></p>"}""") }
        assertEquals("Only html", ai.draft(null)); assertEquals("{}", desk.requests("POST /v1/tickets/t1/ai/draft").single().bodyText)
    }

    @Test fun nothingIsSentForEmptyTextOrABadLanguage() = runBlocking {
        assertNull(ai.rewrite("  ", RewriteMode.Shorter)); assertNull(ai.translate("", "fr")); assertNull(ai.translate("x", "fr\nX: y"))
        assertEquals(0, desk.requests.size)
    }

    @Test fun anAnswerThatLooksLikeHtmlIsText() = runBlocking {
        desk.on("POST /v1/tickets/t1/ai/ask") { json(body = """{"answer_html":"<p>a</p><script>alert(1)</script><p>b</p>"}""") }
        ai.ask("q"); assertFalse(ai.state.value.answer!!.contains("<"))
    }

    @Test fun failuresAreFixedNoticesAndNeverEchoTheServer() = runBlocking {
        desk.on("POST /v1/tickets/t1/ai/summary") { json(402, """{"code":"ai_balance_empty","detail":"customer Ada Lovelace"}""") }
        ai.summarize(); assertEquals(AiNotice.UsageLimit, ai.state.value.notice); assertFalse(ai.state.value.notice!!.message.contains("Ada"))
        desk.on("POST /v1/tickets/t1/ai/summary") { json(404, """{"code":"ai_disabled"}""") }
        ai.summarize(); assertEquals(AiNotice.Unavailable, ai.state.value.notice)
    }

    @Test fun oneActionAtATime() = runBlocking {
        desk.on("POST /v1/tickets/t1/ai/draft") { Thread.sleep(300); json(body = """{"body_text":"x"}""") }
        val first = desk.scope.async { ai.draft(null) }
        desk.await { ai.state.value.busy == "draft" }
        assertNull(ai.draft(null)); assertEquals("x", first.await()); assertEquals(1, desk.requests("POST /v1/tickets/t1/ai/draft").size)
    }

    @Test fun suggestedReplyIsSentOnceWithItsOwnKey() = runBlocking {
        desk.on("GET /v1/tickets/t1/ai/suggested-reply") { json(body = """{"suggested_reply":{"id":"r1","body_html":"<p>Hi</p>","status":"pending"}}""") }
        desk.on("POST /v1/tickets/t1/ai/suggested-reply/r1/send") { json(body = """{"id":"m1","kind":"reply","created_at":"2026-01-01T00:00:00Z"}""") }
        ai.loadSuggestedReply(); val r = ai.state.value.suggestedReply!!
        assertTrue(ai.sendSuggestedReply(r) != null)
        assertEquals("suggested-reply-r1", desk.requests("POST /v1/tickets/t1/ai/suggested-reply/r1/send").single().headers["Idempotency-Key"]); assertNull(ai.state.value.suggestedReply)
        try { ai.sendSuggestedReply(SuggestedReply("../x")); fail() } catch (_: IllegalArgumentException) {}
    }

    @Test fun anAnsweredSuggestionIsNotOffered() = runBlocking {
        desk.on("GET /v1/tickets/t1/ai/suggested-reply") { json(body = """{"suggested_reply":{"id":"r1","body_html":"x","status":"sent"}}""") }
        ai.loadSuggestedReply(); assertNull(ai.state.value.suggestedReply)
    }

    @Test fun dismissingASuggestionCallsItsField() = runBlocking {
        desk.on("DELETE /v1/tickets/t1/ai/suggestions/priority") { json(200, "{}") }
        ai.dismissSuggestion(SuggestionField.Priority); assertEquals(1, desk.requests("DELETE /v1/tickets/t1/ai/suggestions/priority").size)
    }

    @Test fun dismissingWhileOllieIsBusyKeepsTheCard() = runBlocking {
        desk.on("GET /v1/tickets/t1/ai/suggested-reply") { json(body = """{"suggested_reply":{"id":"r1","body_html":"<p>Hi</p>","status":"pending"}}""") }
        desk.on("POST /v1/tickets/t1/ai/draft") { Thread.sleep(300); json(body = """{"body_text":"x"}""") }
        desk.on("DELETE /v1/tickets/t1/ai/suggested-reply/r1") { json(200, "{}") }
        ai.loadSuggestedReply(); val reply = ai.state.value.suggestedReply!!
        val busy = desk.scope.async { ai.draft(null) }; desk.await { ai.state.value.busy == "draft" }
        ai.dismissSuggestedReply(reply)
        assertEquals("the card stays: nothing was dismissed", reply, ai.state.value.suggestedReply); assertEquals(0, desk.requests("DELETE /v1/tickets/t1/ai/suggested-reply/r1").size)
        busy.await(); Unit
    }

    @Test fun aBadTicketIdIsRefused() { try { TicketAi("../x", desk.client); fail() } catch (_: IllegalArgumentException) {}; assertEquals(0, desk.requests.size) }
}

class TranslateTargetsTest {
    @Test fun theChoiceIsTheIPhoneListAndOnlyListedCodesAreTargets() {
        assertEquals(listOf("en", "es", "fr", "de", "pt", "it", "nl", "pl", "ja", "zh"), TranslateTargets.all.map { it.first })
        assertEquals("German", TranslateTargets.of("de")?.second)
        assertEquals(null, TranslateTargets.of("de-DE\n")); assertEquals(null, TranslateTargets.of("xx")); assertEquals(null, TranslateTargets.of(""))
    }
}
