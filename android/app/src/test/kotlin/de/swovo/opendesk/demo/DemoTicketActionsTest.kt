package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.Activity
import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.SideThread
import de.swovo.opendesk.core.model.SideThreadCreated
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketCounts
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.ThreadStatus
import de.swovo.opendesk.core.net.ApiJson
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The actions of the ticket pane and the inbox's bulk bar, answered as `internal/helpdesk/tickets` answers them (tickets.go delete, bulk, merge,
 * create; message_mutations.go; threads.go; drafts.go): status codes, refusals, what leaves the lists and what the events carry. Strict: every route is served.
 */
class DemoTicketActionsTest {
    private val rig = DemoRig(DemoBackend.create(strict = true))
    private fun get(path: String) = rig.raw("GET", path).use { it.body.string() }
    private fun code(r: okhttp3.Response) = r.use { it.code }
    private fun problemCode(r: okhttp3.Response) = r.use { ApiJson.parseToJsonElement(it.body.string()).jsonObject["code"]!!.jsonPrimitive.content }
    private fun list(q: String) = ApiJson.decodeFromString(Page.serializer(Ticket.serializer()), get("tickets$q")).data
    private fun ticket(id: String) = ApiJson.decodeFromString(Ticket.serializer(), get("tickets/$id"))
    private fun messages(id: String) = ApiJson.decodeFromString(Page.serializer(Message.serializer()), get("tickets/$id/messages")).data
    private fun all() = "?status=open,pending,on_hold,solved,closed&limit=100"
    private val events = mutableListOf<String>().also { l -> rig.backend.listen { _, e -> l += e.jsonObject["type"]!!.jsonPrimitive.content } }

    // Delete.
    @Test fun aDeletedTicketLeavesTheListsTheCountsAndSearchAndIsGone() {
        val before = ApiJson.decodeFromString(TicketCounts.serializer(), get("tickets/counts"))
        assertEquals(204, code(rig.raw("DELETE", "tickets/tkt-1")))
        assertFalse(list(all()).any { it.id == "tkt-1" })
        assertEquals(before.unassigned - 1, ApiJson.decodeFromString(TicketCounts.serializer(), get("tickets/counts")).unassigned)
        assertFalse(get("search?q=invoice").contains("tkt-1"))
        assertEquals(404, code(rig.raw("GET", "tickets/tkt-1")))
        assertEquals(404, code(rig.raw("GET", "tickets/tkt-1/messages")))
        assertTrue("ticket.deleted" in events)
    }

    @Test fun deletingAgainOrAnUnknownTicketIsNotFoundLikeTheServer() {
        rig.raw("DELETE", "tickets/tkt-1").close()
        assertEquals(404, code(rig.raw("DELETE", "tickets/tkt-1")))
        assertEquals(404, code(rig.raw("DELETE", "tickets/nope")))
    }

    // Bulk (ticketBulkBody{ids, query, patch, delete}).
    @Test fun bulkDeleteByIdsDeletesAndAnswersTheCount() {
        rig.raw("POST", "tickets/bulk", """{"ids":["tkt-1","tkt-4"],"delete":true}""").use {
            val b = ApiJson.parseToJsonElement(it.body.string()).jsonObject
            assertEquals(200, it.code); assertEquals("2", b["deleted"]!!.jsonPrimitive.content); assertEquals("0", b["updated"]!!.jsonPrimitive.content)
        }
        assertTrue(list(all()).none { it.id in listOf("tkt-1", "tkt-4") })
        assertEquals(2, events.count { it == "ticket.deleted" })
    }

    @Test fun bulkDeleteByQueryDeletesWhatTheListWouldShow() {
        val want = list("?status=solved,closed").size
        rig.raw("POST", "tickets/bulk", """{"query":{"status":"solved,closed"},"delete":true}""").use { assertEquals(want.toString(), ApiJson.parseToJsonElement(it.body.string()).jsonObject["deleted"]!!.jsonPrimitive.content) }
        assertEquals(0, list("?status=solved,closed").size)
        assertTrue(want > 0)
    }

