package de.swovo.opendesk.ui.inbox

import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.ui.theme.Hue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RowModelTest {
    @Test fun minutesReadAsMinutesHoursAndDays() {
        assertEquals("45m", minutesText(45.0))
        assertEquals("2h 15m", minutesText(135.0))
        assertEquals("3h", minutesText(180.0))
        assertEquals("2d", minutesText(2880.0))
        assertEquals("1d 6h", minutesText(1800.0))
    }

    @Test fun aWaitReadsInTheLargestTwoUnits() {
        assertEquals("45s", waitText(45_000))
        assertEquals("3m 12s", waitText(192_000))
        assertEquals("1h 04m", waitText(3_840_000))
        assertEquals("2d 3h", waitText((2 * 24 + 3) * 3_600_000L))
        assertEquals("0s", waitText(-5))
    }

    @Test fun aFirstNameIsTheFirstWord() {
        assertEquals("Ana", firstName("Ana Ferreira"))
        assertEquals("Ana", firstName("  Ana  "))
    }

    @Test fun aLabelColourNamesItsHueAndFallsBackToGray() {
        assertEquals(Hue.Violet, labelHue("violet"))
        assertEquals(Hue.Gray, labelHue("nonsense"))
        assertEquals(Hue.Gray, labelHue(null))
    }

    @Test fun aTicketWithoutAnSlaHasNoClock() {
        assertNull(slaOf(Desk.parse(Desk.ticketJson("t1")), 0L))
    }

    @Test fun aTicketWithNoCustomerMessageIsNotAwaitingReply() {
        assertTrue(!Desk.parse(Desk.ticketJson("t1")).awaitingReply())
    }
}
