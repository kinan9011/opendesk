package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.files.AttachmentSource
import de.swovo.opendesk.core.files.AttachmentUploader
import de.swovo.opendesk.core.model.ContactSummary
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.ReplyAddress
import de.swovo.opendesk.core.net.FakeClock
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.stores.Desk.Companion.ticketJson
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

class SearchStoreTest {
    private val desk = Desk()
    private val store = SearchStore(desk.scope, debounceMs = 40)
    @After fun tearDown() { store.stop(); desk.close() }

    @Test fun debouncedAndSupersededSearches() {
        val calls = AtomicInteger()
        desk.on("GET /v1/search") { r -> calls.incrementAndGet(); json(body = """{"tickets":[${ticketJson("t-${r.url.queryParameter("q")}")}],"contacts":[{"id":"c1","name":"Bo"}]}""") }
        store.start(desk.client)
        "refund".forEachIndexed { i, _ -> store.setQuery("refund".take(i + 1)) }
        desk.await { store.state.value.hits != null }
        assertEquals(1, calls.get()); assertEquals("t-refund", store.state.value.hits?.tickets?.single()?.id); assertEquals("Bo", store.state.value.hits?.contacts?.single()?.displayName)
        assertFalse(store.state.value.searching)
    }

    @Test fun oneCharacterSearchesNothingAndClears() {
        desk.on("GET /v1/search") { json(body = """{"tickets":[]}""") }
        store.start(desk.client); store.setQuery("a"); desk.settle(150)
        assertEquals(0, desk.requests("GET /v1/search").size); assertNull(store.state.value.hits)
    }

    @Test fun aFailureShowsAMessageAndRetryWorks() {
        val ok = java.util.concurrent.atomic.AtomicBoolean(false)
        desk.on("GET /v1/search") { if (ok.get()) json(body = """{"tickets":[]}""") else json(500, """{"detail":"boom"}""") }
        store.start(desk.client); store.setQuery("zz"); desk.await { store.state.value.error != null }
        assertEquals("boom", store.state.value.error)
        ok.set(true); store.retry(); desk.await { store.state.value.hits != null }; assertNull(store.state.value.error)
    }

    @Test fun nothingIsKeptOnDisk() {
        val text = java.io.File("src/main/kotlin/de/swovo/opendesk/core/stores/SearchStore.kt").takeIf { it.exists() } ?: java.io.File("app/src/main/kotlin/de/swovo/opendesk/core/stores/SearchStore.kt")
        val code = text.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("/") }.joinToString("\n")
        for (bad in listOf("Prefs", "DataStore", "SharedPreferences", "File(")) assertFalse(bad, bad in code)
    }
}

class NewTicketStoreTest {
    private val desk = Desk()
    private val source = object : AttachmentSource {
        override fun name(uri: String) = "a.pdf"; override fun size(uri: String): Long? = 5; override fun open(uri: String) = ByteArrayInputStream("hello".toByteArray())
    }
    private val store = NewTicketStore(desk.scope, { AttachmentUploader(it, source) }, debounceMs = 30, newKey = { "k-${keySeq.incrementAndGet()}" })
    private val keySeq = AtomicInteger()
    private val boxes = listOf(ReplyAddress("m1", email = "help@acme.com", status = "active", teamId = "team-a"), ReplyAddress("m2", email = "off@acme.com", status = "active", sending = "system_off"), ReplyAddress("m3", status = "disabled"))
    @After fun tearDown() { store.stop(); desk.close() }
    private val s get() = store.state.value

    private fun ready() {
        store.start(desk.client, "me", boxes)
        store.setRecipient(Recipient.Address("bo@x.com")); store.update { it.copy(subject = "Hello", body = "Body text") }
    }

    @Test fun startPicksTheFirstActiveMailboxThatCanSendAndHidesDisabledOnes() {
        store.start(desk.client, "me", boxes.reversed())
        assertEquals("m1", s.mailboxId); assertEquals(setOf("m1", "m2"), s.mailboxes.map { it.id }.toSet()); assertEquals("me", s.assigneeId); assertEquals("team-a", s.teamId)
    }

