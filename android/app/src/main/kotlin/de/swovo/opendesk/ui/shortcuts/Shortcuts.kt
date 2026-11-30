package de.swovo.opendesk.ui.shortcuts

/** Where a key is heard: the ticket list, an open ticket, or a text field (where almost nothing is). */
enum class ShortcutContext { List, Ticket, Mail, Typing, Page }

enum class ShortcutAction {
    NextTicket, PreviousTicket, OpenTicket, ToggleSelect, SelectAll, Solve, Reply, Note, Assign, AssignMe, Status, Priority, Team, Snooze, Spam,
    Search, Escape, NewTicket, Palette, Send, SendAndClose, ToggleDetails, Ollie,
    GoInbox, GoMine, GoTeam, GoContacts, GoKnowledgeBase, GoWiki, GoReports, GoSettings, GoMail,
    PageNew, PageNewSubpage, PageParent, PageFavorite, PageDuplicate, PageMove, PageCopyLink, PageSearch, PageHistory,
    MailNext, MailPrevious, MailOpen, MailArchive, MailTrash, MailSpam, MailStar, MailUnread, MailRead, MailMove, MailLabel, MailReply, MailReplyAll, MailForward, MailComment, MailSearch, MailEscape,
}

/** The keys the person chose in Settings: an id maps to its keys, or to null when it is turned off. Empty until loaded: then every shortcut has the web's default. */
object ShortcutPrefs {
    @Volatile var overrides: Map<String, String?> = emptyMap()
    /** The keys of [binding] now, or null when the person turned it off. */
    fun keys(binding: Binding): String? = if (binding.id in overrides) overrides[binding.id] else binding.keys
}

/** A key press as the hardware keyboard reports it: the key's name (as the web names it) and its modifiers. */
data class KeyInput(val key: String, val ctrl: Boolean = false, val shift: Boolean = false, val alt: Boolean = false, val meta: Boolean = false)

/** One binding: the web's id, its keys exactly as `web/src/lib/shortcuts.ts` spells them, the action and where it is heard. */
data class Binding(val id: String, val keys: String, val action: ShortcutAction, val contexts: Set<ShortcutContext>)

/**
 * The web's shortcuts (`web/src/lib/shortcuts.ts`) that make sense on a phone or tablet with a hardware keyboard:
 * `mod` is Ctrl (or Meta on a Chromebook), a chord (`g i`) is two keys within [CHORD_MS]. While a text field has the
 * focus only Escape, the palette and the send keys act, so typing is never taken.
 */
class Shortcuts(private val now: () -> Long = System::currentTimeMillis) {
    private var chordStartedAt = 0L

    private var chordFirst = ""

    fun resolve(input: KeyInput, context: ShortcutContext): ShortcutAction? {
        val name = input.name()
        val at = now()
        // What the person chose (a key moved, a shortcut turned off) replaces the web's default for that id; nothing else changes.
        val keys = bindings.mapNotNull { b -> ShortcutPrefs.keys(b)?.let { b to it } }
        // The second key of a chord.
        if (chordStartedAt != 0L) {
            val within = at - chordStartedAt <= CHORD_MS
            val first = chordFirst
            chordStartedAt = 0L
            if (within && context != ShortcutContext.Typing) keys.firstOrNull { (_, k) -> k == "$first $name" }?.let { return it.first.action }
        }
        if (context != ShortcutContext.Typing && keys.any { (_, k) -> k.startsWith("$name ") }) { chordStartedAt = at; chordFirst = name; return null }
        return keys.firstOrNull { (b, k) -> k == name && context in b.contexts }?.first?.action
    }

    private fun KeyInput.name(): String {
        val mods = buildList {
            if (ctrl || meta) add("mod")
            if (alt) add("alt")
            if (shift && key.length > 1 || shift && key.single().isLetter()) add("shift")
        }
        val k = key.lowercase()
        return (mods + k).joinToString("+")
    }