    @Test fun bulkPatchByIdsStillWorksAndAnswersTheTicketsAndTheCount() {
        rig.raw("POST", "tickets/bulk", """{"ids":["tkt-1","tkt-4"],"patch":{"status":"solved"}}""").use {
            val b = ApiJson.parseToJsonElement(it.body.string()).jsonObject
            assertEquals("2", b["updated"]!!.jsonPrimitive.content); assertEquals(2, b["data"]!!.jsonArray.size)
        }
        assertEquals(TicketStatus.Solved, ticket("tkt-1").status)
    }

    @Test fun bulkPatchByQueryAnswersNoTicketsOnlyTheCount() {
        rig.raw("POST", "tickets/bulk", """{"query":{"assignee":"none","status":"open"},"patch":{"priority":"low"}}""").use {
            val b = ApiJson.parseToJsonElement(it.body.string()).jsonObject
            assertTrue(b["updated"]!!.jsonPrimitive.content.toInt() > 0); assertEquals(0, b["data"]!!.jsonArray.size)
        }
        assertTrue(list("?status=open&assignee=none").all { it.priority == Priority.Low })
    }

    @Test fun bulkNeedsExactlyOneOfPatchOrDeleteAndExactlyOneOfIdsOrQuery() {
        for (body in listOf("""{"ids":["tkt-1"]}""", """{"ids":["tkt-1"],"patch":{"status":"solved"},"delete":true}""", """{"patch":{"status":"solved"}}""", """{"ids":["tkt-1"],"query":{"status":"open"},"delete":true}""", """{"delete":true}""")) {
            rig.raw("POST", "tickets/bulk", body).use { assertEquals(body, 422, it.code) }
        }
        assertEquals("nothing changed", TicketStatus.Open, ticket("tkt-1").status)
        assertTrue(list(all()).any { it.id == "tkt-1" })
    }

    @Test fun bulkIsAllOrNothingAnUnknownIdChangesNone() {
        rig.raw("POST", "tickets/bulk", """{"ids":["tkt-1","nope"],"delete":true}""").use { assertEquals(404, it.code) }
        assertTrue(list(all()).any { it.id == "tkt-1" })
        rig.raw("POST", "tickets/bulk", """{"ids":["tkt-1","nope"],"patch":{"status":"solved"}}""").use { assertEquals(404, it.code) }
        assertEquals(TicketStatus.Open, ticket("tkt-1").status)
    }

    @Test fun bulkRefusesAContactChangeAndMoreThanAHundredIds() {
        assertEquals(422, code(rig.raw("POST", "tickets/bulk", """{"ids":["tkt-1"],"patch":{"contact_id":"con-2"}}""")))
        val many = (1..101).joinToString(",") { "\"tkt-1\"" }
        assertEquals(422, code(rig.raw("POST", "tickets/bulk", """{"ids":[$many],"delete":true}""")))
    }

    // Merge.
    @Test fun aMergeMovesTheMessagesAndTagsClosesTheSourceAndHidesItFromTheLists() {
        val srcCount = messages("tkt-2").size; val dstCount = messages("tkt-3").size
        rig.raw("POST", "tickets/tkt-2/merge", """{"into_id":"tkt-3"}""").use { assertEquals(200, it.code); assertEquals("tkt-3", ApiJson.decodeFromString(Ticket.serializer(), it.body.string()).id) }
        assertEquals(srcCount + dstCount, messages("tkt-3").size)
        assertEquals(0, messages("tkt-2").size)
        assertEquals(TicketStatus.Closed, ticket("tkt-2").status)
        assertEquals(0, ticket("tkt-2").messageCount)
        assertEquals(srcCount + dstCount, ticket("tkt-3").messageCount)
        assertTrue(ticket("tkt-3").tags.any { it.id == "tag-bug" } && ticket("tkt-3").tags.any { it.id == "tag-setup" })
        assertFalse(list(all()).any { it.id == "tkt-2" })
        assertTrue(events.count { it == "ticket.updated" } >= 2)
        val acts = ApiJson.decodeFromString(Page.serializer(Activity.serializer()), get("tickets/tkt-3/activities")).data
        assertTrue(acts.any { it.type == "merged" })
    }