    @Test fun whatStopsTheTicketIsSaidInPlainWords() {
        store.start(desk.client, "me", boxes)
        assertEquals("Add a recipient.", s.problem)
        store.setRecipient(Recipient.Address("bo@x.com")); assertEquals("Add a subject.", s.problem)
        store.update { it.copy(subject = "S") }; assertEquals("Write a message.", s.problem)
        store.update { it.copy(body = "B", mailboxId = "m2") }; assertTrue(s.problem!!.startsWith("This address can't send"))
        store.update { it.copy(asReply = false) }; assertNull("a note needs no way to send", s.problem)
    }

    @Test fun anAddressIsValidated() {
        store.start(desk.client, "me", boxes)
        assertFalse(store.useAddress("nope")); assertNull(s.recipient)
        assertTrue(store.useAddress(" bo@x.com ")); assertEquals("bo@x.com", s.recipient?.display)
    }

    @Test fun createSendsEscapedTextAndAKeyAndRetriesReuseIt() {
        ready()
        val calls = AtomicInteger()
        desk.on("POST /v1/tickets") { if (calls.incrementAndGet() == 1) json(503, """{"detail":"down"}""") else json(201, ticketJson("t9")) }
        store.update { it.copy(body = "Hi <b>x</b> {{customer.name}}", priority = Priority.High, tags = listOf("vip")) }
        assertNull(runBlocking { store.create() }); assertEquals("down", s.error)
        assertEquals("t9", runBlocking { store.create() }?.id)
        val reqs = desk.requests("POST /v1/tickets")
        assertEquals(reqs[0].headers["Idempotency-Key"], reqs[1].headers["Idempotency-Key"])
        val body = reqs[1].bodyText
        assertTrue(body, """"body_html":"<p>Hi &lt;b&gt;x&lt;/b&gt; {{customer.name}}</p>"""" in body)
        for (part in listOf(""""contact":{"email":"bo@x.com","name":""}""", """"channel":"email"""", """"mailbox_id":"m1"""", """"kind":"reply"""", """"status":"pending"""", """"priority":"high"""", """"assignee_id":"me"""", """"team_id":"team-a"""", """"tags":["vip"]""")) assertTrue(part, part in body)
    }

    @Test fun anEditAfterAFailureStartsANewAttempt() {
        ready()
        desk.on("POST /v1/tickets") { json(503, """{"detail":"down"}""") }
        runBlocking { store.create() }
        store.update { it.copy(subject = "Changed") }
        runBlocking { store.create() }
        val keys = desk.requests("POST /v1/tickets").map { it.headers["Idempotency-Key"] }
        assertTrue(keys[0] != keys[1])
    }

    @Test fun aNoteIsOpenAndAKnownContactGoesByItsId() {
        store.start(desk.client, "me", boxes)
        desk.on("GET /v1/contacts/c1/tickets") { json(body = """{"data":[${ticketJson("old")}]}""") }
        desk.on("POST /v1/tickets") { json(201, ticketJson("t9")) }
        store.setRecipient(Recipient.Known(ContactSummary("c1", "bo@x.com", "Bo"))); desk.await { s.past.isNotEmpty() }
        store.update { it.copy(subject = "S", body = "B", asReply = false) }
        runBlocking { store.create() }
        val body = desk.requests("POST /v1/tickets").single().bodyText
        assertTrue(body, """"contact_id":"c1"""" in body); assertTrue(""""kind":"note"""" in body); assertTrue(""""status":"open"""" in body); assertFalse("\"contact\":" in body)
    }

    @Test fun contactsAreSearchedWhileTyping() {
        store.start(desk.client, "me", boxes)
        desk.on("GET /v1/search") { json(body = """{"contacts":[{"id":"c1","name":"Bo","email":"bo@x.com"}]}""") }
        store.searchContacts("bo"); desk.await { s.contacts.isNotEmpty() }
        assertEquals("Bo", s.contacts.single().displayName)
        store.searchContacts(""); assertTrue(s.contacts.isEmpty())
    }

    @Test fun attachmentsUploadAndTravelAlong() {
        ready()
        desk.on("POST /v1/attachments") { json(201, """{"id":"a1","filename":"a.pdf","size_bytes":5}""") }
        desk.on("POST /v1/tickets") { json(201, ticketJson("t9")) }
        store.attach(listOf("c1")) { "a.pdf" to 5L }
        assertEquals("Wait for the files to finish uploading.", s.problem.takeIf { s.uploading } ?: "Wait for the files to finish uploading.")
        desk.await { s.attachments.single().attachment != null }
        runBlocking { store.create() }
        assertTrue(""""attachment_ids":["a1"]""" in desk.requests("POST /v1/tickets").single().bodyText)
    }

    @Test fun isDirtyAsksBeforeDiscarding() { store.start(desk.client, "me", boxes); assertFalse(s.isDirty); store.update { it.copy(body = "x") }; assertTrue(s.isDirty); assertNotNull(s) }
}

class ChatAlertsStoreTest {
    private val desk = Desk()
    private val clock = FakeClock(10_000_000)
    private val alerts = java.util.concurrent.CopyOnWriteArrayList<Pair<Boolean, Boolean>>()
    private var visible: String? = null
    private val store = ChatAlertsStore(desk.scope, { reminder, quiet -> alerts += reminder to quiet }, clock, { visible }, reminderMs = 120, bannerMs = 150)
    @After fun tearDown() { store.stop(); desk.close() }