    companion object {
        const val CHORD_MS = 1500L

        private val list = setOf(ShortcutContext.List)
        private val ticket = setOf(ShortcutContext.Ticket)
        private val both = setOf(ShortcutContext.List, ShortcutContext.Ticket)
        private val mail = setOf(ShortcutContext.Mail)
        /** A wiki page, the knowledge base and reports: the web's `page.*` keys, and the `g` chords. */
        private val page = setOf(ShortcutContext.Page)
        private val everywhere = setOf(ShortcutContext.List, ShortcutContext.Ticket, ShortcutContext.Typing)

        val bindings: List<Binding> = listOf(
            Binding("global.palette", "mod+k", ShortcutAction.Palette, everywhere),
            Binding("global.ollie", "mod+j", ShortcutAction.Ollie, everywhere),
            Binding("global.new", "c", ShortcutAction.NewTicket, both),
            Binding("go.mail", "g a", ShortcutAction.GoMail, both + ShortcutContext.Mail + ShortcutContext.Page),
            Binding("go.inbox", "g i", ShortcutAction.GoInbox, both + ShortcutContext.Page),
            Binding("go.mine", "g m", ShortcutAction.GoMine, both + ShortcutContext.Page),
            Binding("go.team", "g t", ShortcutAction.GoTeam, both + ShortcutContext.Page),
            Binding("go.contacts", "g c", ShortcutAction.GoContacts, both + ShortcutContext.Page),
            Binding("go.kb", "g k", ShortcutAction.GoKnowledgeBase, both + ShortcutContext.Page),
            Binding("go.wiki", "g w", ShortcutAction.GoWiki, both + ShortcutContext.Page),
            Binding("go.reports", "g r", ShortcutAction.GoReports, both + ShortcutContext.Page),
            Binding("go.settings", "g s", ShortcutAction.GoSettings, both + ShortcutContext.Page),
            Binding("tickets.next", "j", ShortcutAction.NextTicket, list),
            Binding("tickets.previous", "k", ShortcutAction.PreviousTicket, list),
            Binding("tickets.down", "arrowdown", ShortcutAction.NextTicket, list),
            Binding("tickets.up", "arrowup", ShortcutAction.PreviousTicket, list),
            Binding("tickets.open", "o", ShortcutAction.OpenTicket, list),
            Binding("tickets.enter", "enter", ShortcutAction.OpenTicket, list),
            Binding("tickets.select", "x", ShortcutAction.ToggleSelect, list),
            Binding("tickets.selectAll", "mod+a", ShortcutAction.SelectAll, list),
            Binding("tickets.solve", "e", ShortcutAction.Solve, list),
            Binding("tickets.reply", "r", ShortcutAction.Reply, list),
            Binding("tickets.assign", "i", ShortcutAction.AssignMe, list),
            Binding("tickets.snooze", "h", ShortcutAction.Snooze, list),
            Binding("tickets.spam", "shift+s", ShortcutAction.Spam, list),
            Binding("tickets.search", "/", ShortcutAction.Search, list),
            Binding("tickets.escape", "escape", ShortcutAction.Escape, everywhere),
            Binding("ticket.reply", "r", ShortcutAction.Reply, ticket),
            Binding("ticket.note", "n", ShortcutAction.Note, ticket),
            Binding("ticket.assign", "a", ShortcutAction.Assign, ticket),
            Binding("ticket.assignMe", "i", ShortcutAction.AssignMe, ticket),
            Binding("ticket.status", "s", ShortcutAction.Status, ticket),
            Binding("ticket.priority", "p", ShortcutAction.Priority, ticket),
            Binding("ticket.team", "t", ShortcutAction.Team, ticket),
            Binding("ticket.snooze", "h", ShortcutAction.Snooze, ticket),
            Binding("ticket.solve", "e", ShortcutAction.Solve, ticket),
            Binding("ticket.spam", "shift+s", ShortcutAction.Spam, ticket),
            Binding("ticket.panel", "]", ShortcutAction.ToggleDetails, ticket),
            Binding("mail.next", "j", ShortcutAction.MailNext, mail), Binding("mail.previous", "k", ShortcutAction.MailPrevious, mail),
            Binding("mail.down", "arrowdown", ShortcutAction.MailNext, mail), Binding("mail.up", "arrowup", ShortcutAction.MailPrevious, mail),
            Binding("mail.open", "o", ShortcutAction.MailOpen, mail), Binding("mail.enter", "enter", ShortcutAction.MailOpen, mail),
            Binding("mail.archive", "e", ShortcutAction.MailArchive, mail), Binding("mail.trash", "#", ShortcutAction.MailTrash, mail), Binding("mail.spam", "!", ShortcutAction.MailSpam, mail),
            Binding("mail.star", "s", ShortcutAction.MailStar, mail), Binding("mail.unread", "shift+u", ShortcutAction.MailUnread, mail), Binding("mail.read", "shift+i", ShortcutAction.MailRead, mail),
            Binding("mail.move", "m", ShortcutAction.MailMove, mail), Binding("mail.label", "l", ShortcutAction.MailLabel, mail),
            Binding("mail.reply", "r", ShortcutAction.MailReply, mail), Binding("mail.replyAll", "a", ShortcutAction.MailReplyAll, mail), Binding("mail.forward", "f", ShortcutAction.MailForward, mail),
            Binding("mail.comment", "shift+c", ShortcutAction.MailComment, mail), Binding("mail.search", "/", ShortcutAction.MailSearch, mail),
            Binding("mail.escape", "escape", ShortcutAction.MailEscape, mail),
            Binding("page.new", "n", ShortcutAction.PageNew, page), Binding("page.newSubpage", "shift+n", ShortcutAction.PageNewSubpage, page), Binding("page.parent", "u", ShortcutAction.PageParent, page),
            Binding("page.favorite", "s", ShortcutAction.PageFavorite, page), Binding("page.duplicate", "shift+d", ShortcutAction.PageDuplicate, page), Binding("page.move", "m", ShortcutAction.PageMove, page),
            Binding("page.copyLink", "l", ShortcutAction.PageCopyLink, page), Binding("page.search", "/", ShortcutAction.PageSearch, page), Binding("page.history", "shift+h", ShortcutAction.PageHistory, page),
            Binding("ticket.send", "mod+enter", ShortcutAction.Send, everywhere),
            Binding("ticket.sendAndFinish", "mod+shift+enter", ShortcutAction.SendAndClose, everywhere),
        )
    }
}