    @Test fun aMergeIsRefusedLikeTheServerForItselfAnUnknownTargetAndASourceAlreadyMerged() {
        rig.raw("POST", "tickets/tkt-2/merge", """{"into_id":"tkt-2"}""").use { assertEquals(422, it.code) }
        rig.raw("POST", "tickets/tkt-2/merge", """{"into_id":"nope"}""").use { assertEquals(422, it.code) }
        assertEquals(404, code(rig.raw("POST", "tickets/nope/merge", """{"into_id":"tkt-3"}""")))
        rig.raw("POST", "tickets/tkt-2/merge", """{"into_id":"tkt-3"}""").close()
        rig.raw("POST", "tickets/tkt-2/merge", """{"into_id":"tkt-4"}""").use { assertEquals(409, it.code) }
        rig.raw("POST", "tickets/tkt-4/merge", """{"into_id":"tkt-2"}""").use { assertEquals("a target that was merged stands for the ticket it went into", 200, it.code); assertEquals("tkt-3", ApiJson.decodeFromString(Ticket.serializer(), it.body.string()).id) }
    }

    // Notes.
    private fun addNote(id: String, text: String = "<p>Internal</p>") = rig.raw("POST", "tickets/$id/messages", """{"kind":"note","body_html":"$text"}""").use { ApiJson.decodeFromString(Message.serializer(), it.body.string()) }

    @Test fun anOwnNoteIsEditedAndTheEditIsStamped() {
        val n = addNote("tkt-2")
        rig.raw("PATCH", "tickets/tkt-2/messages/${n.id}", """{"body_html":"<p>Changed</p>"}""").use {
            val m = ApiJson.decodeFromString(Message.serializer(), it.body.string())
            assertEquals("Changed", m.bodyText); assertNotNull(m.editedAt)
        }
        assertEquals("Changed", messages("tkt-2").first { it.id == n.id }.bodyText)
        assertTrue("message.updated" in events)
    }

    @Test fun onlyAnOwnNoteCanBeEditedAReplyAnEmptyNoteAndAnUnknownOneAreRefused() {
        val n = addNote("tkt-2")
        assertEquals(422, code(rig.raw("PATCH", "tickets/tkt-2/messages/msg-2-1", """{"body_html":"<p>x</p>"}""")))
        assertEquals(422, code(rig.raw("PATCH", "tickets/tkt-2/messages/${n.id}", """{"body_html":"<p> </p>"}""")))
        assertEquals(404, code(rig.raw("PATCH", "tickets/tkt-2/messages/nope", """{"body_html":"<p>x</p>"}""")))
        assertEquals("a message of another ticket is not found here", 404, code(rig.raw("PATCH", "tickets/tkt-3/messages/${n.id}", """{"body_html":"<p>x</p>"}""")))
        // A teammate's note (seeded on tkt-1) is theirs, not the demo member's.
        assertEquals(403, code(rig.raw("PATCH", "tickets/tkt-1/messages/msg-1-note", """{"body_html":"<p>mine now</p>"}""")))
        assertEquals(403, code(rig.raw("DELETE", "tickets/tkt-1/messages/msg-1-note")))
        assertFalse(messages("tkt-1").first { it.id == "msg-1-note" }.isHidden)
    }

    @Test fun aDeletedNoteBecomesAHiddenMarkerAndDeletingTwiceIsFine() {
        val n = addNote("tkt-2")
        assertEquals(204, code(rig.raw("DELETE", "tickets/tkt-2/messages/${n.id}")))
        assertTrue(messages("tkt-2").first { it.id == n.id }.isHidden)
        assertEquals("what is left of a deleted note has no words", "" to "", messages("tkt-2").first { it.id == n.id }.let { it.bodyHtml to it.bodyText })
        assertEquals(204, code(rig.raw("DELETE", "tickets/tkt-2/messages/${n.id}")))
        assertEquals(404, code(rig.raw("PATCH", "tickets/tkt-2/messages/${n.id}", """{"body_html":"<p>x</p>"}""")))
        assertTrue(ApiJson.decodeFromString(Page.serializer(Activity.serializer()), get("tickets/tkt-2/activities")).data.any { it.type == "note_deleted" })
    }

