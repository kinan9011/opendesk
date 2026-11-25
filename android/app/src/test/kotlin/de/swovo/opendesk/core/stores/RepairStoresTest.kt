package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.files.AttachmentSource
import de.swovo.opendesk.core.files.AttachmentUploader
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.ReplyAddress
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.TeamTab
import de.swovo.opendesk.core.model.ThreadStatus
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.FakeClock
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.stores.Desk.Companion.ticketJson
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

private fun msg(id: String, thread: String? = null, at: String = "2026-01-01T10:00:00Z", kind: String = "reply", body: String = "<p>x</p>") =
    """{"id":"$id","ticket_id":"t1","kind":"$kind","direction":"outbound","author":{"type":"user","user":{"id":"me","name":"Ada"}},"body_html":"$body","created_at":"$at"${thread?.let { ""","thread_id":"$it"""" } ?: ""}}"""

/** Repair round 1: the ticket store (C3, C4, C6, C11). */
class RepairTicketStoreTest {
    private val desk = Desk()
    private val gone = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val ada = UserRef("me", "Ada")
    private val store = TicketStore("t1", desk.client, desk.scope, { ada }, reloadMessagesMs = 30, onGone = { gone += it }, newKey = { "key-1" })
    private val s get() = store.state.value
    @After fun tearDown() { desk.close() }

