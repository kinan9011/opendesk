package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.AssistantPageContext
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxScope

/**
 * What Ollie is told about the screen behind it (contracts/ai.md `PageContext`): the kind of page, a folder from the fixed list, and ids
 * that passed [Ids]. Never a name, a subject, a search or any other text from the screen, and never anything about mail: Ollie has no
 * Collab access, so the mail page is `other`.
 */
object PageContext {
    private val FOLDERS = Folder.entries.map { it.raw }.toSet()

    fun inbox(scope: InboxScope?): AssistantPageContext = when (scope) {
        is InboxScope.FolderOf -> AssistantPageContext("inbox", folder = scope.folder.raw)
        is InboxScope.Mailbox -> AssistantPageContext("inbox", folder = scope.folder.raw)
        is InboxScope.View -> AssistantPageContext("view", viewId = scope.id.takeIf(Ids::ok))
        is InboxScope.Team -> AssistantPageContext("inbox")
        null -> AssistantPageContext("inbox")
    }

    fun ticket(ticketId: String?): AssistantPageContext = AssistantPageContext("ticket", ticketId = ticketId?.takeIf(Ids::ok))
    fun contacts(): AssistantPageContext = AssistantPageContext("contacts")
    fun other(): AssistantPageContext = AssistantPageContext("other")

    /** For callers that hold raw values: only what is in the fixed lists or passes [Ids] survives. */
    fun of(page: String, folder: String? = null, viewId: String? = null, ticketId: String? = null): AssistantPageContext = AssistantPageContext(
        page = page.takeIf { it in setOf("inbox", "view", "ticket", "contacts", "kb", "reports", "settings", "other") } ?: "other",
        folder = folder?.takeIf { it in FOLDERS }, viewId = viewId?.takeIf(Ids::ok), ticketId = ticketId?.takeIf(Ids::ok),
    )
}
