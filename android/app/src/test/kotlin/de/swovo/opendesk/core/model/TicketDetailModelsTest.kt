package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.net.ApiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TicketDetailModelsTest {
    @Test fun aThreadDecodesWithDefaults() {
        val t = ApiJson.decodeFromString(SideThread.serializer(), """{"id":"th1","ticket_id":"t1","subject":"","to":["a@b.c"],"status":"nonsense","message_count":2,"extra":1}""")
        assertEquals("(no subject)", t.displaySubject); assertEquals(ThreadStatus.Open, t.status); assertEquals(2, t.messageCount)
    }

    @Test fun aSharedDraftReadsItsTextFromHtmlWhenNoPlainText() {
        val d = ApiJson.decodeFromString(SharedDraftEnvelope.serializer(), """{"draft":{"ticket_id":"t","body_html":"<p>Hi &amp; bye</p><p>Two</p>","by":{"type":"ai","name":"Ollie"}}}""").draft!!
        assertEquals("Hi & bye\nTwo", d.text); assertEquals("ai", d.by.type)
        assertNull(ApiJson.decodeFromString(SharedDraftEnvelope.serializer(), """{"draft":null}""").draft)
    }

    @Test fun aReplyAddressKnowsWhetherItCanSend() {
        val a = ApiJson.decodeFromString(ReplyAddress.serializer(), """{"id":"m","email":"help@acme.com","sending":"system_off","private":true}""")
        assertFalse(a.canSend); assertTrue(a.isPrivate); assertEquals("help@acme.com", a.label)
    }

    @Test fun aReplyAddressKeepsItsForwardingAddressAndAMessageItsReplyAddress() {
        val a = ApiJson.decodeFromString(ReplyAddress.serializer(), """{"id":"m","email":"help@acme.com","forwarding_address":"fwd@in.acme.com"}""")
        assertEquals("fwd@in.acme.com", a.forwardingAddress)
        assertNull(ApiJson.decodeFromString(ReplyAddress.serializer(), """{"id":"m"}""").forwardingAddress)
        val m = ApiJson.decodeFromString(Message.serializer(), """{"id":"m1","direction":"inbound","from_email":"bo@x.com","reply_address":"bo@work.com","auth_failed":true,"bcc":["h@x.com"]}""")
        assertEquals("bo@work.com", m.replyAddress); assertTrue(m.authFailed); assertEquals(listOf("h@x.com"), m.bcc)
        val plain = ApiJson.decodeFromString(Message.serializer(), """{"id":"m2"}""")
        assertEquals("", plain.replyAddress); assertFalse(plain.authFailed)
    }

    @Test fun htmlResultTakesWhicheverMemberIsThere() {
        assertEquals("x", ApiJson.decodeFromString(HtmlResult.serializer(), """{"full_html":"x"}""").value)
        assertEquals("y", ApiJson.decodeFromString(HtmlResult.serializer(), """{"html":"y","full_html":"x"}""").value)
    }

    @Test fun listSummaryAndBulkResultDecode() {
        assertEquals(3, ApiJson.decodeFromString(TicketListSummary.serializer(), """{"complete":true,"total":3,"due_soon":2}""").total)
        assertEquals(4, ApiJson.decodeFromString(BulkResult.serializer(), """{"updated":4}""").updated)
    }

    @Test fun panelsReadBlocksGenerically() {
        val data = ApiJson.decodeFromString(
            TicketPanelData.serializer(),
            """{"panel_id":"p","state":"ok","sections":[{"title":"Plan","items":[{"label":"Tier","value":"Pro"}]}],
               "blocks":[{"type":"card","id":"c1","title":"Order 1","collapsed":true,"fields":[{"label":"Total","value":{"type":"money","amount":"10.00","currency":"EUR"}},{"label":"Status","value":"paid"}]},
               {"type":"note","text":"Hello"},{"type":"mystery","title":"x"},5]}""",
        )
        assertEquals(1, data.sections.size)
        assertEquals(listOf("Order 1", "Hello"), data.cards.map { it.title })
        assertEquals(listOf("Total" to "10.00 EUR", "Status" to "paid"), data.cards[0].rows)
        assertTrue(data.cards[0].collapsed)
    }
}