    @Test fun anAgentMayNotDeleteAReplyOrAMessageOfAnotherAuthor() {
        assertEquals(403, code(rig.raw("DELETE", "tickets/tkt-2/messages/msg-2-2")))
        assertEquals(403, code(rig.raw("DELETE", "tickets/tkt-2/messages/msg-2-1")))
        assertFalse(messages("tkt-2").first { it.id == "msg-2-2" }.isHidden)
    }

    // Retract (a chat reply becomes a note; email is delivered and cannot be taken back).
    @Test fun aChatReplyCanBeTakenBackAndAnEmailReplyCannot() {
        assertEquals(Channel.Chat, ticket("tkt-2").channel)
        rig.raw("POST", "tickets/tkt-2/messages/msg-2-2/retract").use { assertEquals(MessageKind.Note, ApiJson.decodeFromString(Message.serializer(), it.body.string()).kind) }
        assertEquals(422, code(rig.raw("POST", "tickets/tkt-2/messages/msg-2-1/retract")))
        assertEquals(422, code(rig.raw("POST", "tickets/tkt-3/messages/msg-3-2/retract")))
        rig.raw("POST", "tickets/tkt-3/messages/msg-3-2/retract").use { assertTrue("the refusal names the channel, as the server does", it.body.string().contains("only a chat reply can be taken back")) }
        assertEquals(1, ticket("tkt-2").messageCount)
    }

    // Side conversations.
    private fun startThread(id: String, body: String) = rig.raw("POST", "tickets/$id/threads", body)

    @Test fun aSideConversationIsStartedWithItsFirstNoteAndListedOnTheTicket() {
        val made = startThread("tkt-2", """{"to":["vendor@supplier.example"],"subject":"Question about a charge","body_html":"<p>Hello</p>","include_history":false}""").use { assertEquals(201, it.code); ApiJson.decodeFromString(SideThreadCreated.serializer(), it.body.string()) }
        assertEquals(ThreadStatus.Open, made.thread.status); assertEquals(listOf("vendor@supplier.example"), made.thread.to)
        assertEquals(MessageKind.Note, made.message!!.kind); assertEquals(made.thread.id, made.message!!.threadId)
        assertEquals(listOf(made.thread.id), ApiJson.decodeFromString(Page.serializer(SideThread.serializer()), get("tickets/tkt-2/threads")).data.map { it.id })
        assertTrue(messages("tkt-2").any { it.threadId == made.thread.id })
        assertTrue("thread.created" in events)
    }

    @Test fun aSideConversationNeedsASubjectARecipientAndWellFormedAddresses() {
        assertEquals(422, code(startThread("tkt-2", """{"to":["a@b.example"],"subject":" ","body_html":"<p>x</p>"}""")))
        assertEquals(422, code(startThread("tkt-2", """{"to":[],"subject":"S","body_html":"<p>x</p>"}""")))
        assertEquals(422, code(startThread("tkt-2", """{"to":["not an address"],"subject":"S","body_html":"<p>x</p>"}""")))
        assertEquals(422, code(startThread("tkt-2", """{"to":["a@b.example"],"cc":["bad"],"subject":"S","body_html":"<p>x</p>"}""")))
        assertEquals(404, code(startThread("nope", """{"to":["a@b.example"],"subject":"S","body_html":"<p>x</p>"}""")))
        assertEquals(0, ApiJson.decodeFromString(Page.serializer(SideThread.serializer()), get("tickets/tkt-2/threads")).data.size)
    }

