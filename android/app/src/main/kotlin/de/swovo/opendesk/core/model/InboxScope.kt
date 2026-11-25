package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.support.DeepLink

/** The inbox folders, as on the web (`web/src/lib/folders.ts`). */
enum class Folder(val raw: String, val title: String, val query: Map<String, String>) {
    Unassigned("unassigned", "Unassigned", mapOf("status" to "open,pending,on_hold", "assignee" to "none")),
    Mine("mine", "My tickets", mapOf("status" to "open,pending,on_hold", "assignee" to "me")),
    Open("open", "All open", mapOf("status" to "open")),
    Pending("pending", "Pending", mapOf("status" to "pending,on_hold")),
    Solved("solved", "Solved", mapOf("status" to "solved,closed")),
    Spam("spam", "Spam", mapOf("spam" to "true"));

    /** What waits in this folder across every inbox; Solved is not counted. */
    fun count(counts: TicketCounts?): Int? = counts?.let {
        when (this) {
            Unassigned -> it.unassigned
            Mine -> it.mine
            Open -> it.open
            Pending -> it.pending + it.onHold
            Solved -> null
            Spam -> it.spam
        }
    }

    /** What waits in this folder of one ticket inbox; Solved and Spam are not counted. */
    fun count(counts: TicketCounts?, mailbox: String): Int? = counts?.let {
        val inbox = it.mailboxes[mailbox] ?: MailboxCount()
        when (this) {
            Unassigned -> inbox.unassigned
            Mine -> inbox.mine
            Open -> inbox.open
            Pending -> inbox.pending
            Solved, Spam -> null
        }
    }

    /** Whether a ticket belongs here, to keep a loaded list right as events arrive. */
    fun contains(ticket: Ticket, me: String?): Boolean {
        if (this == Spam) return ticket.spam
        if (ticket.spam) return false
        val live = ticket.status in setOf(TicketStatus.Open, TicketStatus.Pending, TicketStatus.OnHold)
        return when (this) {
            Unassigned -> live && ticket.assignee == null
            Mine -> live && me != null && ticket.assignee?.id == me
            Open -> ticket.status == TicketStatus.Open
            Pending -> ticket.status == TicketStatus.Pending || ticket.status == TicketStatus.OnHold
            Solved -> ticket.status.isDone
            Spam -> ticket.spam
        }
    }

    companion object {
        fun of(raw: String?): Folder? = entries.firstOrNull { it.raw == raw }
    }
}

/** A team inbox's tabs (`/teams/<id>?tab=`). */
enum class TeamTab(val raw: String, val title: String) {
    Unassigned("unassigned", "Unassigned"), Open("open", "Open"), Pending("pending", "Pending"), All("all", "All");

    /** The list query of a team inbox (`teamQuery` on the web). */
    fun query(team: String): Map<String, String> = when (this) {
        Unassigned -> mapOf("team_id" to team, "status" to "open,pending", "assignee" to "none")
        Open -> mapOf("team_id" to team, "status" to "open")
        Pending -> mapOf("team_id" to team, "status" to "pending,on_hold")
        All -> mapOf("team_id" to team)
    }

    /** Whether a ticket belongs to this tab, to keep a loaded list right as events arrive. */
    fun contains(ticket: Ticket): Boolean {
        if (ticket.spam) return false
        return when (this) {
            Unassigned -> (ticket.status == TicketStatus.Open || ticket.status == TicketStatus.Pending) && ticket.assignee == null
            Open -> ticket.status == TicketStatus.Open
            Pending -> ticket.status == TicketStatus.Pending || ticket.status == TicketStatus.OnHold
            All -> true
        }
    }

    companion object {
        fun of(raw: String?): TeamTab? = entries.firstOrNull { it.raw == raw }
    }
}

/** What an inbox list shows: a folder, a saved view, a team inbox, or a folder of one ticket inbox. */
sealed interface InboxScope {
    data class FolderOf(val folder: Folder) : InboxScope
    data class View(val id: String) : InboxScope
    data class Team(val id: String, val tab: TeamTab) : InboxScope
    data class Mailbox(val id: String, val folder: Folder) : InboxScope

    val key: String
        get() = when (this) {
            is FolderOf -> "folder:${folder.raw}"
            is View -> "view:$id"
            is Team -> "team:$id:${tab.raw}"
            is Mailbox -> "mailbox:$id:${folder.raw}"
        }

    /** The folder of a plain folder or of a ticket inbox. */
    val folderOrNull: Folder? get() = when (this) { is FolderOf -> folder; is Mailbox -> folder; else -> null }

    /** The list whose order is remembered: a team inbox's tabs share one, and so do a ticket inbox's folders. */
    val listKey: String get() = when (this) { is Team -> "team:$id"; is Mailbox -> "mailbox:$id"; else -> key }

    val mailboxId: String? get() = (this as? Mailbox)?.id
    val teamId: String? get() = (this as? Team)?.id

    /** The web path of a ticket in this scope (`/inbox/<folder>/<id>`, `/views/<view>/<id>`, `/teams/<team>/<id>`). */
    fun webPath(ticketId: String? = null): String {
        val (base, search) = when (this) {
            is FolderOf -> "/inbox/${folder.raw}" to ""
            is View -> "/views/$id" to ""
            is Team -> "/teams/$id" to if (tab != TeamTab.Unassigned) "?tab=${tab.raw}" else ""
            is Mailbox -> "/inbox/${folder.raw}" to "?mailbox=$id"
        }
        return if (ticketId == null) base + search else "$base/$ticketId$search"
    }

    companion object {
        const val MY_TEAMS = "mine"

        fun parse(key: String): InboxScope? = when {
            key.startsWith("folder:") -> Folder.of(key.removePrefix("folder:"))?.let(::FolderOf)
            key.startsWith("view:") -> View(key.removePrefix("view:"))
            key.startsWith("team:") -> key.removePrefix("team:").split(':').let { p -> p.firstOrNull()?.takeIf { it.isNotEmpty() }?.let { Team(it, TeamTab.of(p.getOrNull(1)) ?: TeamTab.Unassigned) } }
            key.startsWith("mailbox:") -> key.removePrefix("mailbox:").split(':').let { p -> p.firstOrNull()?.takeIf { it.isNotEmpty() }?.let { Mailbox(it, Folder.of(p.getOrNull(1)) ?: Folder.Unassigned) } }
            else -> null
        }

        /** The scope a link opens: `/inbox/<folder>` (with `?mailbox=`), `/views/<id>`, `/teams/<id>`. */
        fun of(link: DeepLink): InboxScope? = when (link) {
            is DeepLink.Inbox -> fromPath(link.path, link.query)
            is DeepLink.Ticket -> link.listPath?.let { fromPath(it, emptyMap()) }
            else -> null
        }

        private fun fromPath(path: String, query: Map<String, String>): InboxScope? {
            val parts = path.trim('/').split('/')
            return when (parts.firstOrNull()) {
                "inbox" -> {
                    val folder = Folder.of(parts.getOrNull(1)) ?: Folder.Mine
                    query["mailbox"]?.takeIf { it.isNotEmpty() }?.let { Mailbox(it, Folder.of(parts.getOrNull(1)) ?: Folder.Unassigned) } ?: FolderOf(folder)
                }
                "views" -> parts.getOrNull(1)?.let(::View)
                "teams" -> parts.getOrNull(1)?.let { Team(it, TeamTab.of(query["tab"]) ?: TeamTab.Unassigned) }
                else -> null
            }
        }
    }
}
