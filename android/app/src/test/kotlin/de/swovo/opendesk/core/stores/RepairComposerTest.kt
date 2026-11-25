package de.swovo.opendesk.core.stores

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import de.swovo.opendesk.core.files.AttachmentSource
import de.swovo.opendesk.core.files.AttachmentUploader
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.storage.SealedStore
import de.swovo.opendesk.core.stores.Desk.Companion.ticketJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
import java.io.ByteArrayInputStream
import javax.crypto.KeyGenerator

/** Repair round 1: the composer, its drafts and its send (S2, C2, C4, C11). */
class RepairComposerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var desk: Desk
    private lateinit var store: TicketStore
    private lateinit var drafts: DraftStore
    private lateinit var sealed: SealedStore
    private val ada = UserRef("me", "Ada")
    private fun acct(user: String) = DeviceAccount(Instance("https://api.opendesk.sh".toHttpUrl(), "https://api.opendesk.sh".toHttpUrl(), null, true), user)
    private val a = acct("a"); private val b = acct("b")
    @Volatile private var active: DeviceAccount? = a
    @Volatile private var signedIn: Set<String> = setOf(a.id, b.id)

    @Before fun setUp() {
        desk = Desk()
        desk.on("GET /v1/tickets/t1") { json(body = ticketJson("t1")) }
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[]}""") }
        store = TicketStore("t1", desk.client, desk.scope, { ada })
        runBlocking { store.load() }
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        sealed = SealedStore(PreferenceDataStoreFactory.create(scope = desk.scope, produceFile = { tmp.newFile("v.preferences_pb").also { it.delete() } }), AesGcmBox { key })
        drafts = DraftStore(sealed)
    }

    @After fun tearDown() { desk.close() }

    private fun composer(uploader: AttachmentUploader? = null, scope: CoroutineScope = desk.scope) =
        TicketComposer("t1", drafts, { active }, store, uploader, scope, { ada }, saveDebounceMs = 80, known = { it.id in signedIn })

    private fun drafted(account: DeviceAccount, kind: DraftKind = DraftKind.Reply) = runBlocking { drafts.load(account, "t1", kind) }
    private val anyDraft get() = sealed.let { s -> runBlocking { s.names() }.filter { it.startsWith("draft.") } }

    // MARK: S2

    @Test fun aDraftIsNeverSavedUnderAnotherAccount() {
        val c = composer()
        c.edit("words typed on account A")
        active = b // the person switched account inside the debounce window
        desk.settle(400)
        assertNull(drafted(b)); assertEquals("nothing is written under B or A by the late save", emptyList<String>(), anyDraft)
    }

    @Test fun anEndedAccountLeavesNoDraftBehind() {
        val c = composer()
        c.edit("typed, then the account ended")
        signedIn = setOf(b.id); active = null
        desk.settle(400)
        assertEquals(emptyList<String>(), anyDraft)
        runBlocking { drafts.wipe(a) }
        assertEquals(emptyList<String>(), anyDraft)
    }

    @Test fun leavingSavesUnderTheCapturedAccountBeforeTheComposerIsDropped() {
        val c = composer()
        c.edit("typed just before switching away")
        active = b // switching account: A still exists
        runBlocking { c.flushForLeave() }
        c.cancel()
        assertEquals("typed just before switching away", drafted(a)?.text); assertNull(drafted(b))
        desk.settle(300)
        assertNull("the cancelled debounce never writes", drafted(b))
    }

    @Test fun aCancelledComposerWritesNothingMore() {
        val c = composer(); c.edit("x"); c.cancel(); desk.settle(300)
        assertEquals(emptyList<String>(), anyDraft)
    }

    // MARK: C2

    @Test fun switchingReplyToNoteInsideTheDebounceKeepsTheReplyText() {
        val c = composer()
        c.edit("reply text")
        c.setKind(MessageKind.Note) // inside the 80 ms window
        desk.await { drafted(a) != null }
        assertEquals("reply text", drafted(a)?.text)
    }

    @Test fun aBlankNewKindNeverDeletesTheStoredDraftOfThatKind() {
        runBlocking { drafts.save(a, "t1", DraftKind.Note, Draft("stored note draft")) }
        val c = composer()
        c.edit("reply"); c.setKind(MessageKind.Note); c.setKind(MessageKind.Reply); c.setKind(MessageKind.Note)
        desk.settle(500)
        assertEquals("the stored note draft survives the switches", "stored note draft", drafted(a, DraftKind.Note)?.text)
        desk.await { c.state.value.kind == MessageKind.Note && c.state.value.text == "stored note draft" }
    }

    @Test fun aDraftTypedBeforeRestoreIsMergedNotOverwritten() {
        runBlocking { drafts.save(a, "t1", DraftKind.Reply, Draft("older stored draft")) }
        val c = composer()
        c.edit("typed first")
        runBlocking { c.restore() }
        desk.settle(300)
        val text = drafted(a)!!.text
        assertTrue(text, "older stored draft" in text && "typed first" in text)
    }

    // MARK: C4

    @Test fun theBarIsClearedOnceTheMessageIsQueuedAndAFailedSendHasOneRetryPath() {
        desk.on("POST /v1/tickets/t1/messages") { json(503, """{"detail":"down"}""") }
        val c = composer()
        c.edit("a private reply")
        assertTrue(runBlocking { c.send() })
        assertEquals("", c.state.value.text); assertFalse("nothing to send a second time", c.state.value.canSend)
        assertNull(drafted(a))
        desk.await { store.state.value.messages.any { it.deliveryStatus == "failed" } }
        assertEquals(1, store.state.value.messages.count { it.isLocal })
        assertFalse(store.state.value.messages.single().deliveryError.contains("private"))
    }

    @Test fun leavingTheScreenDoesNotCancelTheSend() {
        desk.on("POST /v1/tickets/t1/messages") { Thread.sleep(250); json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
        val screen = CoroutineScope(Job())
        val c = composer(scope = desk.scope)
        c.edit("hello")
        val sending = screen.launch { c.send() }
        runBlocking { sending.join() }
        screen.coroutineContext[Job]!!.cancel() // the screen went away while the POST was in flight
        desk.await { store.state.value.messages.any { it.id == "m1" } }
        assertEquals(1, desk.requests("POST /v1/tickets/t1/messages").size)
    }

    // MARK: C11

    @Test fun aMultiPickCannotGoPastTwentyFiles() {
        desk.on("POST /v1/attachments") { json(201, """{"id":"a${System.nanoTime()}","filename":"f.pdf","size_bytes":5}""") }
        val source = object : AttachmentSource {
            override fun name(uri: String) = "f$uri.pdf"; override fun size(uri: String): Long? = 5; override fun open(uri: String) = ByteArrayInputStream("hello".toByteArray())
        }
        val c = composer(AttachmentUploader(desk.client, source))
        c.attach((1..21).map { it.toString() }) { "f$it.pdf" to 5L }
        desk.await { c.state.value.attachments.none { it.uploading } }
        assertEquals(1, c.state.value.attachments.count { it.error == "A message can have up to 20 files." })
        assertEquals(20, desk.requests("POST /v1/attachments").size)
    }

    @Test fun aMultiPickCannotGoPastTheTotalSize() {
        desk.on("POST /v1/attachments") { json(201, """{"id":"a${System.nanoTime()}","size_bytes":10485760}""") }
        val source = object : AttachmentSource {
            override fun name(uri: String) = "f$uri.bin2"; override fun size(uri: String): Long? = 10L shl 20; override fun open(uri: String) = ByteArrayInputStream(ByteArray(10 shl 20))
        }
        val c = composer(AttachmentUploader(desk.client, source))
        c.attach(listOf("1", "2", "3")) { "f$it.bin2" to (10L shl 20) }
        desk.await(15000) { c.state.value.attachments.none { it.uploading } }
        assertEquals(1, c.state.value.attachments.count { it.error == "This file is too large. Files can be up to 25 MB." })
        assertEquals(2, desk.requests("POST /v1/attachments").size)
    }

    // MARK: B2 (repair round 1): Ollie's text and Undo

    @Test fun anAiDraftOverAnInternalNoteIsAReplyAndUndoPutsTheNoteBackAsANote() = runBlocking {
        val c = composer(); c.setKind(MessageKind.Note); c.edit("internal note text")
        c.applyAi(MessageKind.Reply, "AI customer reply")
        assertEquals(MessageKind.Reply, c.state.value.kind); assertEquals("AI customer reply", c.state.value.text)
        c.undoAi()
        assertEquals("the undo restores the kind as well as the text", MessageKind.Note, c.state.value.kind); assertEquals("internal note text", c.state.value.text)
        assertNull(c.state.value.undo)
    }

    @Test fun anAiTextNeverOverwritesTheStoredReplyDraftAndUndoRestoresIt() = runBlocking {
        drafts.save(a, "t1", DraftKind.Reply, Draft("stored reply draft"))
        val c = composer(); c.setKind(MessageKind.Note); c.edit("internal")
        c.applyAi(MessageKind.Reply, "AI text")
        assertTrue("both texts are there", c.state.value.text.contains("stored reply draft") && c.state.value.text.contains("AI text"))
        c.undoAi()
        assertEquals(MessageKind.Note, c.state.value.kind); assertEquals("internal", c.state.value.text)
        c.setKind(MessageKind.Reply); desk.await { c.state.value.text == "stored reply draft" }
    }

    @Test fun anAiTextOverTypedReplyTextKeepsItInTheUndo() = runBlocking {
        val c = composer(); c.edit("what I typed")
        c.applyAi(MessageKind.Reply, "suggested reply"); assertEquals("suggested reply", c.state.value.text.substringAfterLast("\n\n"))
        c.undoAi(); assertEquals("what I typed", c.state.value.text)
    }

    @Test fun sendingClearsTheUndo() = runBlocking {
        val c = composer(); c.edit("typed"); c.applyAi(MessageKind.Reply, "ai text")
        assertTrue(c.state.value.undo != null); assertTrue(c.send()); assertNull(c.state.value.undo)
    }
}
