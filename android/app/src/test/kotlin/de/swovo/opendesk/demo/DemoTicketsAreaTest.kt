package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketCounts
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.net.ApiJson
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tickets of the demo behave like the server's: folders, counts, writes, defaults, replay. Every route is served (strict). */
class DemoTicketsAreaTest {
    private val rig = DemoRig(DemoBackend.create(strict = true))
    private fun get(path: String) = rig.raw("GET", path).use { it.body.string() }
    private fun tickets(query: String): List<Ticket> = ApiJson.decodeFromString(Page.serializer(Ticket.serializer()), get("tickets$query")).data
    private fun counts(): TicketCounts = ApiJson.decodeFromString(TicketCounts.serializer(), get("tickets/counts"))
    private fun ticket(id: String): Ticket = ApiJson.decodeFromString(Ticket.serializer(), get("tickets/$id"))

    @Test fun theFoldersAreTheServersAndSpamIsNeverInThem() {
        assertTrue(tickets("?status=open,pending,on_hold&assignee=none").all { it.assignee == null && it.status != TicketStatus.Solved })
        assertTrue(tickets("?status=open,pending,on_hold&assignee=me").all { it.assignee?.id == DemoSeed.USER_ID })
        assertTrue(tickets("?status=solved,closed").all { it.status == TicketStatus.Solved || it.status == TicketStatus.Closed })
        assertEquals(listOf("You won a prize, click here"), tickets("?spam=true").map { it.subject })
        assertTrue(tickets("?status=open").none { it.spam })
    }

    @Test fun theCountsAreWhatTheListsHold() {
        val c = counts()
        assertEquals(tickets("?status=open,pending,on_hold&assignee=none").size, c.unassigned)
        assertEquals(tickets("?status=open,pending,on_hold&assignee=me").size, c.mine)
        assertEquals(tickets("?status=open").size, c.open)
        assertEquals(1, c.spam)
    }

    @Test fun aStatusChangeMovesTheTicketBetweenFoldersAndTheCountsFollow() {
        val before = counts()
        rig.raw("PATCH", "tickets/tkt-1", """{"status":"solved"}""").use { assertEquals(200, it.code) }
        assertEquals(TicketStatus.Solved, ticket("tkt-1").status)
        assertTrue(tickets("?status=solved,closed").any { it.id == "tkt-1" })
        assertEquals(before.open - 1, counts().open)
        assertEquals(before.unassigned - 1, counts().unassigned)
    }

    @Test fun anAssignmentAndAPriorityAreKeptAndAnUnknownTicketIs404() {
        rig.raw("PATCH", "tickets/tkt-1", """{"assignee_id":"${DemoSeed.USER_ID}","priority":"urgent"}""").close()
        val t = ticket("tkt-1")
        assertEquals(DemoSeed.USER_ID, t.assignee?.id)
        assertEquals(Priority.Urgent, t.priority)
        rig.raw("PATCH", "tickets/nope", """{"status":"solved"}""").use { assertEquals(404, it.code) }
    }

    @Test fun aReplyAndANoteAreKeptAsWhatTheyAreAndTheTicketLearnsOfThem() {
        rig.raw("POST", "tickets/tkt-4/messages", """{"kind":"note","body_html":"<p>Internal: ask finance.</p>"}""").use { assertEquals(201, it.code) }
        rig.raw("POST", "tickets/tkt-4/messages", """{"kind":"reply","body_html":"<p>Yes, here it is.</p>"}""").use { assertEquals(201, it.code) }
        val thread = ApiJson.decodeFromString(Page.serializer(Message.serializer()), get("tickets/tkt-4/messages")).data
        assertEquals(listOf(MessageKind.Reply, MessageKind.Note, MessageKind.Reply), thread.map { it.kind })
        assertEquals(3, ticket("tkt-4").messageCount)
        assertEquals("Yes, here it is.", ticket("tkt-4").lastMessagePreview)
    }

    @Test fun anEmptyMessageIsRefusedWithACode() {
        rig.raw("POST", "tickets/tkt-4/messages", """{"kind":"reply","body_html":"  "}""").use {
            assertEquals(422, it.code)
            assertEquals("validation_failed", ApiJson.parseToJsonElement(it.body.string()).jsonObject["code"]!!.jsonPrimitive.content)
        }
    }

    @Test fun aKeyedReplyIsSentOnceWhateverTheRetries() {
        repeat(3) { rig.raw("POST", "tickets/tkt-4/messages", """{"kind":"reply","body_html":"<p>Once.</p>"}""", key = "reply-1").close() }
        assertEquals(2, ApiJson.decodeFromString(Page.serializer(Message.serializer()), get("tickets/tkt-4/messages")).data.size)
    }

    @Test fun aNewTicketTakesTheServersDefaultsAndNeedsASubjectAndAKnownContactWhenOneIsNamed() {
        val created = rig.raw("POST", "tickets", """{"subject":"Hello","contact_id":"con-1","body_html":"<p>Hi</p>"}""").use { ApiJson.decodeFromString(Ticket.serializer(), it.body.string()) }
        assertEquals(TicketStatus.Open, created.status)
        assertEquals(Priority.Normal, created.priority)
        assertNull(created.assignee)
        assertTrue(created.number > 1212)
        rig.raw("POST", "tickets", """{"subject":" ","contact_id":"con-1"}""").use { assertEquals(422, it.code) }
        // createTicket (tickets.go) takes no contact at all: the ticket is an API ticket with nobody on it; a named one must exist.
        rig.raw("POST", "tickets", """{"subject":"x"}""").use { assertEquals(201, it.code) }
        rig.raw("POST", "tickets", """{"subject":"x","contact_id":"con-999"}""").use { assertEquals(422, it.code) }
    }

    @Test fun aTypedAddressMakesANewContactOnTheTicket() {
        val created = rig.raw("POST", "tickets", """{"subject":"Hi","contact":{"email":"new.person@somewhere.example","name":""},"body_html":"<p>x</p>"}""").use { ApiJson.decodeFromString(Ticket.serializer(), it.body.string()) }
        assertEquals("new.person@somewhere.example", created.contact?.email)
    }

    @Test fun searchFindsBySubjectAndPersonAndNothingForNothing() {
        assertTrue(get("search?q=invoice").contains("Invoice shows the wrong company name"))
        assertTrue(get("search?q=Ferreira").contains("ana.ferreira@orchard.example"))
        assertFalse(get("search?q=zzzzqqqq").contains("tkt-"))
    }

    @Test fun pagesAreBoundedAndCursorsWalkEveryTicketOnce() {
        val first = ApiJson.decodeFromString(Page.serializer(Ticket.serializer()), get("tickets?status=open,pending,on_hold,solved,closed&limit=5"))
        assertEquals(5, first.data.size)
        val second = ApiJson.decodeFromString(Page.serializer(Ticket.serializer()), get("tickets?status=open,pending,on_hold,solved,closed&limit=5&cursor=${first.nextCursor}"))
        assertTrue(second.data.none { s -> first.data.any { it.id == s.id } })
        assertTrue(tickets("?limit=1000").size <= 100)
    }
}