    @Test fun aReplyInAThreadAddsANoteReopensAClosedThreadAndTheThreadCanBeClosed() {
        val t = startThread("tkt-2", """{"to":["vendor@supplier.example"],"subject":"S","body_html":"<p>x</p>"}""").use { ApiJson.decodeFromString(SideThreadCreated.serializer(), it.body.string()).thread }
        rig.raw("PATCH", "tickets/tkt-2/threads/${t.id}", """{"status":"closed"}""").use { assertEquals(ThreadStatus.Closed, ApiJson.decodeFromString(SideThread.serializer(), it.body.string()).status) }
        rig.raw("POST", "tickets/tkt-2/threads/${t.id}/messages", """{"body_html":"<p>again</p>"}""").use { assertEquals(201, it.code) }
        val now = ApiJson.decodeFromString(Page.serializer(SideThread.serializer()), get("tickets/tkt-2/threads")).data.single()
        assertEquals(ThreadStatus.Open, now.status); assertEquals(2, now.messageCount)
        assertEquals(422, code(rig.raw("POST", "tickets/tkt-2/threads/${t.id}/messages", """{"body_html":" "}""")))
        assertEquals(404, code(rig.raw("PATCH", "tickets/tkt-2/threads/nope", """{"status":"closed"}""")))
        assertEquals(404, code(rig.raw("POST", "tickets/tkt-2/threads/nope/messages", """{"body_html":"<p>x</p>"}""")))
        assertEquals(422, code(rig.raw("PATCH", "tickets/tkt-2/threads/${t.id}", """{"status":"half"}""")))
    }

    @Test fun aThreadsMessagesCannotBeDeletedOrEdited() {
        val made = startThread("tkt-2", """{"to":["vendor@supplier.example"],"subject":"S","body_html":"<p>x</p>"}""").use { ApiJson.decodeFromString(SideThreadCreated.serializer(), it.body.string()) }
        assertEquals(422, code(rig.raw("DELETE", "tickets/tkt-2/messages/${made.message!!.id}")))
        assertEquals(422, code(rig.raw("PATCH", "tickets/tkt-2/messages/${made.message!!.id}", """{"body_html":"<p>y</p>"}""")))
    }

    // Shared draft, preview, original.
    @Test fun theSharedDraftIsStagedReadAndDiscardedAndAnEmptyOneIsRefused() {
        assertEquals("""{"draft":null}""", get("tickets/tkt-2/draft"))
        rig.raw("PUT", "tickets/tkt-2/draft", """{"body_html":"<p>Suggested answer</p>"}""").use { assertEquals(200, it.code); assertTrue(it.body.string().contains("Suggested answer")) }
        assertTrue(get("tickets/tkt-2/draft").contains("Suggested answer"))
        assertEquals(422, code(rig.raw("PUT", "tickets/tkt-2/draft", """{"body_html":"<p> </p>"}""")))
        assertEquals(204, code(rig.raw("DELETE", "tickets/tkt-2/draft")))
        assertEquals(204, code(rig.raw("DELETE", "tickets/tkt-2/draft")))
        assertEquals("""{"draft":null}""", get("tickets/tkt-2/draft"))
        assertEquals(404, code(rig.raw("PUT", "tickets/nope/draft", """{"body_html":"<p>x</p>"}""")))
    }

    @Test fun aReplyGoingOutClearsTheSharedDraft() {
        rig.raw("PUT", "tickets/tkt-2/draft", """{"body_html":"<p>Suggested</p>"}""").close()
        rig.raw("POST", "tickets/tkt-2/messages", """{"kind":"reply","body_html":"<p>Sent</p>"}""").close()
        assertEquals("""{"draft":null}""", get("tickets/tkt-2/draft"))
    }

    @Test fun thePreviewAnswersTheTextAndNoProblemsAndTheOriginalAnswersFullHtml() {
        rig.raw("POST", "templates/preview", """{"kind":"reply","body_html":"<p>Hi there</p>","ticket_id":"tkt-2","mailbox_id":"mbx-help"}""").use { assertTrue(it.body.string().contains("Hi there")) }
        assertEquals(404, code(rig.raw("POST", "templates/preview", """{"kind":"reply","body_html":"<p>x</p>","ticket_id":"nope"}""")))
        rig.raw("GET", "messages/msg-2-1/original").use { assertTrue(it.body.string().contains("full_html")) }
        assertEquals(404, code(rig.raw("GET", "messages/nope/original")))
    }

    // Create defaults (createTicket in tickets.go).
    private fun create(body: String) = rig.raw("POST", "tickets", body)
    private fun made(body: String) = create(body).use { ApiJson.decodeFromString(Ticket.serializer(), it.body.string()) }

