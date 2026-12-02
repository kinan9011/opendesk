package de.swovo.opendesk.core.support

import java.time.Instant

/** "now", "5m", "3h", "2d", "4w", then the date: the short age a list row shows. Computed per composition, never ticked. */
object RelativeTime {
    fun parse(iso: String?): Long? = iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    fun ago(iso: String?, nowMs: Long): String {
        val then = parse(iso) ?: return ""
        val seconds = (nowMs - then) / 1000
        return when {
            seconds < 60 -> "now"
            seconds < 3600 -> "${seconds / 60}m"
            seconds < 86_400 -> "${seconds / 3600}h"
            seconds < 7 * 86_400 -> "${seconds / 86_400}d"
            seconds < 60 * 86_400 -> "${seconds / (7 * 86_400)}w"
            else -> iso!!.take(10)
        }
    }
}

/** A date and time for a message header, in the phone's zone and language. */
object MessageTime {
    fun format(iso: String?, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), locale: java.util.Locale = java.util.Locale.getDefault()): String {
        val ms = RelativeTime.parse(iso) ?: return ""
        return java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT).withLocale(locale).withZone(zone).format(java.time.Instant.ofEpochMilli(ms))
    }
}
