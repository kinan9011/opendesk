package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.WorkspaceSettings

/**
 * How long the app holds a reply before it posts it, with Undo (contracts/api.md `undo_send_seconds`, `undo_send_chat_seconds`): the API never delays.
 * A chat ticket reads its own setting (default 0, chat is live); every other channel the email one (default 5). A value the settings page cannot make
 * falls back to the default. 0 sends at once.
 */
object UndoSend {
    const val DEFAULT = 5
    const val CHAT_DEFAULT = 0
    val CHOICES = listOf(0, 5, 10, 20, 30)

    fun seconds(settings: WorkspaceSettings?, channel: Channel?): Int {
        val chat = channel == Channel.Chat
        val set = if (chat) settings?.undoSendChatSeconds else settings?.undoSendSeconds
        return set?.takeIf { it in CHOICES } ?: if (chat) CHAT_DEFAULT else DEFAULT
    }
}
