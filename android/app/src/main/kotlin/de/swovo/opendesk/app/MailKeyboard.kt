package de.swovo.opendesk.app

import de.swovo.opendesk.core.model.MailAction
import de.swovo.opendesk.ui.shortcuts.ShortcutAction

/**
 * The hardware keyboard's reach into the mail list and the open conversation. A key acts on the conversation that is open, else on the
 * row last opened or tapped (`cursor`): opening or tapping a row moves the cursor, so an action never goes to a row the person left
 * (the same rule as the ticket list). Typing is never taken: the host only calls this outside text fields.
 */
class MailKeyboard(
    private val ids: () -> List<String>,
    private val openId: () -> String?,
    private val open: (String) -> Unit,
    private val starred: (String) -> Boolean,
    private val unread: (String) -> Boolean,
    private val act: (MailAction, String) -> Unit,
    private val compose: (ShortcutAction, String) -> Unit,
    private val focusSearch: () -> Unit,
    private val close: () -> Unit,
    private val picker: (ShortcutAction, String) -> Unit,
) {
    var cursor: String? = null
        private set

    /** A row was tapped or opened by anything: the cursor follows. */
    fun opened(id: String) { cursor = id }

    private fun move(by: Int) {
        val list = ids()
        if (list.isEmpty()) return
        val at = list.indexOf(openId() ?: cursor)
        cursor = list[(if (at < 0) (if (by > 0) 0 else list.lastIndex) else (at + by).coerceIn(0, list.lastIndex))]
        if (openId() != null) open(cursor!!)
    }

    fun handle(action: ShortcutAction): Boolean {
        val target = openId() ?: cursor
        when (action) {
            ShortcutAction.MailNext -> move(1)
            ShortcutAction.MailPrevious -> move(-1)
            ShortcutAction.MailOpen -> (cursor ?: ids().firstOrNull())?.let { cursor = it; open(it) }
            ShortcutAction.MailSearch -> focusSearch()
            ShortcutAction.MailEscape -> close()
            ShortcutAction.MailArchive -> target?.let { act(MailAction.Archive, it) }
            ShortcutAction.MailTrash -> target?.let { act(MailAction.Trash, it) }
            ShortcutAction.MailSpam -> target?.let { act(MailAction.Spam, it) }
            ShortcutAction.MailStar -> target?.let { act(if (starred(it)) MailAction.Unstar else MailAction.Star, it) }
            ShortcutAction.MailUnread -> target?.let { act(MailAction.Unread, it) }
            ShortcutAction.MailRead -> target?.let { act(MailAction.Read, it) }
            ShortcutAction.MailMove, ShortcutAction.MailLabel -> target?.let { picker(action, it) }
            ShortcutAction.MailReply, ShortcutAction.MailReplyAll, ShortcutAction.MailForward, ShortcutAction.MailComment -> target?.let { compose(action, it) }
            else -> return false
        }
        return true
    }
}
