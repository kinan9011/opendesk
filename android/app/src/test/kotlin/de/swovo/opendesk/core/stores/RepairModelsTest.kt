package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.AISuggestion
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.Ref
import de.swovo.opendesk.core.model.Severity
import de.swovo.opendesk.core.model.SuggestionField
import de.swovo.opendesk.core.model.MailAttachment
import de.swovo.opendesk.core.model.ReplyAddress
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.support.LeaveFlush
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestionPatchTest {
    private fun s(f: SuggestionField, v: kotlinx.serialization.json.JsonElement) = AISuggestion(f, v, 0.9)

    @Test fun priorityIsAPriorityAndAnUnknownOneIsNothing() {
        assertEquals(Priority.High, s(SuggestionField.Priority, JsonPrimitive("high")).toPatch()!!.priority); assertNull(s(SuggestionField.Priority, JsonPrimitive("wild")).toPatch())
    }

    @Test fun severityIsAcceptedLikeAnyOtherField() {
        val sev = Severity.entries.first()
        val patch = s(SuggestionField.Severity, JsonPrimitive(sev.name.lowercase())).toPatch()
        assertEquals(Ref.Set(sev), patch!!.severity); assertNull(s(SuggestionField.Severity, JsonPrimitive("nope")).toPatch())
    }

    @Test fun labelsAcceptAnArrayAndASingleString() {
        assertEquals(listOf("a", "b"), s(SuggestionField.Labels, buildJsonArray { add(JsonPrimitive("a")); add(JsonPrimitive("b")) }).toPatch()!!.addTags)
        assertEquals(listOf("vip"), s(SuggestionField.Labels, JsonPrimitive("vip")).toPatch()!!.addTags)
        assertNull(s(SuggestionField.Labels, JsonPrimitive("")).toPatch())
    }

    @Test fun teamNeedsAPlainIdAndSpamMeansSpam() {
        assertEquals(Ref.Set("t1"), s(SuggestionField.Team, JsonPrimitive("t1")).toPatch()!!.teamId); assertNull(s(SuggestionField.Team, JsonPrimitive("../x")).toPatch())
        assertEquals(true, s(SuggestionField.Spam, JsonPrimitive(true)).toPatch()!!.spam); assertNull(s(SuggestionField.Spam, JsonNull).toPatch())
    }
}

class PersonalSenderRulesTest {
    private val desk = Desk()
    @After fun tearDown() = desk.close()
    private fun address(json: String) = ApiJson.decodeFromString(ReplyAddress.serializer(), json)

    private fun store(): TicketStore {
        desk.on("GET /v1/tickets/t1") { json(body = Desk.ticketJson("t1")) }
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[]}""") }
        desk.on("GET /v1/collab/accounts") { json(body = """[{"id":"a1","email":"me@acme.com","visibility":"private"}]""") }
        val s = TicketStore("t1", desk.client, desk.scope, { null }); kotlinx.coroutines.runBlocking { s.load(); s.loadMailAccounts(true) }; return s
    }

    @Test fun theWorkspaceSwitchTheMailboxFlagAndTheTicketKindAllHaveToAllow() {
        val s = store()
        val plain = address("""{"id":"m","email":"help@acme.com"}""")
        assertEquals(1, s.personalSenders(plain, workspaceEnabled = null, emailTicket = true).size)          // defaults: on
        assertEquals(1, s.personalSenders(plain, workspaceEnabled = true, emailTicket = true).size)
        assertEquals(0, s.personalSenders(plain, workspaceEnabled = false, emailTicket = true).size)         // the workspace turned it off
        assertEquals(0, s.personalSenders(plain, workspaceEnabled = true, emailTicket = false).size)         // not an email ticket
        val off = address("""{"id":"m","email":"help@acme.com","personal_replies":{"enabled":false}}""")
        assertEquals(0, s.personalSenders(off, workspaceEnabled = true, emailTicket = true).size)            // the mailbox turned it off
        val on = address("""{"id":"m","email":"help@acme.com","personal_replies":{"enabled":true}}""")
        assertEquals(1, s.personalSenders(on, workspaceEnabled = false, emailTicket = true).size)            // the mailbox overrides the workspace
    }
}

class DraftFilesTest {
    @Test fun twoUploadsWithTheSameNameMapToTwoDraftFiles() {
        val local = listOf(ComposeFile("l1", "a.pdf", 1, uploadId = "u1"), ComposeFile("l2", "a.pdf", 1, uploadId = "u2"), ComposeFile("l3", "b.pdf", 1, uploadId = "u3"))
        val saved = listOf(MailAttachment("s1", "a.pdf"), MailAttachment("s2", "a.pdf"), MailAttachment("s3", "b.pdf"))
        val out = MailComposeStore.adoptDraftFiles(local, saved)
        assertEquals(listOf("s1", "s2", "s3"), out.map { it.draftIndex }); assertTrue(out.all { it.uploadId == null })
    }

    @Test fun aFileThatWasNotKeptStaysAnUpload() {
        val out = MailComposeStore.adoptDraftFiles(listOf(ComposeFile("l1", "a.pdf", 1, uploadId = "u1")), emptyList())
        assertEquals("u1", out.single().uploadId)
    }
}

class LeaveFlushTest {
    @Test fun allStoresTogetherAreBoundedByOneTimeout() {
        val started = System.nanoTime(); val ran = java.util.concurrent.atomic.AtomicInteger(); val lateStart = java.util.concurrent.atomic.AtomicLong()
        LeaveFlush.run(600, List(3) { suspend { ran.incrementAndGet(); lateStart.accumulateAndGet((System.nanoTime() - started) / 1_000_000, ::maxOf); delay(5_000) } })
        assertTrue("every store starts at once, not after the one before it: ${lateStart.get()} ms", lateStart.get() < 300)
        val ms = (System.nanoTime() - started) / 1_000_000
        assertEquals("every store got to start", 3, ran.get()); assertTrue("bounded, not 3 x 600 ms: $ms ms", ms < 1_300)
    }

    @Test fun aFastStoreFinishesAndAFailingOneDoesNotStopTheOthers() {
        val done = java.util.concurrent.atomic.AtomicInteger()
        LeaveFlush.run(2_000, listOf(suspend { error("boom") }, suspend { done.incrementAndGet() }, suspend { delay(20); done.incrementAndGet() }))
        assertEquals(2, done.get())
    }
}
