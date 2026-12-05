package de.swovo.opendesk.core.stores

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.MessageFromAccount
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.storage.SealedStore
import de.swovo.opendesk.core.stores.Desk.Companion.ticketJson
import de.swovo.opendesk.core.support.RichSpan
import de.swovo.opendesk.core.support.SpanKind
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

/** The reply bar with an undo hold and with scheduling: what is held is the whole bar, nothing reaches the server until the hold ends. */
class TicketComposerHoldTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var desk: Desk
    private lateinit var store: TicketStore
    private lateinit var drafts: DraftStore
    private lateinit var composer: TicketComposer
    private lateinit var hold: SendHold
    private val ada = UserRef("me", "Ada")
    private val account = DeviceAccount(Instance("https://api.opendesk.sh".toHttpUrl(), "https://api.opendesk.sh".toHttpUrl(), null, true), "me")
    private val undone = mutableListOf<HeldSend>()
    private val failed = mutableListOf<HeldSend>()
    private var seconds = 1
    private val posts get() = desk.requests("POST /v1/tickets/t1/messages")

    @Before fun setUp() {
        desk = Desk()
        desk.on("GET /v1/tickets/t1") { json(body = ticketJson("t1")) }
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[]}""") }
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","kind":"reply","direction":"outbound","author":{"type":"user","user":{"id":"me","name":"Ada"}},"body_html":"<p>x</p>","created_at":"2026-12-05T10:00:00Z"}""") }
        store = TicketStore("t1", desk.client, desk.scope, { ada })
        runBlocking { store.load() }
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        drafts = DraftStore(SealedStore(PreferenceDataStoreFactory.create(scope = desk.scope, produceFile = { tmp.newFile("v.preferences_pb").also { it.delete() } }), AesGcmBox { key }))
        hold = SendHold(desk.scope, { System.currentTimeMillis() }, deliver = { h -> runCatching { store.send(h.message, h.author) }.isSuccess }, onUndone = { undone += it; composer.takeBack(it.restore) }, onFailed = { failed += it })
        composer = TicketComposer(
            "t1", drafts, { account }, store, null, desk.scope, { ada }, saveDebounceMs = 30,
            holding = HoldConfig(hold, { seconds }, { HeldOrigin(account.id, "w1") }, { desk.client }),
        )
    }

    @After fun tearDown() { desk.close() }

    private val s get() = composer.state.value

    private fun fill() {
        composer.edit("Hello Bo")
        composer.format(SpanKind.Bold, 6, 8)
        composer.setCc(listOf("c@x.com")); composer.setBcc(listOf("b@x.com")); composer.setTo(listOf("bo@x.com", "dee@x.com"), "bo@x.com")
        composer.setFrom("m2", "sales@x.com")
    }

    @Test fun aSendWithAHoldPostsNothingAtOnceAndClearsTheBar() {
        fill()
        assertTrue(runBlocking { composer.send(TicketStatus.Pending) })
        assertEquals("", s.text); assertFalse(s.open)
        assertEquals(1, hold.held.value.size); assertTrue(posts.isEmpty())
        desk.settle(400)
        assertTrue("still held a little before the end", posts.isEmpty())
    }

    @Test fun theReplyIsPostedOnceWhenTheHoldEnds() {
        fill()
        runBlocking { composer.send(null) }
        desk.await(3000) { posts.size == 1 }
        assertTrue(hold.held.value.isEmpty()); desk.settle(300); assertEquals(1, posts.size)
        val body = Json.parseToJsonElement(posts.single().bodyText).jsonObject
        assertEquals("reply", body["kind"]!!.jsonPrimitive.content); assertEquals("m2", body["mailbox_id"]!!.jsonPrimitive.content); assertEquals("sales@x.com", body["from_alias"]!!.jsonPrimitive.content)
    }

    @Test fun undoPutsTheWholeReplyBackAndNothingIsPosted() {
        fill()
        runBlocking { composer.send(TicketStatus.Solved) }
        hold.undo(hold.held.value.single().id)
        assertEquals("Hello Bo", s.text); assertEquals(listOf("c@x.com"), s.cc); assertEquals(listOf("b@x.com"), s.bcc); assertEquals(listOf("bo@x.com", "dee@x.com"), s.to)
        assertEquals("m2", s.mailboxId); assertEquals("sales@x.com", s.fromAlias); assertTrue(s.fromPicked); assertEquals(listOf(RichSpan(6, 8, SpanKind.Bold)), s.spans)
        assertTrue(s.open); assertEquals(MessageKind.Reply, s.kind)
        desk.settle(1400)
        assertTrue("nothing was posted", posts.isEmpty())
    }

    @Test fun undoKeepsWhatWasTypedSinceAndPutsTheHeldWordsBeforeIt() {
        fill()
        runBlocking { composer.send(null) }
        composer.edit("Second thought")
        hold.undo(hold.held.value.single().id)
        assertTrue(s.text.startsWith("Hello Bo")); assertTrue(s.text.contains("Second thought"))
    }

    @Test fun aPersonalAddressIsPutBackToo() {
        composer.edit("Hi")
        composer.setFromAccount(MessageFromAccount("acc1", "me@mine.com", "mailbox"))
        runBlocking { composer.send(null) }
        hold.undo(hold.held.value.single().id)
        assertEquals(MessageFromAccount("acc1", "me@mine.com", "mailbox"), s.personalFrom)
    }

    @Test fun theSealedDraftSurvivesTheHoldSoALostProcessLosesNothing() {
        composer.edit("Do not lose me")
        desk.await { runBlocking { drafts.load(account, "t1", DraftKind.Reply) } != null }
        runBlocking { composer.send(null) }
        runBlocking { composer.flushForLeave() }
        assertEquals("Do not lose me", runBlocking { drafts.load(account, "t1", DraftKind.Reply) }?.text)
    }

    @Test fun zeroSecondsSendsAtOnceAsBefore() {
        seconds = 0
        composer.edit("Now")
        assertTrue(runBlocking { composer.send() })
        desk.await { posts.size == 1 }
        assertTrue(hold.held.value.isEmpty())
    }

    @Test fun aNoteIsNeverHeld() {
        seconds = 30
        composer.setKind(MessageKind.Note); composer.edit("Internal")
        assertTrue(runBlocking { composer.send() })
        desk.await { posts.size == 1 }
        assertTrue(hold.held.value.isEmpty())
        assertEquals("note", Json.parseToJsonElement(posts.single().bodyText).jsonObject["kind"]!!.jsonPrimitive.content)
    }

    @Test fun anEmptyBarHoldsNothing() {
        assertFalse(runBlocking { composer.send() }); assertTrue(hold.held.value.isEmpty())
    }

    // MARK: Scheduling

    @Test fun schedulingSendsTheBarAsAReplyAndClearsIt() {
        desk.on("POST /v1/tickets/t1/reply-draft/schedule") { json(body = """{"draft":{"ticket_id":"t1","body_html":"<p>Hello</p>","schedule":{"send_at":"2026-12-06T09:00:00Z"}}}""") }
        fill()
        assertTrue(runBlocking { composer.schedule(java.time.Instant.parse("2026-12-06T09:00:00Z"), TicketStatus.Pending) })
        assertEquals("", s.text)
        val body = Json.parseToJsonElement(desk.requests("POST /v1/tickets/t1/reply-draft/schedule").single().bodyText).jsonObject
        assertEquals("2026-12-06T09:00:00Z", body["send_at"]!!.jsonPrimitive.content)
        val reply = body["reply"]!!.jsonObject
        assertTrue(reply["body_html"]!!.jsonPrimitive.content.contains("<strong>Bo</strong>")); assertEquals("pending", reply["status"]!!.jsonPrimitive.content)
        assertTrue(posts.isEmpty()); assertTrue(hold.held.value.isEmpty())
    }

    @Test fun aRefusedScheduleKeepsTheBarAsItWas() {
        desk.on("POST /v1/tickets/t1/reply-draft/schedule") { json(409, """{"code":"ticket_merged"}""") }
        fill()
        try { runBlocking { composer.schedule(java.time.Instant.parse("2026-12-06T09:00:00Z"), null) } } catch (_: Exception) { }
        assertEquals("Hello Bo", s.text)
    }

    @Test fun aNoteOrAnEmptyBarCannotBeScheduled() {
        composer.setKind(MessageKind.Note); composer.edit("n")
        assertFalse(runBlocking { composer.schedule(java.time.Instant.parse("2026-12-06T09:00:00Z"), null) })
        composer.setKind(MessageKind.Reply)
        assertFalse(runBlocking { composer.schedule(java.time.Instant.parse("2026-12-06T09:00:00Z"), null) })
        assertTrue(desk.requests("POST /v1/tickets/t1/reply-draft/schedule").isEmpty())
    }

    @Test fun aCancelledScheduleGivesTheWordsAndRecipientsBackToTheBar() {
        val back = de.swovo.opendesk.core.model.ReplyDraft(
            ticketId = "t1", bodyHtml = "<p>Kept</p><p>words</p>", to = listOf("bo@x.com", "dee@x.com"), cc = listOf("c@x.com"), bcc = listOf("b@x.com"), mailboxId = "m2",
            attachments = listOf(de.swovo.opendesk.core.model.Attachment("a1", "f.pdf", "application/pdf", 3)),
        )
        composer.takeSchedule(back)
        assertTrue(s.text.contains("Kept")); assertTrue(s.text.contains("words")); assertEquals(listOf("c@x.com"), s.cc); assertEquals(listOf("b@x.com"), s.bcc)
        assertEquals(listOf("bo@x.com", "dee@x.com"), s.to); assertEquals("m2", s.mailboxId); assertEquals(listOf("f.pdf"), s.attachments.map { it.name }); assertNotNull(s.attachments.single().attachment)
        assertTrue(s.open); assertNull(s.error)
    }
}
