package de.swovo.opendesk.core.support

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** The times a ticket can be snoozed until: in a few hours, tomorrow morning, Monday morning. */
object SnoozePresets {
    data class Preset(val id: String, val until: Instant)

    fun options(now: Instant, zone: ZoneId): List<Preset> {
        val local = now.atZone(zone)
        val tomorrow = local.toLocalDate().plusDays(1).atTime(9, 0).atZone(zone).toInstant()
        val monday = local.toLocalDate().with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atTime(9, 0).atZone(zone).toInstant()
        return listOf(Preset("later", now.plus(Duration.ofHours(3))), Preset("tomorrow", tomorrow), Preset("monday", monday))
    }
}
