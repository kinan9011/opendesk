package de.swovo.opendesk.core.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkTest {
    private val hosts = setOf("app.opendesk.sh", "desk.acme.com")

    @Test fun ticketsAndLists() {
        assertEquals(DeepLink.Ticket("t1", "/inbox/mine"), DeepLink.parse("/inbox/mine/t1"))
        assertEquals(DeepLink.Ticket("t1", "/views/v9"), DeepLink.parse("/views/v9/t1"))
        assertEquals(DeepLink.Ticket("t1", "/teams/mine"), DeepLink.parse("/teams/mine/t1?tab=open"))
        assertEquals(DeepLink.Inbox("/inbox/mine", emptyMap()), DeepLink.parse("/inbox"))
        assertEquals(DeepLink.Inbox("/inbox/open", emptyMap()), DeepLink.parse("/inbox/open"))
        assertEquals(DeepLink.Inbox("/inbox/unassigned", mapOf("mailbox" to "m1")), DeepLink.parse("/inbox/unassigned?mailbox=m1"))
        assertEquals(DeepLink.Inbox("/views/v9", emptyMap()), DeepLink.parse("/views/v9"))
        assertNull(DeepLink.parse("/views"))
        assertNull(DeepLink.parse("/teams"))
    }

    @Test fun otherAreas() {
        assertEquals(DeepLink.Notifications, DeepLink.parse("/notifications"))
        assertEquals(DeepLink.Contact("c1"), DeepLink.parse("/contacts/c1"))
        assertEquals(DeepLink.Contact(null), DeepLink.parse("/contacts"))
        assertEquals(DeepLink.Company("co1"), DeepLink.parse("/companies/co1"))
        assertEquals(DeepLink.Mail("th1"), DeepLink.parse("/mail/box/th1"))
        assertEquals(DeepLink.Mail(null), DeepLink.parse("/mail/box"))
        assertEquals(DeepLink.Article("a1"), DeepLink.parse("/kb/articles/a1"))
        assertEquals(DeepLink.Changelog("e1"), DeepLink.parse("/kb/changelog/e1"))
        assertEquals(DeepLink.Changelog(null), DeepLink.parse("/kb/changelog"))
        assertEquals(DeepLink.Kb, DeepLink.parse("/kb"))
        assertEquals(DeepLink.Wiki("p1", null), DeepLink.parse("/wiki/p1"))
        assertEquals(DeepLink.Wiki(null, "trash"), DeepLink.parse("/wiki/trash"))
        assertEquals(DeepLink.Pages(null, "space:team1"), DeepLink.parse("/pages?space=team1"))
        assertEquals(DeepLink.Pages("p2", null), DeepLink.parse("/pages/p2"))
        assertEquals(DeepLink.Reports, DeepLink.parse("/reports"))
        assertNull(DeepLink.parse("/settings/account"))
        assertNull(DeepLink.parse(""))
        assertNull(DeepLink.parse("/"))
    }

    @Test fun percentEscapesInPathSegmentsAreDecoded() {
        // Escapes are decoded; the decoded id must then still be a plain id (a space is not: see DeepLinkIdsTest).
        assertEquals(DeepLink.Ticket("a-b", "/inbox/mine"), DeepLink.parse("/inbox/mine/a%2Db"))
        assertNull(DeepLink.parse("/inbox/mine/a%20b"))
    }

    @Test fun openLinksCarryServerAndWorkspace() {
        val target = DeepLink.parse("opendesk://open?path=/inbox/mine/t1&server=https://api.opendesk.sh&workspace=w1", hosts)!!
        assertEquals(DeepLink.Ticket("t1", "/inbox/mine"), target.link)
        assertEquals("https://api.opendesk.sh", target.server)
        assertEquals("w1", target.workspaceId)
        assertEquals(DeepLink.Notifications, DeepLink.parse("opendesk://open?path=%2Fnotifications", hosts)!!.link)
    }

    @Test fun onlyTheRegisteredOpendeskShapeIsAccepted() {
        for (bad in listOf(
            "opendesk://auth/callback?code=a", "opendesk://evil?path=/inbox", "opendesk://open", "opendesk://open?path=/nowhere", "opendesk://user@open?path=/inbox",
            "opendesk://open:99?path=/inbox", "opendesk://open?path=/inbox#f", "opendesk:open?path=/inbox", "OPENDESK2://open?path=/inbox",
        )) assertNull(bad, DeepLink.parse(bad, hosts))
    }

    @Test fun appLinksOnlyForAKnownInstance() {
        assertEquals(DeepLink.Ticket("t1", "/inbox/mine"), DeepLink.parse("https://app.opendesk.sh/inbox/mine/t1", hosts)!!.link)
        assertEquals(DeepLink.Ticket("t1", "/inbox/mine"), DeepLink.parse("https://DESK.acme.com/inbox/mine/t1", hosts)!!.link)
        assertEquals(DeepLink.Inbox("/inbox/unassigned", mapOf("mailbox" to "m")), DeepLink.parse("https://desk.acme.com/inbox/unassigned?mailbox=m", hosts)!!.link)
        for (bad in listOf(
            "https://evil.example/inbox/mine/t1", "http://app.opendesk.sh/inbox/mine/t1", "https://app.opendesk.sh.evil.example/inbox/mine/t1",
            "https://user@app.opendesk.sh/inbox/mine/t1", "https://app.opendesk.sh/inbox/mine/t1#x", "https://app.opendesk.sh/unknown-page", "javascript:alert(1)",
            "intent://app.opendesk.sh/inbox#Intent;scheme=https;end", "file:///etc/passwd", "content://x/y", "",
        )) assertNull(bad, DeepLink.parse(bad, hosts))
        assertNull("no known instance, no links", DeepLink.parse("https://app.opendesk.sh/inbox/mine/t1", emptySet()))
    }
}
