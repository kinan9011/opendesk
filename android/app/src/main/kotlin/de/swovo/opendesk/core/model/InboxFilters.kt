package de.swovo.opendesk.core.model

/** What the list sorts by: the API's `sort` (contracts/api.md), custom fields included. */
sealed interface TicketSortKey {
    val raw: String
    val title: String

    data object LastMessage : TicketSortKey { override val raw = "last_message_at"; override val title = "Last activity" }
    data object Created : TicketSortKey { override val raw = "created_at"; override val title = "Created" }
    data object PriorityKey : TicketSortKey { override val raw = "priority"; override val title = "Priority" }
    data object SeverityKey : TicketSortKey { override val raw = "severity"; override val title = "Severity" }
    data object Due : TicketSortKey { override val raw = "due"; override val title = "SLA due" }
    data class Field(val key: String) : TicketSortKey { override val raw = "field.$key"; override val title = key }

    /** The direction a fresh pick starts in: due soonest first, everything else highest or newest first. */
    val defaultDescending: Boolean get() = this != Due

    fun directionTitle(descending: Boolean): String = when (this) {
        LastMessage, Created -> if (descending) "Newest first" else "Oldest first"
        Due -> if (descending) "Latest first" else "Soonest first"
        PriorityKey, SeverityKey -> if (descending) "Highest first" else "Lowest first"
        is Field -> if (descending) "Descending" else "Ascending"
    }

    companion object {
        val builtIn: List<TicketSortKey> get() = listOf(LastMessage, Created, PriorityKey, SeverityKey, Due)

        fun of(raw: String): TicketSortKey? = when {
            raw.startsWith("field.") -> raw.removePrefix("field.").takeIf { it.isNotEmpty() }?.let(::Field)
            else -> builtIn.firstOrNull { it.raw == raw }
        }
    }
}

/** The list's order: a key and a direction. */
data class TicketSort(val key: TicketSortKey = TicketSortKey.LastMessage, val descending: Boolean = true) {
    val isDefault: Boolean get() = this == Latest

    /** `<sort> <order>`, as the preferences keep it. */
    val saved: String get() = key.raw + " " + if (descending) "desc" else "asc"

    val query: Map<String, String> get() = mapOf("sort" to key.raw, "order" to if (descending) "desc" else "asc")

    companion object {
        val Latest = TicketSort()
        val DueSoonest = TicketSort(TicketSortKey.Due, descending = false)

        fun parse(saved: String): TicketSort? {
            val parts = saved.split(' ').filter { it.isNotEmpty() }
            if (parts.size != 2 || parts[1] !in setOf("asc", "desc")) return null
            val key = TicketSortKey.of(parts[0]) ?: return null
            return TicketSort(key, parts[1] == "desc")
        }
    }
}

/** How a filter row matches: `is` (any of), `not` (none of, `*_not`), and for labels `empty` (`untagged`). */
enum class FilterOp { Is, Not, Empty }