    @Test fun anOnHoldStatusIsKeptAndAMissingOneIsOpen() {
        assertEquals(TicketStatus.OnHold, made("""{"subject":"S","contact_id":"con-1","status":"on_hold"}""").status)
        assertEquals(TicketStatus.Open, made("""{"subject":"S","contact_id":"con-1"}""").status)
        assertEquals(422, code(create("""{"subject":"S","contact_id":"con-1","status":"half"}""")))
    }

    @Test fun theChannelIsEmailOnlyWithAMailboxElseApiAndAnEmailTicketNeedsItsMailbox() {
        assertEquals(Channel.Api, made("""{"subject":"S","contact_id":"con-1"}""").channel)
        assertNull(made("""{"subject":"S","contact_id":"con-1"}""").mailboxId)
        val e = made("""{"subject":"S","contact_id":"con-1","mailbox_id":"mbx-help"}""")
        assertEquals(Channel.Email, e.channel); assertEquals("mbx-help", e.mailboxId)
        assertEquals(422, code(create("""{"subject":"S","contact_id":"con-1","channel":"email"}""")))
        assertEquals(422, code(create("""{"subject":"S","contact_id":"con-1","mailbox_id":"nope"}""")))
        assertEquals(422, code(create("""{"subject":"S","contact_id":"con-1","channel":"sms"}""")))
    }

    @Test fun anInboundMessageIsStoredAsTheContactsOwnWordsAndNeedsAContactAndAReply() {
        val t = made("""{"subject":"S","contact_id":"con-1","mailbox_id":"mbx-help","direction":"inbound","body_html":"<p>Hello from the customer</p>"}""")
        val m = messages(t.id).single()
        assertEquals("inbound", m.direction); assertEquals("contact", m.author.type); assertEquals("con-1", m.author.contact?.id)
        assertEquals(422, code(create("""{"subject":"S","contact_id":"con-1","direction":"inbound","kind":"note"}""")))
        assertEquals(422, code(create("""{"subject":"S","direction":"inbound"}""")))
        assertEquals(422, code(create("""{"subject":"S","contact_id":"con-1","direction":"inbound","cc":["a@b.example"]}""")))
        assertEquals("outbound", messages(made("""{"subject":"S","contact_id":"con-1","body_html":"<p>x</p>"}""").id).single().direction)
    }

    @Test fun aTicketWithNoBodyHasNoMessageAndTheSubjectIsRequiredUpTo500Characters() {
        assertEquals(0, messages(made("""{"subject":"No body","contact_id":"con-1"}""").id).size)
        assertEquals(422, code(create("""{"subject":"${"x".repeat(501)}","contact_id":"con-1"}""")))
        assertEquals(422, code(create("""{"subject":"S","contact_id":"con-1","priority":"huge"}""")))
    }

    // Patch, the way ticketPatchBody{tags, add_tags, remove_tags, spam} reads in tickets.go: labels by name, in that order.
    @Test fun labelsAreChangedByNameAddedRemovedOrReplacedAndAMissingOneIsCreated() {
        assertEquals(listOf("tag-bug"), ticket("tkt-2").tags.map { it.id })
        rig.raw("PATCH", "tickets/tkt-2", """{"add_tags":["Billing"]}""").use { assertEquals(200, it.code) }
        assertEquals(setOf("tag-bug", "tag-billing"), ticket("tkt-2").tags.map { it.id }.toSet())
        rig.raw("PATCH", "tickets/tkt-2", """{"remove_tags":["bug"]}""").use { assertEquals(200, it.code) }
        assertEquals(listOf("tag-billing"), ticket("tkt-2").tags.map { it.id })
        rig.raw("PATCH", "tickets/tkt-2", """{"add_tags":["Brand new"]}""").use { assertEquals(200, it.code) }
        assertEquals(setOf("Billing", "Brand new"), ticket("tkt-2").tags.map { it.name }.toSet())
        rig.raw("PATCH", "tickets/tkt-2", """{"tags":["Onboarding"]}""").use { assertEquals(200, it.code) }
        assertEquals(listOf("tag-setup"), ticket("tkt-2").tags.map { it.id })
        rig.raw("PATCH", "tickets/tkt-2", """{"tags":[]}""").use { assertEquals(200, it.code) }
        assertEquals(emptyList<String>(), ticket("tkt-2").tags.map { it.id })
    }

