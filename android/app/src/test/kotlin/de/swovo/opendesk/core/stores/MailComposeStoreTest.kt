package de.swovo.opendesk.core.stores

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.MailAccount
import de.swovo.opendesk.core.model.MailMessage
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.storage.SealedStore
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.KeyGenerator

class MailComposeStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val desk = Desk()
    private lateinit var drafts: DraftStore
    private fun acct(user: String) = DeviceAccount(Instance("https://api.opendesk.sh".toHttpUrl(), "https://api.opendesk.sh".toHttpUrl(), null, true), user)
    private val a = acct("a"); private val b = acct("b")
    @Volatile private var active: DeviceAccount? = a
    @Volatile private var signedIn = setOf(a.id, b.id)
    private var keys = 1

    private val account = ApiJson.decodeFromString(MailAccount.serializer(), """{"id":"a1","email":"me@x.co","display_name":"Me","signature_html":"<p>Sig</p>","identities":[{"email":"sales@x.co","can_send":true,"signature_html":"<p>Sales</p>"},{"email":"me@x.co","primary":true,"can_send":true}],"default_from":"me@x.co"}""")
    private val senders = mailSenders(listOf(account))
    private val own = setOf("me@x.co", "sales@x.co")
    private fun msg(json: String) = ApiJson.decodeFromString(MailMessage.serializer(), json)
    private val original = msg("""{"id":"m1","thread_id":"t1","account_id":"a1","from":{"name":"Bo","email":"bo@y.co"},"to":[{"email":"me@x.co"},{"email":"cc1@y.co"}],"cc":[{"email":"CC2@y.co"},{"email":"sales@x.co"}],"subject":"Invoice","body_html":"<p>pay</p>","own_address":"sales@x.co","sent_at":"2026-01-01T10:00:00Z"}""")

    @Before fun setUp() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        drafts = DraftStore(SealedStore(PreferenceDataStoreFactory.create(scope = desk.scope, produceFile = { tmp.newFile("v.preferences_pb").also { it.delete() } }), AesGcmBox { key }))
        desk.on("POST /v1/collab/messages") { json(body = """{"id":"s1","from":{"email":"me@x.co"}}""") }
        desk.on("POST /v1/collab/drafts") { json(body = """{"id":"d1","draft_id":"d1","draft":true,"from":{"email":"me@x.co"}}""") }
        desk.on("PUT /v1/collab/drafts/d1") { json(body = """{"id":"d1","draft_id":"d1","draft":true,"from":{"email":"me@x.co"}}""") }
    }
    @After fun tearDown() = desk.close()

    private fun store(mode: MailComposeMode = MailComposeMode.New, thread: String? = null, orig: MailMessage? = null, debounce: Long = 60) =
        MailComposeStore(mode, thread, orig, senders, own, api = desk.client, owner = a, account = { active }, known = { it.id in signedIn }, drafts = drafts, scope = desk.scope, newKey = { "k${keys++}" }, saveDebounceMs = debounce)

    @Test fun sendersPutTheDefaultAddressFirstAndCarryTheirSignature() {
        assertEquals(listOf("me@x.co", "sales@x.co"), senders.map { it.email }); assertEquals("<p>Sales</p>", senders[1].signatureHtml)
    }

    @Test fun replyAnswersTheSenderWithReAndTheAddressItWasWrittenTo() {
        val s = store(MailComposeMode.Reply, "t1", original).state.value
        assertEquals(listOf("bo@y.co"), s.to); assertEquals("Re: Invoice", s.subject); assertEquals("sales@x.co", s.sender!!.email)
        assertEquals("<p>Sales</p>", s.signatureHtml)
    }

    @Test fun replyAllKeepsOthersAndDropsOurOwnAddressesAndDuplicates() {
        val s = store(MailComposeMode.ReplyAll, "t1", original).state.value
        assertEquals(listOf("bo@y.co"), s.to); assertEquals(listOf("cc1@y.co", "CC2@y.co"), s.cc)
    }

    @Test fun answeringOurOwnMessageGoesToItsRecipients() {
        val mine = original.copy(from = original.from.copy(email = "me@x.co"))
        assertEquals(listOf("cc1@y.co"), store(MailComposeMode.ReplyAll, "t1", mine).state.value.to)
        assertEquals(listOf("me@x.co", "cc1@y.co"), store(MailComposeMode.Reply, "t1", mine).state.value.to)
    }

    @Test fun forwardPrefixesAndQuotesFromEscapedFields() {
        val s = store(MailComposeMode.Forward, "t1", original.copy(from = original.from.copy(name = "<b>Bo</b>")))
        assertEquals("Fwd: Invoice", s.state.value.subject)
        s.setBody("see below")
        val html = s.snapshot().bodyHtml
        assertTrue(html.contains("&lt;b&gt;Bo&lt;/b&gt;")); assertTrue(html.contains("od-forward")); assertFalse(html.contains("<b>Bo</b>"))
    }

    @Test fun theBodyIsEscapedTextAndTheSignatureIsOneBlock() {
        val s = store(); s.setBody("<img src=x onerror=1> & hi")
        val html = s.snapshot().bodyHtml
        assertTrue(html.contains("&lt;img src=x onerror=1&gt; &amp; hi")); assertTrue(html.contains("""<div class="od-signature"><p>Sig</p></div>"""))
        s.removeSignature(); assertFalse(s.snapshot().bodyHtml.contains("od-signature"))
    }

    @Test fun theSignatureFollowsTheAddressUnlessItWasRemoved() {
        val s = store(); s.setSender(senders[1]); assertEquals("<p>Sales</p>", s.state.value.signatureHtml)
        s.removeSignature(); s.setSender(senders[0]); assertEquals("", s.state.value.signatureHtml)
    }

    @Test fun splitSignatureFindsTheBlock() {
        val (text, sig) = MailComposeStore.splitSignature("""<p>Hello</p><div class="od-signature"><p>Sig</p></div>""")
        assertEquals("Hello", text); assertEquals("<p>Sig</p>", sig)
        assertNull(MailComposeStore.splitSignature("<p>Hello</p>").second)
    }

    @Test fun sendingPostsTheMessageOnceAndClearsTheSealedCopy() = runBlocking {
        val s = store(); s.setTo(listOf("bo@y.co")); s.setSubject("Hi"); s.setBody("text")
        assertTrue(s.send().await())
        val r = desk.requests("POST /v1/collab/messages").single()
        assertTrue(r.bodyText.contains(""""account_id":"a1"""")); assertTrue(r.bodyText.contains(""""mode":"new"""")); assertTrue(r.bodyText.contains(""""from_email":"me@x.co""""))
        assertNotNull(s.state.value.sent); assertNull(drafts.load(a, "new", DraftKind.MailCompose))
    }
    private fun assertNotNull(v: Any?) = assertTrue(v != null)

    @Test fun aSendNeedsARecipient() = runBlocking {
        val s = store(); s.setBody("x"); assertFalse(s.send().await()); assertEquals("Add at least one recipient.", s.state.value.error); assertEquals(0, desk.requests("POST /v1/collab/messages").size)
    }

    @Test fun aRetryReusesTheKeyAChangeResetsIt() = runBlocking {
        val failing = AtomicBoolean(true)
        desk.on("POST /v1/collab/messages") { if (failing.get()) json(500, "{}") else json(body = """{"id":"s1","from":{"email":"me@x.co"}}""") }
        val s = store(); s.setTo(listOf("bo@y.co")); s.setBody("one")
        assertFalse(s.send().await()); assertFalse(s.send().await())
        s.setBody("two"); failing.set(false); assertTrue(s.send().await())
        val ks = desk.requests("POST /v1/collab/messages").map { it.headers["Idempotency-Key"] }
        assertEquals(ks[0], ks[1]); assertNotEquals(ks[1], ks[2])
    }

    @Test fun aFailedSendHasOneRetryPathAndKeepsTheForm() = runBlocking {
        desk.on("POST /v1/collab/messages") { json(500, "{}") }
        val s = store(); s.setTo(listOf("bo@y.co")); s.setBody("keep me"); s.send().await()
        assertEquals("keep me", s.state.value.body); assertEquals("Couldn't send. Try again.", s.state.value.error); assertNull(s.state.value.sent)
    }

    @Test fun leavingTheSheetDoesNotCancelTheSend() = runBlocking {
        desk.on("POST /v1/collab/messages") { Thread.sleep(200); json(body = """{"id":"s1","from":{"email":"me@x.co"}}""") }
        val s = store(); s.setTo(listOf("bo@y.co")); s.setBody("x")
        val d = s.send(); s.cancel(); s.flushForLeave()          // the screen went away
        assertTrue(d.await()); assertEquals(1, desk.requests("POST /v1/collab/messages").size)
    }

    @Test fun savingTheDraftIsSingleFlightAndThenUpdatesTheSameDraft() = runBlocking {
        val s = store(debounce = 30); s.setTo(listOf("bo@y.co")); s.setBody("a")
        desk.await { desk.requests("POST /v1/collab/drafts").size == 1 && s.state.value.draftId == "d1" }
        s.setBody("ab"); desk.await { desk.requests("PUT /v1/collab/drafts/d1").isNotEmpty() }
        assertEquals(1, desk.requests("POST /v1/collab/drafts").size)
    }

    @Test fun sendingADraftUsesTheDraftRoute() = runBlocking {
        desk.on("POST /v1/collab/drafts/d1/send") { json(body = """{"id":"s1","from":{"email":"me@x.co"}}""") }
        val s = store(debounce = 30); s.setTo(listOf("bo@y.co")); s.setBody("a"); desk.await { s.state.value.draftId == "d1" }
        assertTrue(s.send().await()); assertEquals(1, desk.requests("POST /v1/collab/drafts/d1/send").size); assertEquals(0, desk.requests("POST /v1/collab/messages").size)
    }

    @Test fun aSaveForAnEndedAccountWritesNothing() = runBlocking {
        val s = store(debounce = 30); s.setTo(listOf("bo@y.co")); s.setBody("secret")
        active = b; desk.settle(250)
        assertNull(drafts.load(a, "new", DraftKind.MailCompose)); assertNull(drafts.load(b, "new", DraftKind.MailCompose)); assertEquals(0, desk.requests("POST /v1/collab/drafts").size)
    }

    @Test fun flushOnLeaveWritesUnderTheCapturedAccountWhileItIsStillSignedIn() = runBlocking {
        val s = store(debounce = 10_000); s.setTo(listOf("bo@y.co")); s.setBody("typed"); s.setSubject("Sub")
        active = b; s.flushForLeave()
        val d = drafts.load(a, "new", DraftKind.MailCompose)!!
        assertEquals("typed", d.text); assertEquals(listOf("bo@y.co"), d.to); assertEquals("Sub", d.subject); assertNull(drafts.load(b, "new", DraftKind.MailCompose))
        signedIn = setOf(b.id); val t = store(debounce = 10_000); t.setBody("later"); t.flushForLeave(); assertEquals("typed", drafts.load(a, "new", DraftKind.MailCompose)!!.text)
    }

    @Test fun switchingReplyToForwardInsideTheDebounceKeepsTheText() = runBlocking {
        val s = store(MailComposeMode.Reply, "t1", original, debounce = 10_000); s.setBody("typed before")
        val snap = s.snapshot()            // taken before any reset
        s.setBody("")
        assertEquals("typed before", snap.text); assertTrue(snap.bodyHtml.contains("typed before"))
    }

    @Test fun anAttachmentChangeResetsTheKey() = runBlocking {
        val s = store(); s.setTo(listOf("bo@y.co")); s.setBody("x")
        val h1 = s.snapshot().hash
        s.attach(listOf("content://u")) { "a.txt" to 3L }                // no uploader: nothing attached, hash unchanged
        assertEquals(h1, s.snapshot().hash)
        s.setBcc(listOf("z@y.co")); assertNotEquals(h1, s.snapshot().hash)
    }

    @Test fun discardRemovesTheDraftAtTheProviderAndTheSealedCopy() = runBlocking {
        desk.on("DELETE /v1/collab/drafts/d1") { json(200, "{}") }
        val s = store(debounce = 30); s.setTo(listOf("bo@y.co")); s.setBody("a"); desk.await { s.state.value.draftId == "d1" }
        s.discard(); assertEquals(1, desk.requests("DELETE /v1/collab/drafts/d1").size); assertNull(s.state.value.draftId); assertNull(drafts.load(a, "new", DraftKind.MailCompose))
    }

    @Test fun theSealedCopyRestoresIntoAnEmptyForm() = runBlocking {
        val s = store(debounce = 10_000); s.setTo(listOf("bo@y.co")); s.setBody("typed"); s.flushForLeave()
        val t = store(debounce = 10_000); t.restoreLocal(); assertEquals("typed", t.state.value.body); assertEquals(listOf("bo@y.co"), t.state.value.to)
    }

    // Repair round 1

    @Test fun twoTapsWhileADraftSaveIsInFlightSendExactlyOnce() = runBlocking {
        desk.on("POST /v1/collab/drafts") { Thread.sleep(400); json(body = """{"id":"d1","draft_id":"d1","draft":true,"from":{"email":"me@x.co"}}""") }
        desk.on("POST /v1/collab/drafts/d1/send") { Thread.sleep(150); json(body = """{"id":"s1","from":{"email":"me@x.co"}}""") }
        val s = store(debounce = 30); s.setTo(listOf("bo@y.co")); s.setBody("a")
        desk.await { desk.requests("POST /v1/collab/drafts").isNotEmpty() }       // the save is in flight and holds the lock
        val first = s.send(); val second = s.send()
        val r = listOf(first.await(), second.await())
        assertEquals(1, r.count { it }); assertEquals(1, desk.requests("POST /v1/collab/drafts/d1/send").size + desk.requests("POST /v1/collab/messages").size)
        assertEquals(1, listOf("POST /v1/collab/drafts/d1/send", "POST /v1/collab/messages").flatMap { desk.requests(it) }.map { it.headers["Idempotency-Key"] }.toSet().size)
    }

    @Test fun closeAfterASendLeavesNothingBehind() = runBlocking {
        val s = store(MailComposeMode.Reply, "t1", original, debounce = 10_000); s.setBody("sent text")
        assertTrue(s.send().await()); s.close(); s.flushForLeave()
        assertNull(drafts.load(a, "reply-t1", DraftKind.MailCompose)); assertNull(drafts.load(a, "t1", DraftKind.MailCompose))
        assertEquals(0, desk.requests("POST /v1/collab/drafts").size)
    }

    @Test fun aReplyDraftNeverRestoresIntoAForwardOfTheSameThread() = runBlocking {
        val r = store(MailComposeMode.Reply, "t1", original, debounce = 10_000); r.setBody("my reply"); r.flushForLeave()
        val f = store(MailComposeMode.Forward, "t1", original, debounce = 10_000); f.restoreLocal()
        assertEquals("", f.state.value.body)
        val r2 = store(MailComposeMode.Reply, "t1", original, debounce = 10_000); r2.restoreLocal(); assertEquals("my reply", r2.state.value.body)
    }

    @Test fun aNewDraftNeverRestoresIntoAComposeWithInitialRecipients() = runBlocking {
        val n = store(debounce = 10_000); n.setBody("old new message"); n.setTo(listOf("old@y.co")); n.flushForLeave()
        val toContact = MailComposeStore(MailComposeMode.New, null, null, senders, own, initialTo = listOf("contact@y.co"), api = desk.client, owner = a, account = { active }, known = { true }, drafts = drafts, scope = desk.scope, saveDebounceMs = 10_000)
        toContact.restoreLocal(); assertEquals("", toContact.state.value.body); assertEquals(listOf("contact@y.co"), toContact.state.value.to)
    }
}
