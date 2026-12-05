package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.stores.Desk.Companion.ticketJson
import de.swovo.opendesk.core.support.WhatsAppTemplates
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.Instant

/** Wave D on the store: a member's scheduled reply (`reply_draft`), and a WhatsApp ticket's window and templates. */
class TicketStoreWaveDTest {
    private lateinit var desk: Desk
    private lateinit var store: TicketStore
    private val ada = UserRef("me", "Ada")
    private val at = Instant.parse("2026-12-06T09:00:00Z")

    private fun draft(scheduled: Boolean = true, error: String = "", body: String = "<p>Hi</p>", extra: String = "") =
        """{"ticket_id":"t1","body_html":"$body","attachments":[],"updated_at":"2026-12-05T10:00:00Z","to":["bo@x.com"],"cc":["c@x.com"],"bcc":[],"mailbox_id":null,"from_account":null,""" +
            """"schedule":${if (scheduled) """{"send_at":"2026-12-06T09:00:00Z","cc":["c@x.com"],"bcc":[],"status":"pending","mailbox_id":"m1"}""" else "null"},"send_error":"$error"$extra}"""

    private fun msg(id: String, kind: String = "reply", direction: String = "outbound") =
        """{"id":"$id","ticket_id":"t1","kind":"$kind","direction":"$direction","author":{"type":"user","user":{"id":"me","name":"Ada"}},"body_html":"<p>x</p>","created_at":"2026-12-05T10:00:00Z"}"""

