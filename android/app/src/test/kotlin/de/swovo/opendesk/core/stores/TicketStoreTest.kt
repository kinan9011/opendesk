package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.Ref
import de.swovo.opendesk.core.model.ThreadStatus
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.stores.Desk.Companion.ticketJson
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class TicketStoreTest {
    private lateinit var desk: Desk
    private lateinit var store: TicketStore
    private val ada = UserRef("me", "Ada")

    private fun msg(id: String, body: String = "<p>Hi</p>", kind: String = "reply", at: String = "2026-01-01T10:00:00Z", direction: String = "inbound", extra: String = "") =
        """{"id":"$id","ticket_id":"t1","kind":"$kind","direction":"$direction","author":{"type":"${if (direction == "inbound") "contact" else "user"}","user":{"id":"me","name":"Ada"}},"body_html":"$body","created_at":"$at"$extra}"""

    @Before fun setUp() {
        desk = Desk()
        desk.on("GET /v1/tickets/t1") { json(body = ticketJson("t1", assignee = "me")) }
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[${msg("m2", at = "2026-01-02T10:00:00Z")},${msg("m1")}],"next_cursor":null}""") }
        desk.on("GET /v1/tickets/t1/activities") { json(body = """{"data":[{"id":"a1","ticket_id":"t1","type":"status_changed"}]}""") }
        store = TicketStore("t1", desk.client, desk.scope, { ada }, reloadMessagesMs = 30, newKey = { "key-1" })
    }

    @After fun tearDown() { desk.close() }

    private val s get() = store.state.value

    @Test fun loadFansOutAndSortsTheThread() {
        runBlocking { store.load() }
        assertEquals("t1", s.ticket?.id); assertEquals(listOf("m1", "m2"), s.messages.map { it.id }); assertEquals(1, s.activities.size)
        assertFalse(s.loading); assertNull(s.error)
    }

    @Test fun aFailingActivitiesCallDoesNotFailTheTicket() {
        desk.on("GET /v1/tickets/t1/activities") { json(500, "{}") }
        runBlocking { store.load() }
        assertEquals(2, s.messages.size); assertEquals(0, s.activities.size)
    }

    @Test fun theMessageCursorIsFollowed() {
        desk.on("GET /v1/tickets/t1/messages") { r ->
            if (r.url.queryParameter("cursor") == null) json(body = """{"data":[${msg("m1")}],"next_cursor":"c1"}""")
            else json(body = """{"data":[${msg("m2", at = "2026-01-02T10:00:00Z")}],"next_cursor":null}""")
        }
        runBlocking { store.load() }
        assertEquals(listOf("m1", "m2"), s.messages.map { it.id })
    }

    @Test fun deletedMarkersAreNotShown() {
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[${msg("m1")},${msg("m2", extra = ""","deleted_at":"2026-01-03T00:00:00Z"""")}],"next_cursor":null}""") }
        runBlocking { store.load() }
        assertEquals(listOf("m1"), s.messages.map { it.id })
    }

    @Test fun a404IsGoneAndForgotten() {
        runBlocking { store.load() }
        assertEquals(2, s.messages.size)
        desk.on("GET /v1/tickets/t1") { json(404, """{"code":"not_found"}""") }
        runBlocking { store.load() }
        assertTrue(s.gone); assertNull(s.ticket); assertEquals(emptyList<Any>(), s.messages); assertEquals(emptyList<Any>(), s.activities); assertFalse(s.loading)
    }

    @Test fun a404OnAWriteIsGoneToo() {
        runBlocking { store.load() }
        desk.on("PATCH /v1/tickets/t1") { json(404, """{"code":"not_found"}""") }
        try { runBlocking { store.patch(TicketPatch(status = TicketStatus.Solved), emptyList(), ada) }; fail() } catch (_: Exception) { }
        assertTrue(s.gone); assertNull(s.ticket)
    }

    @Test fun theHiddenEventMakesItGone() {
        runBlocking { store.load() }
        store.handle(Desk.event("ticket.hidden", """{"ticket_id":"t1"}"""))
        assertTrue(s.gone); assertEquals(emptyList<Any>(), s.messages)
    }

    @Test fun aServerErrorKeepsTheTicketAndShowsTheMessage() {
        runBlocking { store.load() }
        desk.on("GET /v1/tickets/t1") { json(500, """{"detail":"boom"}""") }
        runBlocking { store.load() }
        assertEquals("boom", s.error); assertFalse(s.gone); assertNotNull(s.ticket)
    }

    @Test fun aroundLoadsThreadsDraftLinksContactAndPanels() {
        desk.on("GET /v1/tickets/t1") { json(body = ticketJson("t1").replace("\"tags\"", """"contact":{"id":"c1","name":"Bo"},"tags"""")) }
        desk.on("GET /v1/tickets/t1/threads") { json(body = """{"data":[{"id":"th1","subject":"Ask finance","status":"open"}]}""") }
        desk.on("GET /v1/tickets/t1/draft") { json(body = """{"draft":{"ticket_id":"t1","body_html":"<p>d</p>","by":{"type":"user","name":"Bo"}}}""") }
        desk.on("GET /v1/tickets/t1/links") { json(body = """{"data":[{"id":"l1","provider":"jira","url":"https://x","title":"J-1"}]}""") }
        desk.on("GET /v1/contacts/c1") { json(body = """{"id":"c1","name":"Bo","email":"bo@x.com"}""") }
        desk.on("GET /v1/contacts/c1/tickets") { json(body = """{"data":[${ticketJson("t1")},${ticketJson("t7")}]}""") }
        desk.on("GET /v1/tickets/t1/variables") { json(body = """{"values":{"customer.name":"Bo"},"signature_html":"<p>sig</p>"}""") }
        desk.on("GET /v1/ticket-panels") { json(body = """{"data":[{"id":"p1","name":"Shop","enabled":true,"position":1},{"id":"p2","enabled":false}]}""") }
        desk.on("GET /v1/tickets/t1/panels/p1") { json(body = """{"panel_id":"p1","state":"ok","blocks":[{"type":"note","text":"hi"}]}""") }
        runBlocking { store.load(); store.loadAround() }
        assertEquals(listOf("th1"), s.threads.map { it.id }); assertEquals("d", de.swovo.opendesk.core.support.HtmlText.toPlain(s.sharedDraft!!.bodyHtml)); assertEquals(1, s.links.size)
        assertEquals("Bo", s.contact?.name); assertEquals(listOf("t7"), s.contactTickets.map { it.id }); assertEquals("<p>sig</p>", s.variables?.signatureHtml)
        assertEquals(listOf("p1"), s.panels.map { it.id }); assertEquals(1, s.panelData["p1"]?.cards?.size)
    }

    // MARK: Realtime

    @Test fun messageCreatedDedupesAgainstTheLocalCopy() {
        runBlocking { store.load() }
        desk.on("POST /v1/tickets/t1/messages") { Thread.sleep(150); json(201, msg("m9", body = "<p>Thanks</p>", direction = "outbound", at = "2026-01-03T10:00:00Z")) }
        val sending = Thread { runBlocking { store.send(OutgoingMessage(MessageKind.Reply, "<p>Thanks</p>"), ada) } }.also { it.start() }
        desk.await { s.messages.any { it.isLocal } }
        // The event for our own send arrives before the POST answers: it takes the local copy's place.
        store.handle(Desk.event("message.created", """{"ticket_id":"t1","message":${msg("m9", body = "<p>Thanks</p>", direction = "outbound", at = "2026-01-03T10:00:00Z")}}"""))
        sending.join()
        assertEquals(listOf("m1", "m2", "m9"), s.messages.map { it.id })
    }

    @Test fun aNewMessageAppearsInOrderAndADeletedOneLeaves() {
        runBlocking { store.load() }
        store.handle(Desk.event("message.created", """{"ticket_id":"t1","message":${msg("m3", at = "2026-01-02T12:00:00Z")}}"""))
        assertEquals(listOf("m1", "m2", "m3"), s.messages.map { it.id })
        store.handle(Desk.event("message.updated", """{"ticket_id":"t1","message":${msg("m2", extra = ""","deleted_at":"2026-01-04T00:00:00Z"""")}}"""))
        assertEquals(listOf("m1", "m3"), s.messages.map { it.id })
    }

    @Test fun anEventForAnotherTicketIsIgnored() {
        runBlocking { store.load() }
        store.handle(Desk.event("message.created", """{"ticket_id":"other","message":${msg("mX").replace("\"t1\"", "\"other\"")}}"""))
        assertEquals(2, s.messages.size)
    }

    @Test fun aPartialCopyKeepsTheStoredMembersAndReloadsTheThread() {
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[${msg("m1", extra = ""","to":["a@b.c"],"attachments":[{"id":"f1","filename":"x.pdf"}]""")}],"next_cursor":null}""") }
        runBlocking { store.load() }
        val reloads = desk.requests("GET /v1/tickets/t1/messages").size
        store.handle(Desk.event("message.updated", """{"ticket_id":"t1","message":{"id":"m1","ticket_id":"t1","body_html":"<p>Hi</p>"}}"""))
        assertEquals(listOf("a@b.c"), s.messages.single().to); assertEquals(1, s.messages.single().attachments.size)
        desk.await { desk.requests("GET /v1/tickets/t1/messages").size > reloads }
    }

    @Test fun ticketEventsReplaceTheTicketAndThreadsAreUpserted() {
        runBlocking { store.load() }
        store.handle(Desk.event("ticket.updated", """{"ticket":${ticketJson("t1", status = "solved")}}"""))
        assertEquals(TicketStatus.Solved, s.ticket?.status)
        store.handle(Desk.event("thread.created", """{"ticket_id":"t1","thread":{"id":"th1","ticket_id":"t1","subject":"A"}}"""))
        store.handle(Desk.event("thread.updated", """{"ticket_id":"t1","thread":{"id":"th1","ticket_id":"t1","subject":"A","status":"closed"}}"""))
        assertEquals(listOf(ThreadStatus.Closed), s.threads.map { it.status })
        store.handle(Desk.event("ticket.deleted", """{"ticket_id":"t1"}"""))
        assertTrue(s.removed)
    }

    // MARK: Sending

    @Test fun aSendShowsAtOnceThenTheServersCopy() {
        runBlocking { store.load() }
        desk.on("POST /v1/tickets/t1/messages") { json(201, msg("m9", body = "<p>Ok</p>", direction = "outbound", at = "2026-01-03T10:00:00Z")) }
        val sent = runBlocking { store.send(OutgoingMessage(MessageKind.Reply, "<p>Ok</p>", status = TicketStatus.Solved, cc = listOf("c@x.com")), ada) }
        assertEquals("m9", sent?.id); assertEquals(listOf("m1", "m2", "m9"), s.messages.map { it.id }); assertEquals(TicketStatus.Solved, s.ticket?.status)
        val req = desk.requests("POST /v1/tickets/t1/messages").single()
        assertTrue(req.headers["Idempotency-Key"]!!.startsWith("tmp-"))
        assertEquals("""{"kind":"reply","body_html":"<p>Ok</p>","cc":["c@x.com"],"status":"solved"}""", req.bodyText)
    }

    @Test fun aFailedSendStaysAsNotDeliveredAndRetryReusesTheKey() {
        runBlocking { store.load() }
        val calls = AtomicInteger()
        desk.on("POST /v1/tickets/t1/messages") { if (calls.incrementAndGet() == 1) json(503, """{"detail":"down"}""") else json(201, msg("m9", direction = "outbound", at = "2026-01-03T10:00:00Z")) }
        try { runBlocking { store.send(OutgoingMessage(MessageKind.Reply, "<p>x</p>"), ada) }; fail() } catch (_: Exception) { }
        val failed = s.messages.single { it.isLocal }
        assertEquals("failed", failed.deliveryStatus); assertEquals("down", failed.deliveryError)
        runBlocking { store.retry(failed, ada) }
        assertEquals(listOf("m1", "m2", "m9"), s.messages.map { it.id })
        val keys = desk.requests("POST /v1/tickets/t1/messages").map { it.headers["Idempotency-Key"] }
        assertEquals(keys[0], keys[1])
    }

    @Test fun aFailedMessageCanBeDiscarded() {
        runBlocking { store.load() }
        desk.on("POST /v1/tickets/t1/messages") { json(500, """{"detail":"x"}""") }
        try { runBlocking { store.send(OutgoingMessage(MessageKind.Note, "<p>n</p>"), ada) }; fail() } catch (_: Exception) { }
        store.discardFailed(s.messages.single { it.isLocal })
        assertEquals(2, s.messages.size)
    }

    @Test fun aNoteHasNoDeliveryAndNoRecipients() {
        runBlocking { store.load() }
        desk.on("POST /v1/tickets/t1/messages") { Thread.sleep(100); json(201, msg("n1", kind = "note", direction = "outbound")) }
        val t = Thread { runBlocking { store.send(OutgoingMessage(MessageKind.Note, "<p>n</p>"), ada) } }.also { it.start() }
        desk.await { s.messages.any { it.isLocal } }
        val local = s.messages.single { it.isLocal }
        assertEquals("none", local.deliveryStatus); assertEquals(emptyList<String>(), local.to)
        t.join()
    }

    @Test fun savedReplyIdsAreSentNotExpanded() {
        runBlocking { store.load() }
        desk.on("POST /v1/tickets/t1/messages") { json(201, msg("m9", direction = "outbound")) }
        runBlocking { store.send(OutgoingMessage(MessageKind.Reply, "<p>Hello {{customer.name}}</p>", savedReplyIds = listOf("r1")), ada) }
        val body = desk.requests("POST /v1/tickets/t1/messages").single().bodyText
        assertTrue(body, """"body_html":"<p>Hello {{customer.name}}</p>"""" in body); assertTrue(""""saved_reply_ids":["r1"]""" in body)
    }

    @Test fun mergeSendsAKeyAndTheTarget() {
        runBlocking { store.load() }
        desk.on("POST /v1/tickets/t1/merge") { json(body = ticketJson("t2")) }
        val target = de.swovo.opendesk.core.stores.Desk.parse(ticketJson("t2"))
        val into = runBlocking { store.merge(target) }
        assertEquals("t2", into.id)
        val req = desk.requests("POST /v1/tickets/t1/merge").single()
        assertEquals("""{"into_id":"t2"}""", req.bodyText); assertEquals("key-1", req.headers["Idempotency-Key"])
    }

    @Test fun aPatchShowsAtOnceAndGoesBackWhenRefused() {
        runBlocking { store.load() }
        desk.on("PATCH /v1/tickets/t1") { json(422, """{"detail":"no"}""") }
        try { runBlocking { store.patch(TicketPatch(status = TicketStatus.Solved, assigneeId = Ref.Clear), emptyList(), ada) }; fail() } catch (_: Exception) { }
        assertEquals(TicketStatus.Open, s.ticket?.status); assertEquals("me", s.ticket?.assignee?.id)
    }

    @Test fun deleteMarksItRemoved() {
        runBlocking { store.load() }
        desk.on("DELETE /v1/tickets/t1") { json(204, "") }
        runBlocking { store.delete() }
        assertTrue(s.removed)
    }

    @Test fun editingAndDeletingANote() {
        runBlocking { store.load() }
        val note = de.swovo.opendesk.core.net.ApiJson.decodeFromString(de.swovo.opendesk.core.model.Message.serializer(), msg("m2", kind = "note", direction = "outbound"))
        desk.on("PATCH /v1/tickets/t1/messages/m2") { json(body = msg("m2", body = "<p>edited</p>", kind = "note", direction = "outbound", at = "2026-01-02T10:00:00Z")) }
        runBlocking { store.editNote(note, "<p>edited</p>") }
        assertEquals("<p>edited</p>", s.messages.single { it.id == "m2" }.bodyHtml)
        desk.on("DELETE /v1/tickets/t1/messages/m2") { json(500, "{}") }
        try { runBlocking { store.deleteMessage(note) }; fail() } catch (_: Exception) { }
        assertTrue("a refused delete brings the note back", s.messages.any { it.id == "m2" })
    }

    @Test fun theOriginalEmailIsLoadedOnRequest() {
        runBlocking { store.load() }
        desk.on("GET /v1/messages/m1/original") { json(body = """{"full_html":"<p>full</p>"}""") }
        val m = s.messages.first()
        runBlocking { store.loadOriginal(m) }
        assertEquals("<p>full</p>", s.originals["m1"])
        store.hideOriginal(m); assertNull(s.originals["m1"])
    }

    @Test fun sideConversations() {
        runBlocking { store.load() }
        desk.on("POST /v1/tickets/t1/threads") { json(201, """{"thread":{"id":"th1","ticket_id":"t1","subject":"Ask"},"message":${msg("m5", direction = "outbound").replace("\"t1\",\"kind\"", "\"t1\",\"thread_id\":\"th1\",\"kind\"")}}""") }
        val thread = runBlocking { store.startThread(listOf("fin@x.com"), emptyList(), "Ask", "<p>q</p>", includeHistory = true, attachmentIds = emptyList()) }
        assertEquals("th1", thread.id); assertEquals(1, s.threads.size); assertTrue(s.messages.any { it.id == "m5" })
        assertEquals("key-1", desk.requests("POST /v1/tickets/t1/threads").single().headers["Idempotency-Key"])
        desk.on("PATCH /v1/tickets/t1/threads/th1") { json(body = """{"id":"th1","ticket_id":"t1","subject":"Ask","status":"closed"}""") }
        runBlocking { store.setThread(thread, ThreadStatus.Closed) }
        assertEquals(ThreadStatus.Closed, s.threads.single().status)
    }

    @Test fun theSharedDraftIsStagedAndDiscarded() {
        runBlocking { store.load() }
        desk.on("PUT /v1/tickets/t1/draft") { json(body = """{"draft":{"ticket_id":"t1","body_html":"<p>d</p>"}}""") }
        runBlocking { store.stageDraft("<p>d</p>") }
        assertNotNull(s.sharedDraft)
        desk.on("DELETE /v1/tickets/t1/draft") { json(204, "") }
        runBlocking { store.discardDraft() }
        assertNull(s.sharedDraft)
    }

    @Test fun previewGoesThroughTheServer() {
        runBlocking { store.load() }
        desk.on("POST /v1/templates/preview") { json(body = """{"subject":"","html":"<p>Hello Bo</p>","problems":[]}""") }
        val p = runBlocking { store.previewReply("<p>Hello {{customer.name}}</p>", "m1") }
        assertEquals("<p>Hello Bo</p>", p.html)
        assertTrue("""{{customer.name}}""" in desk.requests("POST /v1/templates/preview").single().bodyText)
    }

    // MARK: Recipients, preview and signature of the reply

    @Test fun aReplyCarriesItsToAndBccInTheBody() {
        runBlocking { store.load() }
        desk.on("POST /v1/tickets/t1/messages") { json(201, msg("m9", direction = "outbound")) }
        runBlocking { store.send(OutgoingMessage(MessageKind.Reply, "<p>x</p>", to = listOf("o@x.com"), cc = listOf("c@x.com"), bcc = listOf("b@x.com")), ada) }
        val body = desk.requests("POST /v1/tickets/t1/messages").single().bodyText
        assertEquals("""{"kind":"reply","body_html":"<p>x</p>","to":["o@x.com"],"cc":["c@x.com"],"bcc":["b@x.com"]}""", body)
    }

    @Test fun withoutAChosenToTheBodyLeavesItOutSoTheServerPicksTheCustomersAddress() {
        runBlocking { store.load() }
        desk.on("POST /v1/tickets/t1/messages") { json(201, msg("m9", direction = "outbound")) }
        runBlocking { store.send(OutgoingMessage(MessageKind.Reply, "<p>x</p>"), ada) }
        assertFalse("\"to\"" in desk.requests("POST /v1/tickets/t1/messages").single().bodyText)
    }

    @Test fun theMessageInTheThreadShowsWhoItWasSentTo() {
        runBlocking { store.load() }
        desk.on("POST /v1/tickets/t1/messages") { Thread.sleep(100); json(201, msg("m9", direction = "outbound")) }
        val t = Thread { runBlocking { store.send(OutgoingMessage(MessageKind.Reply, "<p>x</p>", to = listOf("o@x.com")), ada) } }.also { it.start() }
        desk.await { s.messages.any { it.isLocal } }
        assertEquals(listOf("o@x.com"), s.messages.single { it.isLocal }.to)
        t.join()
    }

    @Test fun thePreviewNamesTheAddressAndTheAliasItGoesOutFrom() {
        runBlocking { store.load() }
        desk.on("POST /v1/templates/preview") { json(body = """{"subject":"Re: x","html":"<p>Hi</p><p>Sales team</p>","problems":[]}""") }
        runBlocking { store.previewReply("<p>Hi</p>", "mb1", "sales@x.com") }
        val body = desk.requests("POST /v1/templates/preview").single().bodyText
        assertTrue(body, """"mailbox_id":"mb1"""" in body); assertTrue(body, """"alias":"sales@x.com"""" in body)
        assertTrue(body, """"ticket_id":"t1"""" in body); assertTrue(body, """"kind":"reply"""" in body)
    }

    @Test fun thePreviewWithoutAnAliasSendsNone() {
        runBlocking { store.load() }
        desk.on("POST /v1/templates/preview") { json(body = """{"subject":"","html":"<p>Hi</p>","problems":[]}""") }
        runBlocking { store.previewReply("<p>Hi</p>", "mb1") }
        assertFalse("alias" in desk.requests("POST /v1/templates/preview").single().bodyText)
    }

    @Test fun theSignatureIsAskedForTheChosenAddressAndAlias() {
        runBlocking { store.load() }
        desk.on("GET /v1/tickets/t1/variables") { r -> json(body = """{"values":{},"signature_html":"<p>sig ${r.url.queryParameter("mailbox_id")} ${r.url.queryParameter("alias")}</p>"}""") }
        runBlocking { store.loadVariables("mb2", "sales@x.com") }
        assertEquals("<p>sig mb2 sales@x.com</p>", s.variables?.signatureHtml)
        val last = desk.requests("GET /v1/tickets/t1/variables").last().url
        assertEquals("mb2", last.queryParameter("mailbox_id")); assertEquals("sales@x.com", last.queryParameter("alias"))
        runBlocking { store.loadVariables(null, null) }
        val plain = desk.requests("GET /v1/tickets/t1/variables").last().url
        assertNull(plain.queryParameter("mailbox_id")); assertNull(plain.queryParameter("alias"))
    }

    @Test fun anOlderSignatureAnswerNeverReplacesTheOneForTheLatestChoice() {
        runBlocking { store.load() }
        val slow = Desk.Hold { json(body = """{"values":{},"signature_html":"<p>old</p>"}""") }
        desk.on("GET /v1/tickets/t1/variables") { r -> if (r.url.queryParameter("alias") == "old@x.com") slow.respond() else json(body = """{"values":{},"signature_html":"<p>new</p>"}""") }
        val first = Thread { runBlocking { store.loadVariables("mb1", "old@x.com") } }.also { it.start() }
        slow.awaitArrived()
        runBlocking { store.loadVariables("mb1", "new@x.com") }
        slow.release(); first.join()
        assertEquals("<p>new</p>", s.variables?.signatureHtml)
    }
}
