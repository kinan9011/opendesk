package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.net.ApiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyDraftTest {
    private val scheduled = """{"draft":{"ticket_id":"t1","body_html":"<p>Hi</p>","attachments":[{"id":"a1","filename":"f.pdf"}],"updated_at":"2026-12-05T10:00:00Z",
        "to":["bo@x.com"],"cc":["c@x.com"],"bcc":[],"mailbox_id":"m1","from_account":null,
        "schedule":{"send_at":"2026-12-06T09:00:00Z","cc":["c@x.com"],"bcc":[],"status":"pending","mailbox_id":"m1"},"send_error":""}}"""

    @Test fun aScheduledDraftDecodesWithItsTimeAndRecipients() {
        val d = ApiJson.decodeFromString(ReplyDraftEnvelope.serializer(), scheduled).draft!!
        assertEquals("t1", d.ticketId); assertEquals("<p>Hi</p>", d.bodyHtml); assertEquals(listOf("a1"), d.attachments.map { it.id })
        assertEquals(listOf("bo@x.com"), d.to); assertEquals(listOf("c@x.com"), d.cc); assertEquals("m1", d.mailboxId)
        assertEquals("2026-12-06T09:00:00Z", d.schedule?.sendAt); assertEquals("pending", d.schedule?.status)
        assertTrue(d.scheduled); assertNull(d.error)
    }

    @Test fun aNullDraftAndAPlainDraftAreNotScheduled() {
        assertNull(ApiJson.decodeFromString(ReplyDraftEnvelope.serializer(), """{"draft":null}""").draft)
        val plain = ApiJson.decodeFromString(ReplyDraftEnvelope.serializer(), """{"draft":{"ticket_id":"t1","body_html":"<p>x</p>","schedule":null,"send_error":""}}""").draft!!
        assertFalse(plain.scheduled); assertNull(plain.error)
    }

    @Test fun aKeptDraftCarriesItsFailureInPlainWords() {
        val d = ApiJson.decodeFromString(ReplyDraftEnvelope.serializer(), """{"draft":{"ticket_id":"t1","body_html":"<p>x</p>","send_error":"cannot_send_from"}}""").draft!!
        assertFalse(d.scheduled); assertEquals(ScheduleError.words("cannot_send_from"), d.error)
    }

    @Test fun everySendErrorTheServerNamesHasItsOwnPlainSentence() {
        val codes = listOf("merged", "not_visible", "cannot_send_from", "member_gone", "refused", "failed")
        val words = codes.map { ScheduleError.words(it) }
        for (w in words) { assertNotNull(w); assertFalse(w!!.contains('_')); assertFalse(w.contains('\u2014')); assertTrue(w.endsWith(".")) }
        assertEquals("every code reads differently", codes.size, words.toSet().size)
        assertTrue(words[0]!!.contains("merged")); assertTrue(words[1]!!.contains("see")); assertTrue(words[2]!!.contains("address"))
        assertTrue(words[3]!!.contains("reply on this ticket")); assertTrue(words[4]!!.contains("Check it")); assertTrue(words[5]!!.contains("could not be sent"))
    }

    @Test fun noErrorHasNoWordsAndAnUnknownCodeIsStillSaid() {
        assertNull(ScheduleError.words(""))
        val other = ScheduleError.words("something_new")
        assertNotNull(other); assertFalse(other!!.contains("something_new"))
    }

    @Test fun mergedTicketRefusalOnSchedulingHasItsWords() {
        assertTrue(ScheduleError.refusal("ticket_merged")!!.contains("merged"))
        assertNull(ScheduleError.refusal("validation_failed"))
    }
}
