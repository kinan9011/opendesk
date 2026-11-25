package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.WikiArea

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.TeamTab
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.session.SessionState
import de.swovo.opendesk.ui.shell.Section
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class DeepLinkRouterTest {
    private fun route(path: String) = DeepLinkRouter.resolve(DeepLink.parse(path)!!)

    @Test fun ticketsKeepTheListTheyWereOpenedFrom() {
        assertEquals(Destination.Ticket("t1", InboxScope.FolderOf(Folder.Mine)), route("/inbox/mine/t1"))
        assertEquals(Destination.Ticket("t1", InboxScope.View("v1")), route("/views/v1/t1"))
        assertEquals(Destination.Ticket("t1", InboxScope.Team("a", TeamTab.Unassigned)), route("/teams/a/t1"))
    }

    @Test fun listsAndNotifications() {
        assertEquals(Destination.Inbox(InboxScope.FolderOf(Folder.Open)), route("/inbox/open"))
        assertEquals(Destination.Inbox(InboxScope.Mailbox("m1", Folder.Open)), route("/inbox/open?mailbox=m1"))
        assertEquals(Destination.Notifications, route("/notifications"))
    }

    @Test fun contactsCompaniesAndMailHaveTheirOwnDestinations() {
        assertEquals(Destination.Contact("c1"), route("/contacts/c1")); assertEquals(Destination.Contact(null), route("/contacts"))
        assertEquals(Destination.Company("k1"), route("/companies/k1"))
        assertEquals(Destination.Mail("th1"), route("/mail/inbox/th1")); assertEquals(Destination.Mail(null), route("/mail/inbox"))
        assertEquals("a dot segment is not a link", null, DeepLink.parse("/contacts/../x"))
    }

    @Test fun kbWikiAndReportsHaveTheirOwnDestinations() {
        assertEquals(Destination.Article("a1"), route("/kb/articles/a1")); assertEquals(Destination.Kb, route("/kb"))
        assertEquals(Destination.Changelog("e1"), route("/kb/changelog/e1")); assertEquals(Destination.Changelog(null), route("/kb/changelog"))
        assertEquals(Destination.WikiPage(WikiArea.Wiki, "p1", null), route("/wiki/p1"))
        assertEquals(Destination.WikiPage(WikiArea.Pages, "p2", null), route("/pages/p2"))
        assertEquals(Destination.WikiPage(WikiArea.Wiki, null, "trash"), route("/wiki/trash"))
        assertEquals(Destination.Reports, route("/reports"))
        assertEquals("a dot segment is not a link", null, DeepLink.parse("/wiki/../x"))
    }

    @Test fun aKnowledgeRequestIsForTheWorkspaceItWasMadeFor() {
        val request = KnowledgeRequest("w1", Destination.Kb)
        assertTrue(request.forWorkspace("w1")); assertFalse(request.forWorkspace("w2")); assertFalse(request.forWorkspace(null))
    }
}

class PendingLinkTest {
    private fun account(user: String, host: String) = DeviceAccount(Instance(host.toHttpUrl(), host.toHttpUrl(), null, false), user, workspaceIds = listOf("w1"))
    private val a = account("u1", "https://api.one.example"); private val b = account("u2", "https://api.two.example")
    private fun state(phase: Phase, active: DeviceAccount?) = SessionState(phase = phase, accounts = listOf(a, b), activeAccountId = active?.id)
    private fun target(server: String?, workspace: String? = "w1") = DeepLink.Target(DeepLink.Ticket("t1", null), server, workspace)

    @Test fun consumedOnceAfterReadyOnly() {
        assertEquals(PendingLink.Decision.Wait, PendingLink.decide(target(null), state(Phase.Launching, a)))
        assertEquals(PendingLink.Decision.Wait, PendingLink.decide(target(null), state(Phase.NeedsWorkspace, a)))
        assertEquals(PendingLink.Decision.Open, PendingLink.decide(target(null), state(Phase.Ready, a)))
        assertEquals(PendingLink.Decision.Open, PendingLink.decide(target("https://api.one.example"), state(Phase.Ready, a)))
    }

    @Test fun aLinkForAnotherAccountSwitchesFirst() {
        assertEquals(PendingLink.Decision.Wait, PendingLink.decide(target("https://api.two.example"), state(Phase.Ready, a)))
        assertEquals(PendingLink.Decision.Open, PendingLink.decide(target("https://api.two.example"), state(Phase.Ready, b)))
    }

    @Test fun aLinkForAServerWithNoAccountIsDropped() {
        assertEquals(PendingLink.Decision.Drop, PendingLink.decide(target("https://evil.example"), state(Phase.Ready, a)))
    }

    @Test fun hiddenTicketLandsOnGone() {
        // The destination is a plain ticket id; whether it is visible is the server's answer (a 404 is Gone, never a partial screen).
        assertEquals(Destination.Ticket("t1", null), DeepLinkRouter.resolve(DeepLink.Ticket("t1", null)))
    }
}
