package de.swovo.opendesk.core.stores

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import de.swovo.opendesk.core.files.AttachmentSource
import de.swovo.opendesk.core.files.AttachmentUploader
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.SavedReply
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.storage.SealedStore
import de.swovo.opendesk.core.stores.Desk.Companion.ticketJson
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import javax.crypto.KeyGenerator

class TicketComposerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var desk: Desk
    private lateinit var store: TicketStore
    private lateinit var drafts: DraftStore
    private lateinit var composer: TicketComposer
    private val ada = UserRef("me", "Ada")
    private val account = DeviceAccount(Instance("https://api.opendesk.sh".toHttpUrl(), "https://api.opendesk.sh".toHttpUrl(), null, true), "me")
    private var typed = 0

    @Before fun setUp() {
        desk = Desk()
        desk.on("GET /v1/tickets/t1") { json(body = ticketJson("t1")) }
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[]}""") }
        store = TicketStore("t1", desk.client, desk.scope, { ada })
        runBlocking { store.load() }
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sealed = SealedStore(PreferenceDataStoreFactory.create(scope = desk.scope, produceFile = { tmp.newFile("v.preferences_pb").also { it.delete() } }), AesGcmBox { key })
        drafts = DraftStore(sealed)
        val source = object : AttachmentSource {
            override fun name(uri: String) = "report.pdf"; override fun size(uri: String): Long? = 5
            override fun open(uri: String) = ByteArrayInputStream("hello".toByteArray())
        }
        desk.on("POST /v1/attachments") { json(201, """{"id":"a1","filename":"report.pdf","content_type":"application/pdf","size_bytes":5,"url":"/v1/attachments/a1"}""") }
        composer = TicketComposer("t1", drafts, { account }, store, AttachmentUploader(desk.client, source), desk.scope, { ada }, onTyping = { typed++ }, saveDebounceMs = 30)
    }

    @After fun tearDown() { desk.close() }

    private val s get() = composer.state.value

    @Test fun typingIsKeptAsASealedDraftAndTellsTheTeam() {
        composer.edit("Hello Bo")
        desk.await { runBlocking { drafts.load(account, "t1", DraftKind.Reply) } != null }
        assertEquals("Hello Bo", runBlocking { drafts.load(account, "t1", DraftKind.Reply) }?.text); assertEquals(1, typed); assertTrue(s.open)
    }

    @Test fun anotherComposerForTheSameTicketRestoresTheDraft() {
        composer.edit("unsent words"); desk.await { runBlocking { drafts.load(account, "t1", DraftKind.Reply) } != null }
        val again = TicketComposer("t1", drafts, { account }, store, null, desk.scope, { ada }, saveDebounceMs = 30)
        runBlocking { again.restore() }
        assertEquals("unsent words", again.state.value.text); assertTrue(again.state.value.open)
    }

    @Test fun replyAndNoteKeepSeparateDrafts() {
        composer.edit("reply text"); desk.await { runBlocking { drafts.load(account, "t1", DraftKind.Reply) } != null }
        composer.setKind(MessageKind.Note)
        desk.await { s.kind == MessageKind.Note }
        assertEquals("", s.text)
        composer.edit("a note"); desk.await { runBlocking { drafts.load(account, "t1", DraftKind.Note) } != null }
        assertEquals("reply text", runBlocking { drafts.load(account, "t1", DraftKind.Reply) }?.text)
        composer.setKind(MessageKind.Reply); desk.await { s.text == "reply text" }
    }

    @Test fun sendingSendsEscapedHtmlAndClearsTheDraft() {
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","kind":"reply","direction":"outbound","author":{"type":"user"},"body_html":"<p>x</p>"}""") }
        composer.edit("Hi <b>there</b> & bye\n\nSecond"); desk.await { runBlocking { drafts.load(account, "t1", DraftKind.Reply) } != null }
        assertTrue(runBlocking { composer.send() })
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        val body = desk.requests("POST /v1/tickets/t1/messages").single().bodyText
        assertTrue(body, """"body_html":"<p>Hi &lt;b&gt;there&lt;/b&gt; &amp; bye</p><p>Second</p>"""" in body)
        assertEquals("", s.text); assertFalse(s.open)
        assertNull(runBlocking { drafts.load(account, "t1", DraftKind.Reply) })
    }

    @Test fun templateVariablesAreSentVerbatim() {
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
        composer.edit("Hello {{customer.name}}, your ticket is {{ticket.number}}")
        runBlocking { composer.send() }
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        val body = desk.requests("POST /v1/tickets/t1/messages").single().bodyText
        assertTrue(body, "Hello {{customer.name}}, your ticket is {{ticket.number}}" in body)
    }

    @Test fun savedReplyIdsAreSentNotExpanded() {
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
        composer.useSavedReply(SavedReply("r1", "Greeting", null, "<p>Dear {{customer.name}}</p>"))
        assertEquals("Dear {{customer.name}}", s.text)
        runBlocking { composer.send() }
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        val body = desk.requests("POST /v1/tickets/t1/messages").single().bodyText
        assertTrue(body, """"saved_reply_ids":["r1"]""" in body); assertTrue("{{customer.name}}" in body)
    }

    @Test fun sendAndSolveSetsTheStatus() {
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
        composer.edit("Done"); runBlocking { composer.send(TicketStatus.Solved) }
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        assertTrue(""""status":"solved"""" in desk.requests("POST /v1/tickets/t1/messages").single().bodyText)
        desk.await { store.state.value.ticket?.status == TicketStatus.Solved }
        assertEquals(TicketStatus.Solved, store.state.value.ticket?.status)
    }

    @Test fun aNoteIsNeverSolvedOrCopied() {
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
        composer.setKind(MessageKind.Note); desk.await { s.kind == MessageKind.Note }
        composer.setCc(listOf("x@y.com")); composer.edit("internal"); runBlocking { composer.send(TicketStatus.Solved) }
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        val body = desk.requests("POST /v1/tickets/t1/messages").single().bodyText
        assertTrue(body, """"kind":"note"""" in body); assertFalse("status" in body); assertFalse("cc" in body)
    }

    // MARK: Send and set a status

    @Test fun everyChosenStatusIsSentAsTheStatusOfTheReply() {
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
        val wanted = listOf(TicketStatus.Pending to "pending", TicketStatus.OnHold to "on_hold", TicketStatus.Solved to "solved", TicketStatus.Closed to "closed")
        wanted.forEachIndexed { i, (status, wire) ->
            composer.edit("Answer $i"); assertEquals(status, composer.outgoing(status)!!.status)
            runBlocking { composer.send(status) }
            desk.await { desk.requests("POST /v1/tickets/t1/messages").size == i + 1 }
            val body = desk.requests("POST /v1/tickets/t1/messages")[i].bodyText
            assertTrue(body, """"status":"$wire"""" in body); assertTrue(body, """"kind":"reply"""" in body)
        }
    }

    @Test fun aPlainSendCarriesNoStatus() {
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
        composer.edit("Just an answer"); assertNull(composer.outgoing()!!.status)
        runBlocking { composer.send() }
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        assertFalse("status" in desk.requests("POST /v1/tickets/t1/messages").single().bodyText)
        assertEquals("the ticket keeps its status", TicketStatus.Open, store.state.value.ticket?.status)
    }

    @Test fun theChosenStatusIsTheTicketsOnceItIsSent() {
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
        composer.edit("Waiting on you"); runBlocking { composer.send(TicketStatus.Pending) }
        desk.await { store.state.value.ticket?.status == TicketStatus.Pending }
        assertEquals(TicketStatus.Pending, store.state.value.ticket?.status)
    }

    @Test fun aNoteNeverCarriesAStatusWhicheverIsChosen() {
        composer.setKind(MessageKind.Note); desk.await { s.kind == MessageKind.Note }
        composer.edit("internal")
        for (status in listOf(TicketStatus.Pending, TicketStatus.OnHold, TicketStatus.Solved)) assertNull("$status", composer.outgoing(status)!!.status)
    }

    @Test fun theMenuOffersTheStatusesTheTicketIsNotIn() {
        val all = listOf(TicketStatus.Pending, TicketStatus.OnHold, TicketStatus.Solved)
        assertEquals(all, sendStatuses(null)); assertEquals(all, sendStatuses(TicketStatus.Open)); assertEquals(all, sendStatuses(TicketStatus.Closed))
        assertEquals(listOf(TicketStatus.OnHold, TicketStatus.Solved), sendStatuses(TicketStatus.Pending))
        assertEquals(listOf(TicketStatus.Pending, TicketStatus.Solved), sendStatuses(TicketStatus.OnHold))
        assertEquals(listOf(TicketStatus.Pending, TicketStatus.OnHold), sendStatuses(TicketStatus.Solved))
    }

    @Test fun failureMessageNeverContainsTheText() {
        desk.on("POST /v1/tickets/t1/messages") { json(500, """{"detail":"The server is busy."}""") }
        composer.edit("a very private customer sentence")
        assertTrue("queued: the thread owns the retry from here", runBlocking { composer.send() })
        desk.await { store.state.value.messages.any { it.deliveryStatus == "failed" } }
        val failed = store.state.value.messages.single { it.isLocal }
        assertEquals("The server is busy.", failed.deliveryError)
        assertFalse(failed.deliveryError.contains("private")); assertFalse(s.error?.contains("private") ?: false); assertFalse(s.sending)
        assertEquals("", s.text)
    }

    @Test fun anEmptyBarCannotSend() {
        assertFalse(s.canSend); assertNull(composer.outgoing()); assertFalse(runBlocking { composer.send() })
        composer.edit("   "); assertFalse(s.canSend)
    }

    @Test fun anAttachmentUploadsAndTravelsWithTheMessage() {
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
        composer.edit("see file"); composer.attach(listOf("c1")) { "report.pdf" to 5L }
        assertFalse("not while it uploads", s.canSend && s.attachments.any { it.uploading })
        desk.await { s.attachments.single().attachment != null }
        runBlocking { composer.send() }
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        assertTrue(""""attachment_ids":["a1"]""" in desk.requests("POST /v1/tickets/t1/messages").single().bodyText)
    }

    @Test fun aRefusedFileIsShownAndDoesNotBlockTheSend() {
        val bad = TicketComposer("t1", drafts, { account }, store, AttachmentUploader(desk.client, object : AttachmentSource {
            override fun name(uri: String) = "setup.exe"; override fun size(uri: String): Long? = 5; override fun open(uri: String) = ByteArrayInputStream("hello".toByteArray())
        }), desk.scope, { ada }, saveDebounceMs = 30)
        bad.edit("hi"); bad.attach(listOf("c1")) { "setup.exe" to 5L }
        desk.await { bad.state.value.attachments.single().error != null }
        assertEquals("This kind of file can't be sent.", bad.state.value.attachments.single().error)
        assertTrue(bad.state.value.canSend)
        assertEquals(0, desk.requests("POST /v1/attachments").size)
    }

    @Test fun removingAnAttachmentDropsIt() {
        composer.attach(listOf("c1")) { "report.pdf" to 5L }; desk.await { s.attachments.single().attachment != null }
        composer.removeAttachment(s.attachments.single().localId); assertEquals(0, s.attachments.size)
    }

    // MARK: Recipients (To, Cc, Bcc, Reply all)

    @Test fun aReplyCarriesItsToCcAndBccAndANoteCarriesNone() {
        composer.edit("Hello"); composer.setTo(listOf("other@x.com"), "bo@x.com"); composer.setCc(listOf("cc@x.com")); composer.setBcc(listOf("bcc@x.com"))
        val out = composer.outgoing()!!
        assertEquals(listOf("other@x.com"), out.to); assertEquals(listOf("cc@x.com"), out.cc); assertEquals(listOf("bcc@x.com"), out.bcc)
        composer.setKind(MessageKind.Note); desk.await { s.kind == MessageKind.Note }
        composer.edit("internal")
        val note = composer.outgoing()!!
        assertEquals(emptyList<String>(), note.to); assertEquals(emptyList<String>(), note.cc); assertEquals(emptyList<String>(), note.bcc)
    }

    @Test fun theDefaultRecipientIsNotSentAsAChoice() {
        composer.setTo(listOf("Bo@X.com"), "bo@x.com")
        assertNull(s.to); composer.edit("Hi"); assertEquals(emptyList<String>(), composer.outgoing()!!.to)
        composer.setTo(listOf("bo@x.com", "second@x.com"), "bo@x.com")
        assertEquals(listOf("bo@x.com", "second@x.com"), s.to)
    }

    @Test fun clearingTheToLineFallsBackToTheDefault() {
        composer.setTo(listOf("other@x.com"), "bo@x.com"); composer.setTo(emptyList(), "bo@x.com")
        assertNull(s.to)
    }

    @Test fun toCcAndBccAreKeptInTheDraftAndComeBack() {
        composer.edit("Hello"); composer.setTo(listOf("other@x.com"), "bo@x.com"); composer.setCc(listOf("cc@x.com")); composer.setBcc(listOf("bcc@x.com"))
        desk.await { runBlocking { drafts.load(account, "t1", DraftKind.Reply) }?.bcc == listOf("bcc@x.com") }
        val stored = runBlocking { drafts.load(account, "t1", DraftKind.Reply) }!!
        assertEquals(listOf("other@x.com"), stored.to); assertEquals(listOf("cc@x.com"), stored.cc); assertEquals(listOf("bcc@x.com"), stored.bcc)
        val again = TicketComposer("t1", drafts, { account }, store, null, desk.scope, { ada }, saveDebounceMs = 30)
        runBlocking { again.restore() }
        val back = again.state.value
        assertEquals("Hello", back.text); assertEquals(listOf("other@x.com"), back.to); assertEquals(listOf("cc@x.com"), back.cc); assertEquals(listOf("bcc@x.com"), back.bcc)
        assertTrue("the copies show when the draft has some", back.showCopies)
    }

    @Test fun aSentReplyGoesToTheChosenPeopleAndTheBarStartsClean() {
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
        composer.edit("Hello"); composer.setTo(listOf("other@x.com"), "bo@x.com"); composer.setCc(listOf("cc@x.com")); composer.setBcc(listOf("bcc@x.com")); composer.setCopies(true)
        runBlocking { composer.send() }
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        val body = desk.requests("POST /v1/tickets/t1/messages").single().bodyText
        assertTrue(body, """"to":["other@x.com"]""" in body); assertTrue(body, """"cc":["cc@x.com"]""" in body); assertTrue(body, """"bcc":["bcc@x.com"]""" in body)
        assertNull(s.to); assertEquals(emptyList<String>(), s.cc); assertEquals(emptyList<String>(), s.bcc); assertFalse(s.showCopies); assertEquals(emptyList<String>(), s.replyAllAdded)
    }

    @Test fun replyAllFillsTheCcAndBackToReplyTakesOnlyThoseOutAgain() {
        composer.setCc(listOf("typed@x.com"))
        composer.setReplyAll(true, listOf("cy@x.com", "di@x.com"))
        assertEquals(listOf("typed@x.com", "cy@x.com", "di@x.com"), s.cc); assertEquals(listOf("cy@x.com", "di@x.com"), s.replyAllAdded); assertTrue(s.showCopies)
        composer.setReplyAll(false, listOf("cy@x.com", "di@x.com"))
        assertEquals(listOf("typed@x.com"), s.cc); assertEquals(emptyList<String>(), s.replyAllAdded)
    }

    @Test fun replyAllDoesNotCopyWhoIsAlreadyInTheCc() {
        composer.setCc(listOf("cy@x.com")); composer.setReplyAll(true, listOf("CY@x.com", "di@x.com"))
        assertEquals(listOf("cy@x.com", "di@x.com"), s.cc); assertEquals(listOf("di@x.com"), s.replyAllAdded)
    }

    @Test fun switchingToANoteLeavesTheRecipientsOfTheReplyBehind() {
        composer.setCc(listOf("cc@x.com")); composer.setBcc(listOf("bcc@x.com")); composer.setTo(listOf("o@x.com"), "bo@x.com")
        composer.setKind(MessageKind.Note); desk.await { s.kind == MessageKind.Note }
        assertEquals(emptyList<String>(), s.cc); assertEquals(emptyList<String>(), s.bcc); assertNull(s.to); assertFalse(s.showCopies)
    }
}