    @Test fun aBulkSpamMarksTheTicketsAndTheyLeaveTheOpenList() {
        rig.raw("POST", "tickets/bulk", """{"ids":["tkt-3"],"patch":{"spam":true}}""").use { assertEquals(200, it.code) }
        assertTrue(ticket("tkt-3").spam)
        assertFalse(list("?status=open,pending,on_hold").any { it.id == "tkt-3" })
        rig.raw("POST", "tickets/bulk", """{"ids":["tkt-3"],"patch":{"add_tags":["Billing"]}}""").use { assertEquals(200, it.code) }
        assertTrue(ticket("tkt-3").tags.any { it.id == "tag-billing" })
    }

    // The list query (ticketListQuery, applyFilters, mergeFilters in internal/helpdesk/tickets).
    private fun ids(q: String) = list(q).map { it.id }.toSet()
    private val everything get() = list(all())
    private fun waiting(t: Ticket) = !t.spam

    @Test fun aSavedViewListsOnlyItsOwnTicketsAndItsCountIsWhatTheListShows() {
        val urgent = everything.filter { !it.spam && (it.priority == Priority.Urgent || it.priority == Priority.High) }.map { it.id }.toSet()
        assertTrue("the seed has urgent and high tickets and others", urgent.isNotEmpty() && urgent.size < everything.count { !it.spam })
        assertEquals(urgent, ids("?view_id=view-urgent&limit=100"))
        assertEquals("the count is the list", urgent.size, ApiJson.decodeFromString(TicketCounts.serializer(), get("tickets/counts")).views.getValue("view-urgent"))
        val waitingOnUs = everything.filter { !it.spam && it.status == TicketStatus.Open && it.assignee?.id == DemoSeed.USER_ID }.map { it.id }.toSet()
        assertEquals(waitingOnUs, ids("?view_id=view-waiting&limit=100"))
        assertEquals(waitingOnUs.size, ApiJson.decodeFromString(TicketCounts.serializer(), get("tickets/counts")).views.getValue("view-waiting"))
    }

    @Test fun anExplicitFilterOverridesTheViewsAndAnUnknownViewIsRefused() {
        assertEquals(everything.filter { !it.spam && it.priority == Priority.Low }.map { it.id }.toSet(), ids("?view_id=view-urgent&priority=low&limit=100"))
        assertEquals(422, code(rig.raw("GET", "tickets?view_id=nope")))
    }

    @Test fun everyNegatedFilterAndUntaggedAndSeverityKeepsWhatGoKeeps() {
        val all = everything.filter { !it.spam }
        assertEquals(all.filter { it.teamId != "team-support" }.map { it.id }.toSet(), ids("?team_not=team-support&limit=100"))
        assertEquals("a ticket with no team is in none of the listed teams", all.filter { it.teamId != null }.map { it.id }.toSet(), ids("?team_not=none&limit=100"))
        assertEquals(all.filter { it.mailboxId != "mbx-help" }.map { it.id }.toSet(), ids("?mailbox_not=mbx-help&limit=100"))
        assertEquals(all.filter { t -> t.tags.none { it.name.equals("bug", true) } }.map { it.id }.toSet(), ids("?tag_not=bug&limit=100"))
        assertEquals("a label is named, any case", all.filter { t -> t.tags.any { it.name.equals("bug", true) } }.map { it.id }.toSet(), ids("?tag=BUG&limit=100"))
        assertEquals(all.filter { it.tags.isEmpty() }.map { it.id }.toSet(), ids("?untagged=true&limit=100"))
        assertEquals(all.filter { it.channel == Channel.Email }.map { it.id }.toSet(), ids("?channel_not=chat,api&limit=100"))
        assertEquals(all.filter { it.contact?.id != "con-2" }.map { it.id }.toSet(), ids("?contact_not=con-2&limit=100"))
        val orchard = all.filter { it.contact?.email?.endsWith("@orchard.example") == true }.map { it.id }.toSet()
        assertTrue("the seed has tickets of that company and of others", orchard.isNotEmpty() && orchard.size < all.size)
        assertEquals(all.map { it.id }.toSet() - orchard, ids("?company_not=co-1&limit=100"))
        assertEquals("sev1 matches no seeded ticket and none matches all of them", emptySet<String>(), ids("?severity=sev1&limit=100"))
        assertEquals(all.map { it.id }.toSet(), ids("?severity=none&limit=100"))
        assertEquals(422, code(rig.raw("GET", "tickets?status=half")))
        assertEquals(422, code(rig.raw("GET", "tickets?channel_not=smoke")))
        assertEquals(422, code(rig.raw("GET", "tickets?spam=maybe")))
    }