    @Before fun setUp() {
        desk = Desk()
        desk.on("GET /v1/tickets/t1") { json(body = ticketJson("t1", channel = "email")) }
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[]}""") }
        store = TicketStore("t1", desk.client, desk.scope, { ada })
        runBlocking { store.load() }
    }

    @After fun tearDown() { desk.close() }

    private val s get() = store.state.value
    private fun message(text: String = "Hi") = OutgoingMessage(MessageKind.Reply, "<p>$text</p>", text, cc = listOf("c@x.com"), to = listOf("bo@x.com"), status = TicketStatus.Pending, mailboxId = "m1", fromAlias = "sales@x.com")

    // MARK: Scheduled reply

    @Test fun theMembersReplyDraftIsLoadedWhenTheTicketOpens() {
        desk.on("GET /v1/tickets/t1/reply-draft") { json(body = """{"draft":${draft()}}""") }
        runBlocking { store.loadReplyDraft() }
        assertTrue(s.replyDraft!!.scheduled); assertEquals("2026-12-06T09:00:00Z", s.replyDraft?.schedule?.sendAt)
    }

    @Test fun noDraftAndAFailingReadBothLeaveNoPill() {
        desk.on("GET /v1/tickets/t1/reply-draft") { json(body = """{"draft":null}""") }
        runBlocking { store.loadReplyDraft() }; assertNull(s.replyDraft)
        desk.on("GET /v1/tickets/t1/reply-draft") { json(500, "{}") }
        runBlocking { store.loadReplyDraft() }; assertNull(s.replyDraft)
    }

    @Test fun schedulingPostsTheTimeAndTheNormalReplyBody() {
        desk.on("POST /v1/tickets/t1/reply-draft/schedule") { json(body = """{"draft":${draft()}}""") }
        val saved = runBlocking { store.schedule(message("Hello"), at) }
        assertTrue(saved!!.scheduled); assertTrue(s.replyDraft!!.scheduled)
        val body = Json.parseToJsonElement(desk.requests("POST /v1/tickets/t1/reply-draft/schedule").single().bodyText).jsonObject
        assertEquals("2026-12-06T09:00:00Z", body["send_at"]!!.jsonPrimitive.content)
        val reply = body["reply"]!!.jsonObject
        assertEquals("reply", reply["kind"]!!.jsonPrimitive.content); assertEquals("<p>Hello</p>", reply["body_html"]!!.jsonPrimitive.content)
        assertEquals(listOf("bo@x.com"), reply["to"]!!.jsonArray.map { it.jsonPrimitive.content }); assertEquals(listOf("c@x.com"), reply["cc"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("pending", reply["status"]!!.jsonPrimitive.content); assertEquals("m1", reply["mailbox_id"]!!.jsonPrimitive.content); assertEquals("sales@x.com", reply["from_alias"]!!.jsonPrimitive.content)
    }

    @Test fun aNoteCannotBeScheduledAndNothingIsAsked() {
        try { runBlocking { store.schedule(OutgoingMessage(MessageKind.Note, "<p>n</p>"), at) }; fail("a note was scheduled") } catch (_: IllegalArgumentException) { }
        assertTrue(desk.requests("POST /v1/tickets/t1/reply-draft/schedule").isEmpty())
    }

    @Test fun schedulingAMergedTicketIsRefusedInPlainWords() {
        desk.on("POST /v1/tickets/t1/reply-draft/schedule") { json(409, """{"code":"ticket_merged","title":"conflict"}""") }
        try { runBlocking { store.schedule(message(), at) }; fail() } catch (e: Exception) { assertTrue(e.userMessage, e.userMessage.contains("merged")) }
        assertFalse(s.gone); assertNull(s.replyDraft)
    }

    @Test fun movingTheTimeSendsOnlyTheTime() {
        desk.on("POST /v1/tickets/t1/reply-draft/schedule") { json(body = """{"draft":${draft()}}""") }
        runBlocking { store.reschedule(at) }
        val body = Json.parseToJsonElement(desk.requests("POST /v1/tickets/t1/reply-draft/schedule").single().bodyText).jsonObject
        assertEquals(setOf("send_at"), body.keys)
    }

    @Test fun cancellingGivesBackTheWordsAndClearsThePill() {
        desk.on("POST /v1/tickets/t1/reply-draft/schedule") { json(body = """{"draft":${draft()}}""") }
        runBlocking { store.schedule(message(), at) }
        desk.on("DELETE /v1/tickets/t1/reply-draft/schedule") { json(body = """{"draft":${draft(scheduled = false, body = "<p>My words</p>")}}""") }
        val back = runBlocking { store.cancelSchedule() }
        assertEquals("<p>My words</p>", back?.bodyHtml); assertFalse(back!!.scheduled)
        assertFalse(s.replyDraft?.scheduled == true)
        assertEquals(1, desk.requests("DELETE /v1/tickets/t1/reply-draft/schedule").size)
    }

    @Test fun sendNowPostsToTheDraftRouteAndTheMessageJoinsTheThread() {
        desk.on("GET /v1/tickets/t1/reply-draft") { json(body = """{"draft":${draft()}}""") }
        runBlocking { store.loadReplyDraft() }
        desk.on("POST /v1/tickets/t1/reply-draft/send") { json(201, msg("m9")) }
        runBlocking { store.sendScheduledNow() }
        assertEquals(1, desk.requests("POST /v1/tickets/t1/reply-draft/send").size)
        assertNull(s.replyDraft); assertTrue(s.messages.any { it.id == "m9" })
    }

    @Test fun theDraftEventSchedulesMovesKeepsAndClears() {
        store.handle(Desk.event("reply_draft.updated", """{"ticket_id":"t1","draft":${draft()}}"""))
        assertTrue(s.replyDraft!!.scheduled)
        store.handle(Desk.event("reply_draft.updated", """{"ticket_id":"t1","draft":${draft(scheduled = false, error = "refused")}}"""))
        assertFalse(s.replyDraft!!.scheduled); assertEquals("refused", s.replyDraft?.sendError); assertNotNull(s.replyDraft?.error)
        store.handle(Desk.event("reply_draft.updated", """{"ticket_id":"t1","draft":null}"""))
        assertNull(s.replyDraft)
    }

    @Test fun anEventForAnotherTicketIsIgnored() {
        store.handle(Desk.event("reply_draft.updated", """{"ticket_id":"t2","draft":${draft().replace("\"t1\"", "\"t2\"")}}"""))
        assertNull(s.replyDraft)
    }

    // MARK: WhatsApp

    private fun whatsapp() {
        desk.on("GET /v1/tickets/t1") { json(body = ticketJson("t1", channel = "whatsapp")) }
        runBlocking { store.load() }
    }

    @Test fun aWhatsAppTicketLoadsItsWindow() {
        whatsapp()
        desk.on("GET /v1/tickets/t1/whatsapp") { json(body = """{"connection_id":"c1","connection_name":"Shop","display_phone_number":"+49 1","window_open":true,"window_closes_at":"2026-12-05T18:00:00Z"}""") }
        runBlocking { store.loadWhatsApp() }
        assertEquals("c1", s.whatsApp?.connectionId); assertTrue(s.whatsApp!!.windowOpen)
    }

    @Test fun aTicketThatIsNotOnWhatsAppAsksNothing() {
        runBlocking { store.loadWhatsApp() }
        assertNull(s.whatsApp); assertTrue(desk.requests("GET /v1/tickets/t1/whatsapp").isEmpty())
    }

    @Test fun notAWhatsAppTicketFrom422IsNotAnError() {
        whatsapp()
        desk.on("GET /v1/tickets/t1/whatsapp") { json(422, """{"code":"not_whatsapp_ticket"}""") }
        runBlocking { store.loadWhatsApp() }
        assertNull(s.whatsApp); assertFalse(s.gone)
    }

    @Test fun theChannelDecodesAsWhatsAppAndNotAsEmail() {
        whatsapp()
        assertEquals(de.swovo.opendesk.core.model.Channel.Whatsapp, s.ticket?.channel)
    }

    @Test fun approvedTemplatesAreAskedForTheTicketsConnectionAndOnlyApprovedOnesComeBack() {
        whatsapp()
        desk.on("GET /v1/whatsapp/templates") { r ->
            assertEquals("c1", r.url.queryParameter("connection_id"))
            json(body = """{"data":[{"id":"a","connection_id":"c1","name":"ok","language":"en","status":"APPROVED","body_content":"Hi {{1}}"},{"id":"b","connection_id":"c1","name":"no","language":"en","status":"PAUSED","body_content":"x"}]}""")
        }
        val list = runBlocking { store.loadWhatsAppTemplates("c1") }
        assertEquals(listOf("a"), WhatsAppTemplates.approved(list).map { it.id })
    }

    @Test fun aValidTemplateSendsItsIdAndParamsAndTheMessageJoinsTheThread() {
        whatsapp()
        desk.on("POST /v1/tickets/t1/whatsapp-template") { json(201, msg("m7")) }
        desk.on("GET /v1/tickets/t1/whatsapp") { json(body = """{"connection_id":"c1","connection_name":"Shop","display_phone_number":"+49 1","window_open":false,"window_closes_at":null}""") }
        val form = WhatsAppTemplates.Form(
            de.swovo.opendesk.core.model.WhatsAppTemplate(id = "tpl1", connectionId = "c1", name = "hi", language = "en", status = "APPROVED", bodyContent = "Hello {{1}}"), mapOf("1" to "Bo"), "", emptyMap(), null,
        )
        runBlocking { store.sendTemplate(form) }
        val body = Json.parseToJsonElement(desk.requests("POST /v1/tickets/t1/whatsapp-template").single().bodyText).jsonObject
        assertEquals("tpl1", body["template_id"]!!.jsonPrimitive.content); assertEquals("Bo", body["params"]!!.jsonObject["1"]!!.jsonPrimitive.content)
        assertTrue(s.messages.any { it.id == "m7" })
    }

    @Test fun aTemplateWithAMissingValueIsRefusedBeforeAnyRequest() {
        whatsapp()
        val form = WhatsAppTemplates.Form(
            de.swovo.opendesk.core.model.WhatsAppTemplate(id = "tpl1", connectionId = "c1", name = "hi", language = "en", status = "APPROVED", bodyContent = "Hello {{1}} {{2}}"), mapOf("1" to "Bo"), "", emptyMap(), null,
        )
        try { runBlocking { store.sendTemplate(form) }; fail("sent") } catch (e: IllegalArgumentException) { }
        assertTrue(desk.requests("POST /v1/tickets/t1/whatsapp-template").isEmpty())
    }

    @Test fun eachServerRefusalOfATemplateSendIsSaidInPlainWords() {
        whatsapp()
        val form = WhatsAppTemplates.Form(
            de.swovo.opendesk.core.model.WhatsAppTemplate(id = "tpl1", connectionId = "c1", name = "hi", language = "en", status = "APPROVED", bodyContent = "Hello"), emptyMap(), "", emptyMap(), null,
        )
        val seen = mutableSetOf<String>()
        for ((status, code) in listOf(409 to "whatsapp_no_conversation", 409 to "whatsapp_disconnected", 422 to "whatsapp_template_not_approved", 422 to "whatsapp_template_params_missing",
            422 to "whatsapp_template_header_unsupported", 422 to "whatsapp_template_file_missing", 422 to "whatsapp_template_file_unsupported", 422 to "validation_failed")) {
            desk.on("POST /v1/tickets/t1/whatsapp-template") { json(status, """{"code":"$code","title":"x","detail":"server detail"}""") }
            try { runBlocking { store.sendTemplate(form) }; fail() } catch (e: Exception) {
                assertFalse(e.userMessage, e.userMessage.contains('_')); assertFalse(e.userMessage.contains("server detail")); seen += e.userMessage
            }
        }
        assertEquals("each code reads differently", 8, seen.size)
        assertFalse(s.gone)
    }

    @Test fun theStoreWakesOnceWhenTheWindowCloses() {
        whatsapp()
        var asked = 0
        val closes = Instant.now().plusMillis(500).toString()
        desk.on("GET /v1/tickets/t1/whatsapp") { asked++; json(body = """{"connection_id":"c1","connection_name":"Shop","display_phone_number":"+49 1","window_open":${asked == 1},"window_closes_at":"$closes"}""") }
        runBlocking { store.loadWhatsApp() }
        assertTrue(s.whatsApp!!.windowOpen); assertEquals(1, asked)
        desk.await { asked == 2 }
        desk.await { s.whatsApp?.windowOpen == false }
        desk.settle(300)
        assertEquals("one wake at the moment it closed, no ticking", 2, asked)
    }

    @Test fun theWindowIsReadAgainWhenACustomerMessageArrives() {
        whatsapp()
        var asked = 0
        desk.on("GET /v1/tickets/t1/whatsapp") { asked++; json(body = """{"connection_id":"c1","connection_name":"Shop","display_phone_number":"+49 1","window_open":true,"window_closes_at":"2026-12-06T18:00:00Z"}""") }
        runBlocking { store.loadWhatsApp() }
        assertEquals(1, asked)
        store.handle(Desk.event("message.created", """{"ticket_id":"t1","message":${msg("m3", direction = "inbound").replace("\"type\":\"user\"", "\"type\":\"contact\"")}}"""))
        desk.await { asked == 2 }
        store.handle(Desk.event("message.created", """{"ticket_id":"t1","message":${msg("m4", direction = "outbound")}}"""))
        desk.settle(150)
        assertEquals("our own reply does not move the window", 2, asked)
    }
}