    private fun load(messages: String = "") {
        desk.on("GET /v1/tickets/t1") { json(body = ticketJson("t1")) }
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[$messages]}""") }
        runBlocking { store.load() }
    }

    @Test fun retryOfAFailedSideThreadReplyReusesTheMessageAndItsKey() {
        load()
        val calls = AtomicInteger()
        desk.on("POST /v1/tickets/t1/threads/th1/messages") { if (calls.incrementAndGet() == 1) json(503, """{"detail":"down"}""") else json(201, msg("m9", "th1")) }
        try { runBlocking { store.replyInThread("th1", "<p>hi</p>", ada) }; fail() } catch (_: Exception) { }
        val failed = s.messages.single()
        assertEquals("failed", failed.deliveryStatus)
        runBlocking { store.retry(failed, ada) }
        assertEquals("the failed copy is replaced, not kept beside the new one", listOf("m9"), s.messages.map { it.id })
        val keys = desk.requests("POST /v1/tickets/t1/threads/th1/messages").map { it.headers["Idempotency-Key"] }
        assertEquals(keys[0], keys[1])
    }

    @Test fun aRetriedFailedMessageDoesNotStayVisible() {
        load()
        val calls = AtomicInteger()
        desk.on("POST /v1/tickets/t1/threads/th1/messages") { if (calls.incrementAndGet() < 3) json(503, "{}") else json(201, msg("m9", "th1")) }
        try { runBlocking { store.replyInThread("th1", "<p>hi</p>", ada) }; fail() } catch (_: Exception) { }
        try { runBlocking { store.retry(s.messages.single(), ada) }; fail() } catch (_: Exception) { }
        assertEquals(1, s.messages.size)
        runBlocking { store.retry(s.messages.single(), ada) }
        assertEquals(listOf("m9"), s.messages.map { it.id })
    }

    @Test fun aSuccessfulReplyClearsTheSharedDraftBanner() {
        desk.on("GET /v1/tickets/t1") { json(body = ticketJson("t1")) }
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[]}""") }
        desk.on("GET /v1/tickets/t1/draft") { json(body = """{"draft":{"ticket_id":"t1","body_html":"<p>d</p>"}}""") }
        runBlocking { store.load(); store.loadAround() }
        assertTrue(s.sharedDraft != null)
        desk.on("POST /v1/tickets/t1/messages") { json(201, msg("m1")) }
        runBlocking { store.send(OutgoingMessage(MessageKind.Reply, "<p>x</p>"), ada) }
        assertNull(s.sharedDraft)
    }

    @Test fun aNoteLeavesTheSharedDraftAlone() {
        desk.on("GET /v1/tickets/t1") { json(body = ticketJson("t1")) }
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[]}""") }
        desk.on("GET /v1/tickets/t1/draft") { json(body = """{"draft":{"ticket_id":"t1","body_html":"<p>d</p>"}}""") }
        runBlocking { store.load(); store.loadAround() }
        desk.on("POST /v1/tickets/t1/messages") { json(201, msg("n1", kind = "note")) }
        runBlocking { store.send(OutgoingMessage(MessageKind.Note, "<p>x</p>"), ada) }
        assertTrue(s.sharedDraft != null)
    }

    @Test fun enqueueShowsTheMessageAtOnceAndDeliverSendsIt() {
        load()
        desk.on("POST /v1/tickets/t1/messages") { json(201, msg("m1")) }
        val id = store.enqueue(OutgoingMessage(MessageKind.Reply, "<p>x</p>"), ada)
        assertTrue(id.startsWith("tmp-")); assertEquals(listOf(id), s.messages.map { it.id })
        runBlocking { store.deliver(id) }
        assertEquals(listOf("m1"), s.messages.map { it.id })
    }

    @Test fun aGoneTicketIsDroppedFromTheList() {
        load()
        desk.on("GET /v1/tickets/t1") { json(404, """{"code":"not_found"}""") }
        runBlocking { store.load() }
        assertEquals(listOf("t1"), gone.toList())
    }

    @Test fun aHiddenEventAndADeleteDropTheRowToo() {
        load()
        store.handle(Desk.event("ticket.hidden", """{"ticket_id":"t1"}"""))
        assertEquals(listOf("t1"), gone.toList())
        val other = TicketStore("t1", desk.client, desk.scope, { ada }, onGone = { gone += "deleted:$it" })
        runBlocking { other.load() }
        desk.on("DELETE /v1/tickets/t1") { json(204, "") }
        runBlocking { other.delete() }
        other.handle(Desk.event("ticket.deleted", """{"ticket_id":"t1"}""", seq = 2))
        assertTrue(gone.contains("deleted:t1"))
    }

    @Test fun aMergeThatFailsOnTheTargetDoesNotMarkTheSourceGone() {
        load()
        desk.on("POST /v1/tickets/t1/merge") { json(404, """{"code":"not_found"}""") }
        try { runBlocking { store.merge(de.swovo.opendesk.core.stores.Desk.parse(ticketJson("t2"))) }; fail() } catch (_: Exception) { }
        assertFalse(s.gone); assertTrue(s.ticket != null); assertEquals(emptyList<String>(), gone.toList())
    }

    @Test fun aMergeThatFailsBecauseTheSourceIsGoneMarksItGone() {
        load()
        desk.on("POST /v1/tickets/t1/merge") { desk.on("GET /v1/tickets/t1") { json(404, "{}") }; json(404, """{"code":"not_found"}""") }
        try { runBlocking { store.merge(de.swovo.opendesk.core.stores.Desk.parse(ticketJson("t2"))) }; fail() } catch (_: Exception) { }
        assertTrue(s.gone)
    }

    @Test fun aRefusedNoteEditPutsBackOnlyThatNoteAndKeepsLaterMessages() {
        load(msg("n1", kind = "note", body = "old"))
        val note = s.messages.single()
        desk.on("PATCH /v1/tickets/t1/messages/n1") {
            // A new message arrives while the edit is in flight; it must survive the rollback.
            store.handle(Desk.event("message.created", """{"ticket_id":"t1","message":${msg("m2", at = "2026-01-02T10:00:00Z")}}"""))
            json(500, """{"detail":"no"}""")
        }
        try { runBlocking { store.editNote(note, "<p>new</p>") }; fail() } catch (_: Exception) { }
        assertEquals(listOf("n1", "m2"), s.messages.map { it.id }); assertEquals("old", s.messages.first().bodyHtml)
    }

    @Test fun aRefusedDeleteBringsBackOnlyThatMessageAndKeepsLaterOnes() {
        load(msg("n1", kind = "note") + "," + msg("m0", at = "2026-01-01T09:00:00Z"))
        val note = s.messages.first { it.id == "n1" }
        desk.on("DELETE /v1/tickets/t1/messages/n1") {
            store.handle(Desk.event("message.created", """{"ticket_id":"t1","message":${msg("m2", at = "2026-01-02T10:00:00Z")}}"""))
            json(500, "{}")
        }
        try { runBlocking { store.deleteMessage(note) }; fail() } catch (_: Exception) { }
        assertEquals(setOf("m0", "n1", "m2"), s.messages.map { it.id }.toSet())
    }

    @Test fun aRestoredTicketIsNoLongerRemoved() {
        load()
        store.handle(Desk.event("ticket.deleted", """{"ticket_id":"t1"}"""))
        assertTrue(s.removed)
        store.handle(Desk.event("ticket.updated", """{"ticket":${ticketJson("t1")},"changes":["deleted_at"]}""", seq = 2))
        assertFalse(s.removed)
    }
}

/** Repair round 1: the inbox list scope (C10, C11). */
class RepairInboxStoreTest {
    private val desk = Desk()
    private val memory = object : ListMemory {
        val values = java.util.concurrent.ConcurrentHashMap<String, String>(); @Volatile var slow = 0L; @Volatile var slowWrite = 0L
        override suspend fun scope(owner: String): String? { val saved = values["s:$owner"]; delay(slow); return saved }
        override suspend fun setScope(owner: String, key: String) { delay(slowWrite); values["s:$owner"] = key }
        override suspend fun sort(list: String): String? = values["o:$list"]
        override suspend fun setSort(list: String, saved: String) { values["o:$list"] = saved }
    }
    private val store = InboxStore(desk.scope, memory, searchDebounceMs = 30, summaryEveryMs = 50)
    @After fun tearDown() { store.stop(); desk.close() }

    @Test fun aLinkedScopeSetWhileTheSavedOneIsStillLoadingWins() {
        memory.slow = 250
        memory.values["s:${desk.client.instance.apiUrl.host}|w1|me"] = "folder:open"
        store.start(desk.client, "me", "w1")
        store.setScope(InboxScope.View("v9")) // the link, before the saved scope was read
        desk.settle(700)
        assertEquals(InboxScope.View("v9"), store.state.value.scope)
        assertTrue(desk.requests("GET /v1/tickets").any { it.url.queryParameter("view_id") == "v9" })
    }

    @Test fun aScopeRequestedBeforeStartIsApplied() {
        store.setScope(InboxScope.Team("a", TeamTab.Open))
        store.start(desk.client, "me", "w1")
        desk.await { store.state.value.loadedOnce }
        assertEquals(InboxScope.Team("a", TeamTab.Open), store.state.value.scope)
        assertEquals("a", desk.requests("GET /v1/tickets").first().url.queryParameter("team_id"))
    }

    @Test fun anAnswerForTheOldScopeNeverLandsUnderTheNewOne() {
        desk.tickets += ticketJson("t1", assignee = "me")
        store.start(desk.client, "me", "w1"); desk.await { store.state.value.loadedOnce }
        val slow = AtomicInteger()
        desk.on("GET /v1/tickets") { r ->
            if (r.url.queryParameter("status") == "solved,closed") json(body = """{"data":[${ticketJson("solved1", status = "solved")}]}""")
            else { slow.incrementAndGet(); Thread.sleep(300); json(body = """{"data":[${ticketJson("late-old")}]}""") }
        }
        memory.slowWrite = 250
        val seen = java.util.concurrent.CopyOnWriteArrayList<Pair<InboxScope, List<String>>>()
        val watcher = desk.scope.launch { store.state.collect { seen += it.scope to it.tickets.map { t -> t.id } } }
        store.reload(); desk.settle(60)
        store.setScope(InboxScope.FolderOf(Folder.Solved))
        desk.settle(900)
        watcher.cancel()
        assertFalse(seen.toString(), seen.any { it.first == InboxScope.FolderOf(Folder.Solved) && "late-old" in it.second })
        assertEquals(listOf("solved1"), store.state.value.tickets.map { it.id })
    }
}

/** Repair round 1: the pick lists and the chat alerts (C7, C8). */
class RepairLookupAndChatTest {
    private val desk = Desk()
    private val clock = FakeClock(10_000_000)
    @After fun tearDown() { desk.close() }

    @Test fun anEventDuringALoadingRoundDoesNotLoseTheOtherKinds() {
        val lookups = WorkspaceLookupStore(desk.scope, debounceMs = 20)
        val teams = AtomicInteger(); val views = AtomicInteger(); val tags = AtomicInteger()
        val answer = java.util.concurrent.atomic.AtomicReference("""{"data":[]}""")
        desk.on("GET /v1/teams") { teams.incrementAndGet(); val body = answer.get(); Thread.sleep(120); json(body = body) }
        desk.on("GET /v1/views") { views.incrementAndGet(); json(body = """{"data":[]}""") }
        desk.on("GET /v1/tags") { tags.incrementAndGet(); json(body = """{"data":[],"next_cursor":null}""") }
        for (r in listOf("members", "mailboxes", "saved-replies", "custom-fields")) desk.on("GET /v1/$r") { json(body = """{"data":[]}""") }
        lookups.start(desk.client); desk.await { lookups.state.value.loadedOnce }
        val t0 = teams.get(); val v0 = views.get(); val g0 = tags.get()
        answer.set("""{"data":[{"id":"t1","name":"Billing"}]}""")
        lookups.handle(Desk.event("team.updated", seq = 1)); lookups.handle(Desk.event("view.updated", seq = 2))
        desk.settle(60)
        lookups.handle(Desk.event("tag.updated", seq = 3)) // a new event while the first round is loading
        desk.settle(700)
        assertTrue("teams reloaded (a restarted round may ask again)", teams.get() - t0 >= 1); assertEquals("the view reload was not lost", 1, views.get() - v0); assertEquals(1, tags.get() - g0)
        assertEquals("the round the new event cancelled still delivers its list", listOf("t1"), lookups.state.value.teams.map { it.id })
        lookups.stop()
    }

    @Test fun aResyncDropsChatsThatAreNoLongerWaiting() {
        val alerts = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        val store = ChatAlertsStore(desk.scope, { reminder, _ -> alerts += reminder }, clock, reminderMs = 100, bannerMs = 5000)
        fun chat(id: String) = ticketJson(id, channel = "chat").dropLast(1) + ""","waiting_since":"2026-01-01T10:00:00Z"}"""
        val page = java.util.concurrent.atomic.AtomicReference("""{"data":[${chat("c1")},${chat("c2")}]}""")
        desk.on("GET /v1/tickets") { json(body = page.get()) }
        store.start(desk.client); desk.await { store.state.value.waiting.size == 2 }
        page.set("""{"data":[${chat("c2")}]}""") // c1 was assigned or closed meanwhile
        store.handle(RealtimeUpdate.Resync)
        desk.await { store.state.value.waiting.map { it.id } == listOf("c2") }
        page.set("""{"data":[]}""")
        store.handle(RealtimeUpdate.Resync)
        desk.await { store.state.value.waiting.isEmpty() }
        val before = alerts.size
        desk.settle(400)
        assertEquals("no reminder for a chat nobody waits for", before, alerts.size)
        store.stop()
    }
}

/** Repair round 1: the new-ticket form's attempt key and limits (C5, C11). */
class RepairNewTicketTest {
    private val desk = Desk()
    private val keys = AtomicInteger()
    private val source = object : AttachmentSource {
        override fun name(uri: String) = "f$uri.pdf"; override fun size(uri: String): Long? = 5; override fun open(uri: String) = ByteArrayInputStream("hello".toByteArray())
    }
    private val store = NewTicketStore(desk.scope, { AttachmentUploader(it, source) }, debounceMs = 20, newKey = { "k-${keys.incrementAndGet()}" })
    @After fun tearDown() { store.stop(); desk.close() }
    private val s get() = store.state.value

    private fun ready() {
        store.start(desk.client, "me", listOf(ReplyAddress("m1", email = "help@acme.com", status = "active")))
        store.setRecipient(Recipient.Address("bo@x.com")); store.update { it.copy(subject = "S", body = "B") }
    }

    @Test fun aRetryAfterRemovingAFailedAttachmentGetsANewKey() {
        ready()
        desk.on("POST /v1/attachments") { json(500, """{"detail":"no"}""") }
        desk.on("POST /v1/tickets") { json(503, """{"detail":"down"}""") }
        store.attach(listOf("1")) { "f1.pdf" to 5L }
        desk.await { s.attachments.single().error != null }
        runBlocking { store.create() }
        store.removeAttachment(s.attachments.single().localId)
        runBlocking { store.create() }
        val sent = desk.requests("POST /v1/tickets").map { it.headers["Idempotency-Key"] }
        assertTrue(sent.toString(), sent[0] != sent[1])
    }

    @Test fun anUploadThatFinishesBetweenTwoAttemptsStartsANewAttempt() {
        ready()
        desk.on("POST /v1/tickets") { json(503, """{"detail":"down"}""") }
        desk.on("POST /v1/attachments") { Thread.sleep(150); json(201, """{"id":"a1","size_bytes":5}""") }
        runBlocking { store.create() }
        store.attach(listOf("1")) { "f1.pdf" to 5L }
        desk.await { s.attachments.single().attachment != null }
        runBlocking { store.create() }
        val sent = desk.requests("POST /v1/tickets").map { it.headers["Idempotency-Key"] }
        assertTrue(sent.toString(), sent[0] != sent[1])
    }

    @Test fun aMultiPickCannotGoPastTwentyFiles() {
        ready()
        desk.on("POST /v1/attachments") { json(201, """{"id":"a${System.nanoTime()}","size_bytes":5}""") }
        store.attach((1..21).map { it.toString() }) { "f$it.pdf" to 5L }
        desk.await { s.attachments.none { it.uploading } }
        assertEquals(1, s.attachments.count { it.error == "A message can have up to 20 files." }); assertEquals(20, desk.requests("POST /v1/attachments").size)
    }
}
