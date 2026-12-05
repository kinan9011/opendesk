package de.swovo.opendesk.core.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ScheduleTimeTest {
    private val utc = ZoneId.of("UTC")
    private val berlin = ZoneId.of("Europe/Berlin")
    private val now = Instant.parse("2026-12-05T10:00:30Z")

    private fun bad(r: ScheduleTime.Result) = (r as ScheduleTime.Result.Bad).reason
    private fun ok(r: ScheduleTime.Result) = (r as ScheduleTime.Result.Ok).at

    @Test fun aTimeInTheDeviceZoneBecomesOneInstant() {
        assertEquals(Instant.parse("2026-12-05T13:30:00Z"), ok(ScheduleTime.check("2026-12-05", "14:30", berlin, now)))
        assertEquals(Instant.parse("2026-12-05T14:30:00Z"), ok(ScheduleTime.check(" 2026-12-05 ", " 14:30 ", utc, now)))
    }

    @Test fun oneMinuteIsNotEnoughAndJustOverIsAccepted() {
        // now is 10:00:30, so 10:01 is exactly 30 s ahead and 10:02 is 90 s ahead.
        assertEquals(ScheduleTime.Reason.TooSoon, bad(ScheduleTime.check("2026-12-05", "10:01", utc, now)))
        assertEquals(ScheduleTime.Reason.TooSoon, bad(ScheduleTime.check("2026-12-05", "10:00", utc, now)))
        assertEquals(Instant.parse("2026-12-05T10:02:00Z"), ok(ScheduleTime.check("2026-12-05", "10:02", utc, now)))
    }

    @Test fun theMinuteBoundaryIsStrictAtExactlySixtySeconds() {
        val whole = Instant.parse("2026-12-05T10:00:00Z")
        assertEquals(ScheduleTime.Reason.TooSoon, bad(ScheduleTime.validate(whole.plusSeconds(60), whole)))
        assertEquals(whole.plusSeconds(61), ok(ScheduleTime.validate(whole.plusSeconds(61), whole)))
        assertEquals(ScheduleTime.Reason.TooSoon, bad(ScheduleTime.validate(whole.plusSeconds(59), whole)))
    }

    @Test fun aYearAheadIsTheLastAcceptedMoment() {
        val whole = Instant.parse("2026-12-05T10:00:00Z")
        val limit = whole.plusSeconds(365L * 86_400)
        assertEquals(limit, ok(ScheduleTime.validate(limit, whole)))
        assertEquals(ScheduleTime.Reason.TooFar, bad(ScheduleTime.validate(limit.plusSeconds(1), whole)))
        assertEquals(ScheduleTime.Reason.TooFar, bad(ScheduleTime.check("2028-01-01", "09:00", utc, whole)))
    }

    @Test fun aPastTimeIsTooSoon() {
        assertEquals(ScheduleTime.Reason.TooSoon, bad(ScheduleTime.check("2020-01-01", "09:00", utc, now)))
    }

    @Test fun textThatIsNotADateOrATimeIsNamedForWhatItIs() {
        assertEquals(ScheduleTime.Reason.BadDate, bad(ScheduleTime.check("", "10:30", utc, now)))
        assertEquals(ScheduleTime.Reason.BadDate, bad(ScheduleTime.check("5 Dec", "10:30", utc, now)))
        assertEquals(ScheduleTime.Reason.BadDate, bad(ScheduleTime.check("2026-13-40", "10:30", utc, now)))
        assertEquals(ScheduleTime.Reason.BadTime, bad(ScheduleTime.check("2026-12-06", "", utc, now)))
        assertEquals(ScheduleTime.Reason.BadTime, bad(ScheduleTime.check("2026-12-06", "25:00", utc, now)))
        assertEquals(ScheduleTime.Reason.BadTime, bad(ScheduleTime.check("2026-12-06", "9am", utc, now)))
    }

    @Test fun theFirstSuggestionIsAnHourAheadInTheDeviceZoneAndPassesItsOwnCheck() {
        val (date, time) = ScheduleTime.suggested(now, berlin)
        assertEquals("2026-12-05" to "12:00", date to time)
        assertTrue(ScheduleTime.check(date, time, berlin, now) is ScheduleTime.Result.Ok)
    }
}
