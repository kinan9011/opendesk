package de.swovo.opendesk.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate

// `GET /v1/reports/overview` and `/v1/reports/agents` (contracts/api.md). Every figure is the API's own value: nothing here recomputes a
// figure (a rate, a total, a count). The one derived number is [ReportDelta], the change between the figures of two API reads.

@Serializable
data class ReportDay(val date: String = "", val created: Int = 0, val solved: Int = 0)

@Serializable
data class ReportAgentRow(
    val user: UserRef,
    val solved: Int = 0,
    @SerialName("first_response_p50_minutes") val firstResponseP50: Double? = null,
)

/** One team's row of the overview; a null [teamId] counts tickets without a team. */
@Serializable
data class ReportTeamRow(
    @SerialName("team_id") val teamId: String? = null,
    val created: Int = 0,
    val solved: Int = 0,
    @SerialName("open_now") val openNow: Int = 0,
    @SerialName("first_response_p50_minutes") val firstResponseP50: Double? = null,
)

@Serializable
data class ReportOverview(
    val created: Int = 0,
    val solved: Int = 0,
    @SerialName("open_now") val openNow: Int = 0,
    @SerialName("first_response_p50_minutes") val firstResponseP50: Double? = null,
    @SerialName("resolution_p50_minutes") val resolutionP50: Double? = null,
    @SerialName("csat_avg") val csatAvg: Double? = null,
    @SerialName("csat_count") val csatCount: Int = 0,
    @SerialName("sla_breached") val slaBreached: Int = 0,
    @SerialName("by_day") val byDay: List<ReportDay> = emptyList(),
    @SerialName("by_channel") val byChannel: Map<String, Int> = emptyMap(),
    @SerialName("by_severity") val bySeverity: Map<String, Int>? = null,
    @SerialName("by_agent") val byAgent: List<ReportAgentRow> = emptyList(),
    @SerialName("by_team") val byTeam: List<ReportTeamRow>? = null,
) {
    val isEmpty: Boolean get() = created == 0 && solved == 0 && openNow == 0
}

/** Whose rows and online time the caller gets (contracts/api.md "Agents report"). */
@Serializable
enum class ReportOnlineTime {
    @SerialName("all") All,
    @SerialName("self") Own,
    @SerialName("none") None,
    @SerialName("off") Off;

    val shown: Boolean get() = this == All || this == Own
}

@Serializable
data class ReportAgentWork(
    val user: UserRef,
    val assigned: Int = 0,
    val solved: Int = 0,
    val replies: Int = 0,
    val notes: Int = 0,
    @SerialName("replies_per_solved") val repliesPerSolved: Double? = null,
    @SerialName("first_response_p50_minutes") val firstResponseP50: Double? = null,
    @SerialName("handle_p50_minutes") val handleP50: Double? = null,
    @SerialName("online_minutes") val onlineMinutes: Double? = null,
)

@Serializable
data class ReportAgents(
    val data: List<ReportAgentWork> = emptyList(),
    @SerialName("online_time") val onlineTime: ReportOnlineTime = ReportOnlineTime.None,
)

/** The report's period: a preset ending today, or custom calendar days sent as `yyyy-MM-dd`. */
data class ReportRange(val from: LocalDate, val to: LocalDate, val preset: Preset?) {
    enum class Preset(val days: Int) { Week(7), Fortnight(14), Month(30), Quarter(90) }

    val days: Int get() = (to.toEpochDay() - from.toEpochDay()).toInt() + 1

    /** The same-length period just before this one, for the change against it. */
    val previous: ReportRange
        get() {
            val end = from.minusDays(1)
            return ReportRange(end.minusDays((days - 1).toLong()), end, null)
        }

    /** Query pairs, in the order the API documents them. */
    val query: Map<String, String> get() = linkedMapOf("from" to from.toString(), "to" to to.toString())

    companion object {
        fun preset(preset: Preset, today: LocalDate): ReportRange = ReportRange(today.minusDays((preset.days - 1).toLong()), today, preset)
        fun custom(a: LocalDate, b: LocalDate): ReportRange = if (a.isAfter(b)) ReportRange(b, a, null) else ReportRange(a, b, null)
    }
}

/** The team filter: every team, one team (its id came from the loaded team list), or tickets without a team. */
sealed interface ReportTeamFilter {
    data object All : ReportTeamFilter
    data class Team(val id: String) : ReportTeamFilter
    data object None : ReportTeamFilter

    val queryValue: String? get() = when (this) { All -> null; is Team -> id; None -> "none" }
}

/** The change of a figure against the previous period (two API values): an absolute and, when the earlier one is not zero, a percentage. */
data class ReportDelta(val change: Double, val percent: Double?) {
    companion object {
        fun of(current: Number?, previous: Number?): ReportDelta? {
            if (current == null || previous == null) return null
            val a = current.toDouble()
            val b = previous.toDouble()
            return ReportDelta(a - b, if (b != 0.0) (a - b) / Math.abs(b) * 100.0 else null)
        }
    }
}
