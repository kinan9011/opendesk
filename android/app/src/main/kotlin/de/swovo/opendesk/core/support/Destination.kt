package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.push.PushPayload
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.session.SessionState
import de.swovo.opendesk.ui.shell.Section

/** Where a link, a push or a notification takes the app once an account is open. */
sealed interface Destination {
    /** One ticket, with the list it was opened from when the link names one. */
    data class Ticket(val id: String, val scope: InboxScope?) : Destination
    data class Inbox(val scope: InboxScope) : Destination
    data object Notifications : Destination
    /** A contact or a company (the directory opens it). */
    data class Contact(val id: String?) : Destination
    data class Company(val id: String?) : Destination
    /** A Collab conversation. */
    data class Mail(val threadId: String?) : Destination
    /** A section whose screens arrive in a later wave: it opens on its own page. */
    data class SectionOnly(val section: Section) : Destination
    data object None : Destination
}

object DeepLinkRouter {
    fun resolve(link: DeepLink): Destination = when (link) {
        is DeepLink.Ticket -> Destination.Ticket(link.id, InboxScope.of(link))
        is DeepLink.Inbox -> InboxScope.of(link)?.let(Destination::Inbox) ?: Destination.None
        DeepLink.Notifications -> Destination.Notifications
        is DeepLink.Contact -> Destination.Contact(link.id)
        is DeepLink.Company -> Destination.Company(link.id)
        is DeepLink.Article, DeepLink.Kb, is DeepLink.Changelog -> Destination.SectionOnly(Section.KnowledgeBase)
        is DeepLink.Wiki, is DeepLink.Pages -> Destination.SectionOnly(Section.Wiki)
        DeepLink.Reports -> Destination.SectionOnly(Section.Reports)
        is DeepLink.Mail -> Destination.Mail(link.threadId)
    }
}

/** What to do with a link that waits for an account: wait for it to open, open it now, or drop it (no account on that server). */
object PendingLink {
    enum class Decision { Wait, Open, Drop }

    fun decide(target: DeepLink.Target, state: SessionState): Decision {
        val account = target.server?.let { PushPayload.accountFor(target.server, target.workspaceId, state.accounts, state.activeAccountId) }
        if (target.server != null && account == null) return Decision.Drop
        if (state.phase != Phase.Ready) return Decision.Wait
        if (account != null && account.id != state.activeAccountId) return Decision.Wait
        return Decision.Open
    }
}