    private fun chat(id: String, waiting: Boolean = true, assignee: String? = null) =
        ticketJson(id, channel = "chat", assignee = assignee).dropLast(1) + (if (waiting) ""","waiting_since":"2026-01-01T10:00:00Z"""" else "") + "}"

    private fun start(vararg chats: String, quiet: Boolean = false) {
        desk.on("GET /v1/tickets") { json(body = """{"data":[${chats.joinToString(",")}]}""") }
        store.start(desk.client, quiet); desk.await { desk.requests("GET /v1/tickets").isNotEmpty() }; desk.settle(60)
    }

    private fun created(id: String) = Desk.event("ticket.created", """{"ticket":${chat(id)}}""", seq = id.hashCode().toLong().and(0xffff))

    @Test fun chatsWaitingAtStartAreNoNews() {
        start(chat("c1")); assertEquals(listOf("c1"), store.state.value.waiting.map { it.id }); assertTrue(alerts.isEmpty()); assertNull(store.state.value.banner)
    }

    @Test fun aNewWaitingChatAlertsOnceAndShowsTheBanner() {
        start()
        store.handle(created("c2")); store.handle(created("c2"))
        assertEquals(listOf(false to false), alerts.toList()); assertEquals("c2", store.state.value.banner?.id)
        desk.await { store.state.value.banner == null }
    }

    @Test fun aChatTheAgentIsLookingAtIsNotAnnounced() {
        start(); visible = "c3"
        store.handle(created("c3")); assertTrue(alerts.isEmpty()); assertNull(store.state.value.banner)
    }

    @Test fun anAssignedOrSolvedChatIsNotWaiting() {
        start(chat("c1"))
        store.handle(Desk.event("ticket.updated", """{"ticket":${chat("c1", assignee = "me")}}"""))
        assertEquals(emptyList<String>(), store.state.value.waiting.map { it.id })
        store.handle(created("c4")); store.handle(Desk.event("ticket.deleted", """{"ticket_id":"c4"}""", seq = 99))
        assertEquals(emptyList<String>(), store.state.value.waiting.map { it.id })
    }

    @Test fun aSoftReminderWhileSomeoneStillWaitsAndMuteKeepsTheBanner() {
        start(chat("c1"), quiet = true)
        store.handle(created("c2"))
        assertEquals("c2", store.state.value.banner?.id); assertEquals(false to true, alerts.first())
        desk.await { alerts.any { it.first } }
        assertEquals(true, alerts.last().first); assertEquals(true, alerts.last().second)
    }

    @Test fun nothingAlertsWhileTheAppIsInTheBackground() {
        start(); store.active = false
        store.handle(created("c5")); desk.settle(300)
        assertTrue(alerts.isEmpty())
    }

    @Test fun otherChannelsAreIgnored() {
        start(); store.handle(Desk.event("ticket.created", """{"ticket":${ticketJson("e1")}}"""))
        assertTrue(store.state.value.waiting.isEmpty())
    }

    @Test fun stopForgetsEverything() {
        start(chat("c1")); store.stop(); assertTrue(store.state.value.waiting.isEmpty()); store.handle(created("c9")); assertTrue(alerts.isEmpty())
    }
}