    @Test fun mineAndNoneAreTeamsTheWayGoReadsThem() {
        val all = everything.filter { !it.spam }
        assertEquals(all.filter { it.teamId == null }.map { it.id }.toSet(), ids("?team_id=none&limit=100"))
        assertEquals(all.filter { it.teamId == "team-support" || it.teamId == null }.map { it.id }.toSet(), ids("?team_id=none,team-support&limit=100"))
        assertEquals(all.filter { it.teamId == "team-support" }.map { it.id }.toSet(), ids("?team_id=mine&limit=100"))
    }

    @Test fun selectAllMatchingInAViewDeletesOnlyThatViewsTickets() {
        val urgent = everything.filter { !it.spam && (it.priority == Priority.Urgent || it.priority == Priority.High) }.map { it.id }.toSet()
        val others = everything.map { it.id }.toSet() - urgent
        assertTrue(urgent.isNotEmpty() && others.isNotEmpty())
        rig.raw("POST", "tickets/bulk", """{"query":{"view_id":"view-urgent"},"delete":true}""").use { assertEquals(200, it.code); assertTrue(it.body.string().contains("\"deleted\":${urgent.size}")) }
        assertEquals(emptySet<String>(), ids("?view_id=view-urgent&limit=100"))
        assertEquals("the other tickets are all still there", others, everything.map { it.id }.toSet())
    }

    @Test fun aBulkQueryRefusesAKeyTheServerDoesNotKnowAndMatchesByTheListsRules() {
        assertEquals(422, code(rig.raw("POST", "tickets/bulk", """{"query":{"bogus":"x"},"delete":true}""")))
        assertEquals(422, code(rig.raw("POST", "tickets/bulk", """{"query":{"status":["half"]},"delete":true}""")))
        val untagged = ids("?untagged=true&limit=100")
        rig.raw("POST", "tickets/bulk", """{"query":{"untagged":true,"channel_not":["chat"]},"patch":{"priority":"low"}}""").use { assertEquals(200, it.code) }
        assertTrue(untagged.isNotEmpty())
        for (t in everything.filter { it.id in untagged && it.channel != Channel.Chat }) assertEquals(Priority.Low, t.priority)
        val chosen = everything.filter { it.id in untagged && it.channel != Channel.Chat }.map { it.id }.toSet()
        assertTrue(chosen.isNotEmpty())
        assertEquals("only the tickets the query matches were changed", chosen, everything.filter { it.priority == Priority.Low && it.id in chosen }.map { it.id }.toSet())
    }

    // A patch with a word the server does not know is refused whole (N1).
    @Test fun anUnknownStatusOrPriorityInAPatchIsRefusedLikeOnCreateAndNothingIsChanged() {
        val before = ticket("tkt-2")
        assertEquals(422, code(rig.raw("PATCH", "tickets/tkt-2", """{"status":"half"}""")))
        assertEquals(422, code(rig.raw("PATCH", "tickets/tkt-2", """{"priority":"critical"}""")))
        assertEquals(422, code(rig.raw("PATCH", "tickets/tkt-2", """{"priority":"high","status":"half"}""")))
        assertEquals(before.priority, ticket("tkt-2").priority)
        assertEquals(422, code(rig.raw("POST", "tickets/bulk", """{"ids":["tkt-2","tkt-3"],"patch":{"status":"half"}}""")))
        assertEquals("a refused bulk patch changes none of its tickets", before.status, ticket("tkt-2").status)
        rig.raw("PATCH", "tickets/tkt-3", """{"status":"on_hold"}""").use { assertEquals(200, it.code) }
        assertEquals(TicketStatus.OnHold, ticket("tkt-3").status)
    }
}
