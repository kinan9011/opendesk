package de.swovo.opendesk.ui.reports

import de.swovo.opendesk.core.model.ReportDelta
import androidx.window.core.layout.WindowSizeClass

/** The text of report figures. Every number shown is the API's; these only format them (and the one derived number, the change against the earlier period). */
object ReportFormat {
    /** "12 min", "1 h 5 min", "2 d 3 h"; a dash when the API has no value (no tickets in the period). */
    fun minutes(value: Double?): String {
        if (value == null) return "–"
        val m = Math.round(value)
        return when {
            m < 60 -> "$m min"
            m < 1440 -> if (m % 60 == 0L) "${m / 60} h" else "${m / 60} h ${m % 60} min"
            else -> if ((m % 1440) / 60 == 0L) "${m / 1440} d" else "${m / 1440} d ${(m % 1440) / 60} h"
        }
    }

    fun number(value: Double): String = if (value == Math.floor(value) && Math.abs(value) < 1e15) value.toLong().toString() else "%.1f".format(java.util.Locale.ROOT, value)

    /** "+2 (+20%)", "-3 (-50%)", "+0"; the percentage only when the earlier figure was not zero. */
    fun delta(d: ReportDelta?): String? {
        d ?: return null
        val sign = if (d.change > 0) "+" else ""
        val change = sign + number(d.change)
        val pct = d.percent?.let { " (" + (if (it > 0) "+" else "") + Math.round(it) + "%)" }.orEmpty()
        return change + pct
    }

    /** Columns of the report grid by window width: one on a phone, two on a medium window, three on an expanded one. */
    fun columns(size: WindowSizeClass): Int = when {
        size.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> 3
        size.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> 2
        else -> 1
    }

    fun label(key: String): String = key.replace('_', ' ').replaceFirstChar { it.uppercase() }
}