/** Extra filters on top of a folder, view or team inbox (the web's `InboxSearch`). */
data class InboxFilters(
    val priorities: Set<Priority> = emptySet(),
    /** `sev1`..`sev4`, and `none` for tickets without one. */
    val severities: Set<String> = emptySet(),
    val channel: Channel? = null,
    /** Team ids, `mine` for the caller's teams and `none` for no team. */
    val teams: Set<String> = emptySet(),
    /** Label names: tickets carrying any of them. */
    val tags: Set<String> = emptySet(),
    val mailboxId: String? = null,
    val receivedAt: String? = null,
    val fields: List<FieldFilter> = emptyList(),
    val tagsNot: Set<String> = emptySet(),
    val untagged: Boolean = false,
    val teamsNot: Set<String> = emptySet(),
    val mailboxesNot: Set<String> = emptySet(),
    val channelsNot: Set<Channel> = emptySet(),
) {
    val isEmpty: Boolean get() = count == 0

    val count: Int
        get() = priorities.size + severities.size + (if (channel == null) 0 else 1) + teams.size + tags.size +
            (if (mailboxId == null) 0 else 1) + (if (receivedAt == null) 0 else 1) + fields.size +
            tagsNot.size + (if (untagged) 1 else 0) + teamsNot.size + mailboxesNot.size + channelsNot.size

    val labelOp: FilterOp get() = if (untagged) FilterOp.Empty else if (tagsNot.isNotEmpty() && tags.isEmpty()) FilterOp.Not else FilterOp.Is
    val teamOp: FilterOp get() = if (teamsNot.isNotEmpty() && teams.isEmpty()) FilterOp.Not else FilterOp.Is
    val mailboxOp: FilterOp get() = if (mailboxesNot.isNotEmpty() && mailboxId == null) FilterOp.Not else FilterOp.Is
    val channelOp: FilterOp get() = if (channelsNot.isNotEmpty() && channel == null) FilterOp.Not else FilterOp.Is

    /** Switches the label row to [op], carrying the chosen names over. */
    fun withLabelOp(op: FilterOp): InboxFilters {
        val names = tags + tagsNot
        val cleared = copy(tags = emptySet(), tagsNot = emptySet(), untagged = false)
        return when (op) {
            FilterOp.Is -> cleared.copy(tags = names)
            FilterOp.Not -> cleared.copy(tagsNot = names)
            FilterOp.Empty -> cleared.copy(untagged = true)
        }
    }

    fun withTeamOp(op: FilterOp): InboxFilters {
        val values = teams + teamsNot
        return if (op == FilterOp.Not) copy(teams = emptySet(), teamsNot = values) else copy(teams = values, teamsNot = emptySet())
    }

    /** "Is" takes one address (the API's `mailbox_id`); "is not" any number. */
    fun withMailboxOp(op: FilterOp): InboxFilters {
        val values = mailboxesNot + listOfNotNull(mailboxId)
        return if (op == FilterOp.Not) copy(mailboxId = null, mailboxesNot = values) else copy(mailboxId = values.sorted().firstOrNull(), mailboxesNot = emptySet())
    }

    /** "Is" takes one channel (the API's `channel`); "is not" any number. */
    fun withChannelOp(op: FilterOp): InboxFilters {
        val values = channelsNot + listOfNotNull(channel)
        return if (op == FilterOp.Not) copy(channel = null, channelsNot = values) else copy(channel = Channel.entries.firstOrNull { it in values }, channelsNot = emptySet())
    }

    fun hasTag(name: String): Boolean = (if (labelOp == FilterOp.Not) tagsNot else tags).any { it.equals(name, ignoreCase = true) }

    /** Adds or removes a label under the row's operator ("No label" leaves for "any of"). */
    fun toggleTag(name: String): InboxFilters {
        val base = if (labelOp == FilterOp.Empty) withLabelOp(FilterOp.Is) else this
        fun flip(set: Set<String>) = if (set.any { it.equals(name, true) }) set.filterNot { it.equals(name, true) }.toSet() else set + name
        return if (base.labelOp == FilterOp.Not) base.copy(tagsNot = flip(base.tagsNot)) else base.copy(tags = flip(base.tags))
    }

    /** A custom field's filter replaced (or dropped when [value] is empty). */
    fun withField(key: String, op: String, value: String): InboxFilters {
        val rest = fields.filterNot { it.key == key }
        return copy(fields = if (value.isEmpty()) rest else rest + FieldFilter(key, op, value))
    }

    /** The filters as list query items, in the order the API documents them. */
    val query: List<Pair<String, String>>
        get() = buildList {
            if (priorities.isNotEmpty()) add("priority" to Priority.entries.filter { it in priorities }.joinToString(",") { TicketPatch.wire(it) })
            if (severities.isNotEmpty()) add("severity" to (Severity.entries.map { TicketPatch.wire(it) } + NO_SEVERITY).filter { it in severities }.joinToString(","))
            channel?.let { add("channel" to TicketPatch.wire(it)) }
            if (channelsNot.isNotEmpty()) add("channel_not" to Channel.entries.filter { it in channelsNot }.joinToString(",") { TicketPatch.wire(it) })
            if (teams.isNotEmpty()) add("team_id" to teams.sorted().joinToString(","))
            if (teamsNot.isNotEmpty()) add("team_not" to teamsNot.sorted().joinToString(","))
            // A label name never contains a comma.
            if (tags.isNotEmpty()) add("tag" to tags.sorted().joinToString(","))
            if (tagsNot.isNotEmpty()) add("tag_not" to tagsNot.sorted().joinToString(","))
            if (untagged) add("untagged" to "true")
            mailboxId?.let { add("mailbox_id" to it) }
            if (mailboxesNot.isNotEmpty()) add("mailbox_not" to mailboxesNot.sorted().joinToString(","))
            receivedAt?.let { add("received_at" to it) }
            for (field in fields) add("field.${field.key}[${field.op}]" to field.value)
        }

    /** Whether a ticket passes the filters that can be checked here (custom fields are left to the server). */
    fun matches(ticket: Ticket, myTeams: Set<String> = emptySet()): Boolean {
        if (priorities.isNotEmpty() && ticket.priority !in priorities) return false
        if (severities.isNotEmpty() && (ticket.severity?.let { TicketPatch.wire(it) } ?: NO_SEVERITY) !in severities) return false
        if (channel != null && ticket.channel != channel) return false
        if (ticket.channel in channelsNot) return false
        fun inTeam(value: String): Boolean = when (value) {
            NO_TEAM -> ticket.teamId == null
            InboxScope.MY_TEAMS -> ticket.teamId?.let { it in myTeams } ?: false
            else -> ticket.teamId == value
        }
        if (teams.isNotEmpty() && teams.none(::inTeam)) return false
        if (teamsNot.any(::inTeam)) return false
        val names = ticket.tags.map { it.name.lowercase() }.toSet()
        if (tags.isNotEmpty() && tags.none { it.lowercase() in names }) return false
        if (tagsNot.any { it.lowercase() in names }) return false
        if (untagged && names.isNotEmpty()) return false
        if (mailboxId != null && ticket.mailboxId != mailboxId) return false
        if (ticket.mailboxId?.let { it in mailboxesNot } == true) return false
        return true
    }

    companion object {
        const val NO_SEVERITY = "none"
        const val NO_TEAM = "none"
    }
}
