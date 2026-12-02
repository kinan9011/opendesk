package de.swovo.opendesk.app

import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.ui.shortcuts.ShortcutAction
import de.swovo.opendesk.ui.ticket.TicketActionsController

/**
 * Where a key that the list or the ticket pane did not take itself goes: the open ticket's own reply bar and dialogs, or, for a
 * row the cursor is on, a direct change (solve, spam, assign to me) or a ticket opened with the action waiting for it (reply, snooze).
 */
class TicketKeyRouter(
    private val openTicketId: () -> String?,
    private val composerKeys: () -> ((ShortcutAction) -> Boolean)?,
    private val controller: () -> TicketActionsController?,
    private val rowFor: (String) -> Ticket?,
    private val patchRow: (Ticket, TicketPatch) -> Unit,
    private val meId: () -> String?,
    private val openTicket: (String) -> Unit,
) {
    private val pending = mutableListOf<ShortcutAction>()

    fun handle(action: ShortcutAction, id: String?): Boolean {
        if (id == null) return false
        if (openTicketId() == id) {
            if (composerKeys()?.invoke(action) == true) return true
            return controller()?.handle(action) ?: false
        }
        val row = rowFor(id) ?: return false
        val change = when (action) {
            ShortcutAction.Solve -> TicketPatch(status = if (row.status.isDone) TicketStatus.Open else TicketStatus.Solved)
            ShortcutAction.Spam -> TicketPatch(spam = true)
            ShortcutAction.AssignMe -> meId()?.let(TicketPatch::assign) ?: return false
            // Reply and snooze need the ticket's own bar and dialogs: it opens, and the action runs once it has loaded.
            ShortcutAction.Reply, ShortcutAction.Snooze -> { synchronized(pending) { pending += action }; openTicket(id); return true }
            else -> return false
        }
        patchRow(row, change)
        return true
    }

    /** Actions that opened a ticket and wait for its screen; each is handed out once. */
    fun takePending(): List<ShortcutAction> = synchronized(pending) { pending.toList().also { pending.clear() } }
}
