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
    /** The knowledge base home, an article, or the changelog (one entry, or its list). */
    data object Kb : Destination
    data class Article(val id: String) : Destination
    data class Changelog(val id: String?) : Destination
    /** A wiki or Pages page, or a place of the tree (`trash`, `templates`, `graph`, `tags`, `space:<team>`), with the comment thread to open. */
    data class WikiPage(val area: de.swovo.opendesk.core.model.WikiArea?, val id: String?, val place: String?, val threadId: String? = null) : Destination
    data object Reports : Destination
    /** A settings page (its catalog id) and the record on it, if the link named one. */
    data class Settings(val pageId: String, val recordId: String?) : Destination
    /** A section whose screens are not a record of their own: it opens on its own page. */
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
        is DeepLink.Article -> Destination.Article(link.id)
        DeepLink.Kb -> Destination.Kb
        is DeepLink.Changelog -> Destination.Changelog(link.id)
        is DeepLink.Wiki -> Destination.WikiPage(de.swovo.opendesk.core.model.WikiArea.Wiki, link.id, link.place)
        is DeepLink.Pages -> Destination.WikiPage(de.swovo.opendesk.core.model.WikiArea.Pages, link.id, link.place)
        DeepLink.Reports -> Destination.Reports
        is DeepLink.Settings -> Destination.Settings(link.pageId, link.recordId)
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

/**
 * What a link, a push or a notification asked the knowledge screens to show. It lives in the app container, not in a store, so the restart that
 * follows a switch of workspace keeps it; it is stamped with the workspace it was made for and consumed once, by the screen that shows it,
 * only while that workspace is the open one.
 */
data class KnowledgeRequest(val workspaceId: String, val destination: Destination) {
    fun forWorkspace(open: String?): Boolean = open != null && open == workspaceId
}

/** The section that shows a knowledge destination (the knowledge base, the wiki and Pages, reports), or null for any other. */
fun Destination.knowledgeSection(): Section? = when (this) {
    Destination.Kb, is Destination.Article, is Destination.Changelog -> Section.KnowledgeBase
    is Destination.WikiPage -> Section.Wiki
    Destination.Reports -> Section.Reports
    else -> null
}
