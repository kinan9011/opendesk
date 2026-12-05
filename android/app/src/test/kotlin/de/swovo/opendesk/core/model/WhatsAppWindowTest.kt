package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.net.ApiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class WhatsAppWindowTest {
    private val now = Instant.parse("2026-12-05T10:00:00Z").toEpochMilli()
    private fun state(connection: String? = "c1", open: Boolean = true, closes: String? = "2026-12-05T18:00:00Z") =
        WhatsAppTicketState(connectionId = connection, connectionName = "Shop", displayPhoneNumber = "+49 30 1", windowOpen = open, windowClosesAt = closes)

    @Test fun theStateDecodesAsTheContractNamesIt() {
        val s = ApiJson.decodeFromString(WhatsAppTicketState.serializer(), """{"connection_id":"c1","connection_name":"Shop","display_phone_number":"+49 30 1","window_open":true,"window_closes_at":"2026-12-05T18:00:00Z"}""")
        assertEquals("c1", s.connectionId); assertEquals("Shop", s.connectionName); assertTrue(s.windowOpen); assertEquals("2026-12-05T18:00:00Z", s.windowClosesAt)
        val never = ApiJson.decodeFromString(WhatsAppTicketState.serializer(), """{"connection_id":null,"connection_name":"","display_phone_number":"","window_open":false,"window_closes_at":null}""")
        assertNull(never.connectionId); assertNull(never.windowClosesAt)
    }

    @Test fun anOpenWindowAllowsAFreeFormReply() {
        assertTrue(WhatsAppWindow.open(state(), now))
        assertEquals(WhatsAppWindow.Mode.Open, WhatsAppWindow.mode(state(), now))
    }

    @Test fun theWindowClosesAtItsEndAndNotBefore() {
        val ends = Instant.parse("2026-12-05T18:00:00Z").toEpochMilli()
        assertTrue(WhatsAppWindow.open(state(), ends - 1))
        assertFalse(WhatsAppWindow.open(state(), ends))
        assertEquals(WhatsAppWindow.Mode.Closed, WhatsAppWindow.mode(state(), ends))
    }

    @Test fun aWindowThePhoneClockHasPassedIsClosedEvenIfTheLastAnswerSaidOpen() {
        assertFalse(WhatsAppWindow.open(state(open = true, closes = "2026-12-05T09:59:59Z"), now))
    }

    @Test fun theServersWordForClosedIsKeptEvenWithATimeAhead() {
        assertFalse(WhatsAppWindow.open(state(open = false), now))
    }

    @Test fun aCustomerWhoNeverWroteHasNoWindow() {
        assertFalse(WhatsAppWindow.open(state(open = false, closes = null), now))
        assertFalse(WhatsAppWindow.open(state(open = true, closes = null), now))
        assertNull(WhatsAppWindow.wakeAtMs(state(open = false, closes = null), now))
    }

    @Test fun aNumberThatIsNotConnectedIsItsOwnStateAndSendsNothing() {
        assertEquals(WhatsAppWindow.Mode.Disconnected, WhatsAppWindow.mode(state(connection = null), now))
        assertFalse(WhatsAppWindow.open(state(connection = null), now))
    }

    @Test fun theStoreWakesOnceAtTheMomentTheWindowCloses() {
        val ends = Instant.parse("2026-12-05T18:00:00Z").toEpochMilli()
        assertEquals(ends - now, WhatsAppWindow.wakeAtMs(state(), now))
        assertNull(WhatsAppWindow.wakeAtMs(state(closes = "2026-12-05T09:00:00Z"), now))
        assertNull(WhatsAppWindow.wakeAtMs(state(connection = null), now))
    }

    @Test fun templatesDecodeWithTheirButtonsAsAnArrayOrAsTextOrNotAtAll() {
        val one = ApiJson.decodeFromString(WhatsAppTemplate.serializer(), """{"id":"t","connection_id":"c1","name":"n","language":"en","category":"UTILITY","status":"APPROVED","header_type":"TEXT","header_content":"H {{1}}","body_content":"B {{1}}","footer_content":"F","buttons":[{"type":"URL","text":"Go","url":"https://x/{{1}}"}]}""")
        assertEquals(1, one.buttonList().size); assertEquals("URL", one.buttonList()[0].type); assertEquals("H {{1}}", one.headerContent)
        val text = ApiJson.decodeFromString(WhatsAppTemplate.serializer(), """{"id":"t","buttons":"[{\"type\":\"URL\",\"text\":\"Go\",\"url\":\"https://x\"}]"}""")
        assertEquals("Go", text.buttonList().single().text)
        val none = ApiJson.decodeFromString(WhatsAppTemplate.serializer(), """{"id":"t","buttons":null}""")
        assertTrue(none.buttonList().isEmpty()); assertNotNull(none)
    }

    @Test fun everyRefusalOfTheTemplateRoutesHasPlainWords() {
        val codes = listOf("whatsapp_no_conversation", "whatsapp_disconnected", "whatsapp_window_closed", "not_whatsapp_ticket", "whatsapp_template_not_approved", "whatsapp_template_params_missing",
            "whatsapp_template_header_unsupported", "whatsapp_template_file_missing", "whatsapp_template_file_unsupported", "validation_failed")
        val words = codes.map { WhatsAppRefusal.words(it) }
        for (w in words) { assertNotNull(w); assertFalse(w!!.contains('_')); assertFalse(w.contains('\u2014')) }
        assertEquals(codes.size, words.toSet().size)
        assertNull(WhatsAppRefusal.words("rate_limited"))
        assertNull(WhatsAppRefusal.words(null))
    }
}
