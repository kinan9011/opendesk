package de.swovo.opendesk.core.support

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The time a reply is scheduled for: typed as `yyyy-MM-dd` and `HH:mm` in the device's zone (as the changelog form does), and one instant the API
 * takes as RFC 3339. It must be later than a minute from now and no more than 365 days ahead (contracts/api.md "Reply drafts").
 */
object ScheduleTime {
    val MIN: Duration = Duration.ofMinutes(1)
    val MAX: Duration = Duration.ofDays(365)

    enum class Reason { BadDate, BadTime, TooSoon, TooFar }

    sealed interface Result {
        data class Ok(val at: Instant) : Result
        data class Bad(val reason: Reason) : Result
    }

    fun validate(at: Instant, now: Instant): Result = when {
        !at.isAfter(now.plus(MIN)) -> Result.Bad(Reason.TooSoon)
        at.isAfter(now.plus(MAX)) -> Result.Bad(Reason.TooFar)
        else -> Result.Ok(at)
    }

    fun check(date: String, time: String, zone: ZoneId, now: Instant): Result {
        val d = runCatching { LocalDate.parse(date.trim()) }.getOrNull() ?: return Result.Bad(Reason.BadDate)
        val t = runCatching { LocalTime.parse(time.trim()) }.getOrNull() ?: return Result.Bad(Reason.BadTime)
        return validate(LocalDateTime.of(d, t).atZone(zone).toInstant(), now)
    }

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")

    /** Date and time fields for [at] in [zone]. */
    fun fields(at: Instant, zone: ZoneId): Pair<String, String> = at.atZone(zone).let { DATE.format(it) to TIME.format(it) }

    /** What the sheet starts with: an hour from now. */
    fun suggested(now: Instant, zone: ZoneId): Pair<String, String> = fields(now.plus(Duration.ofHours(1)), zone)
}
