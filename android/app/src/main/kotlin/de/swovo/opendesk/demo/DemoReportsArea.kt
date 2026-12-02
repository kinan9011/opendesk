package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.ReportAgentRow
import de.swovo.opendesk.core.model.ReportAgentWork
import de.swovo.opendesk.core.model.ReportAgents
import de.swovo.opendesk.core.model.ReportDay
import de.swovo.opendesk.core.model.ReportOnlineTime
import de.swovo.opendesk.core.model.ReportOverview
import de.swovo.opendesk.core.model.ReportTeamRow
import java.time.LocalDate

/**
 * The reports: figures made up from the dates asked for (the same dates always give the same figures, so the change against the
 * period before is stable), in the shapes of `internal/helpdesk/tickets/reports*.go`. An agent sees every agent's solved count in the
 * overview and, in the agents report, only their own row with their own online time (`online_time: self`).
 */
internal class DemoReportsArea(private val world: DemoWorld) : DemoBackend.Area {
    private fun day(date: LocalDate, scale: Double): ReportDay {
        val e = date.toEpochDay()
        val weekend = date.dayOfWeek.value >= 6
        val base = if (weekend) 0.3 else 1.0
        return ReportDay(date.toString(), (((8 + (e * 7 % 9)) * base) * scale).toInt(), (((6 + (e * 5 % 8)) * base) * scale).toInt())
    }

    private fun range(call: DemoBackend.Call): List<LocalDate> {
        val from = runCatching { LocalDate.parse(call.query["from"]) }.getOrNull() ?: problem(422, "validation_failed", "from must be a date.")
        val to = runCatching { LocalDate.parse(call.query["to"]) }.getOrNull() ?: problem(422, "validation_failed", "to must be a date.")
        if (to.isBefore(from) || to.toEpochDay() - from.toEpochDay() > 400) problem(422, "validation_failed", "The period is not valid.")
        return generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.toList()
    }

    private fun scale(call: DemoBackend.Call) = when (call.query["team_id"]) { null -> 1.0; "none" -> 0.1; else -> 0.5 }

    override fun handle(call: DemoBackend.Call): DemoBackend.Reply? {
        if (call.match("GET", "reports/overview") != null) {
            val s = scale(call)
            val days = range(call).map { day(it, s) }
            val created = days.sumOf { it.created }; val solved = days.sumOf { it.solved }
            val email = (created * 0.7).toInt()
            val agents = world.agents.mapIndexed { i, u -> ReportAgentRow(u, (solved * listOf(0.3, 0.25, 0.2, 0.15, 0.1)[i]).toInt(), 12.0 + i * 4) }
            val teams = world.teams.mapIndexed { i, t -> ReportTeamRow(t.id, (created * (if (i == 0) 0.7 else 0.3)).toInt(), (solved * (if (i == 0) 0.7 else 0.3)).toInt(), 4 + i * 3, 15.0 + i * 5) } + ReportTeamRow(null, 0, 0, 1, null)
            return one(ReportOverview.serializer(), ReportOverview(
                created = created, solved = solved, openNow = 12, firstResponseP50 = 18.5, resolutionP50 = 240.0, csatAvg = 4.6, csatCount = (solved / 4), slaBreached = if (created > 20) 2 else 0,
                byDay = days, byChannel = mapOf("email" to email, "chat" to created - email), byAgent = agents, byTeam = teams,
            ))
        }
        if (call.match("GET", "reports/agents") != null) {
            val days = range(call).map { day(it, scale(call)) }
            val solved = days.sumOf { it.solved } * 3 / 10
            val row = ReportAgentWork(world.me, assigned = solved + 4, solved = solved, replies = solved * 3, notes = solved / 2, repliesPerSolved = 3.0, firstResponseP50 = 12.0, handleP50 = 35.0, onlineMinutes = days.size * 240.0)
            return one(ReportAgents.serializer(), ReportAgents(listOf(row), ReportOnlineTime.Own))
        }
        return null
    }
}
