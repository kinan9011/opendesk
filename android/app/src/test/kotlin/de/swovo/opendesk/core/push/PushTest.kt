package de.swovo.opendesk.core.push

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.Me
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.support.DeepLink
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushPayloadTest {
    private fun data(vararg pairs: Pair<String, String?>) = mapOf(*pairs)

    @Test fun parsesAnAlert() {
        val p = PushPayload.fromData(data("v" to "1", "kind" to "alert", "server" to "https://api.opendesk.sh", "type" to "customer_replied", "badge" to "3",
            "workspace_id" to "w1", "notification_id" to "n1", "ticket_id" to "t1", "ticket_number" to "1234"))!!
        assertEquals("customer_replied", p.type)
        assertEquals("t1", p.ticketId)
        assertEquals(1234, p.ticketNumber)
        assertEquals(3, p.badge)
        assertEquals(DeepLink.Target(DeepLink.Ticket("t1", null), "https://api.opendesk.sh", "w1"), p.target)
    }

    @Test fun aBadgeUpdateAndAWorkspaceAlert() {
        assertEquals("badge", PushPayload.fromData(data("kind" to "badge", "badge" to "0"))!!.kind)
        assertEquals(DeepLink.Notifications, PushPayload.fromData(data("kind" to "alert", "type" to "ai_balance_low", "workspace_id" to "w1"))!!.target.link)
    }

    @Test fun notOursOrMalformedIsDroppedAndIdsStayPlain() {
        assertNull(PushPayload.fromData(emptyMap()))
        assertNull(PushPayload.fromData(data("kind" to "weird")))
        val p = PushPayload.fromData(data("kind" to "alert", "ticket_id" to "../../etc", "workspace_id" to "w 1", "notification_id" to "x".repeat(65), "type" to "Bad Type", "server" to "https://api.opendesk.sh"))!!
        assertNull(p.ticketId); assertNull(p.workspaceId); assertNull(p.notificationId); assertNull(p.type)
        assertEquals(DeepLink.Notifications, p.target.link)
    }

    @Test fun serverComparedByOrigin() {
        val instance = Instance.CLOUD
        assertTrue(PushPayload.fromServer("https://api.opendesk.sh", instance))
        assertTrue(PushPayload.fromServer("https://API.opendesk.sh/", instance))
        assertTrue(PushPayload.fromServer("https://api.opendesk.sh/v1/x?y", instance))
        assertTrue("no server named", PushPayload.fromServer(null, instance))
        assertFalse(PushPayload.fromServer("https://api.opendesk.sh:8443", instance))
        assertFalse(PushPayload.fromServer("http://api.opendesk.sh", instance))
        assertFalse(PushPayload.fromServer("https://evil.example", instance))
        assertFalse(PushPayload.fromServer("not a url", instance))
    }

    private fun account(server: String, id: String, workspaces: List<String> = listOf("w1"), device: String? = null): DeviceAccount {
        val instance = Instance("https://app.$server".toHttpUrl(), "https://api.$server".toHttpUrl())
        return DeviceAccount.from(instance, Me(User(id, "$id@x.co", id), workspaces.map { de.swovo.opendesk.core.model.Membership(de.swovo.opendesk.core.model.Workspace(it, it)) })).copy(deviceId = device)
    }

    private fun alert(server: String?, workspace: String?) = PushPayload(1, "alert", server, workspace, "n", "t", 1, "assigned", null)

    @Test fun theAccountAPushIsFor() {
        val a = account("one.test", "a"); val b = account("one.test", "b", listOf("w2")); val c = account("two.test", "c")
        val all = listOf(a, b, c)
        assertEquals("only one account on that server", c, PushPayload.accountFor(alert("https://api.two.test", "w1"), all, a.id))
        assertEquals("narrowed by workspace", b, PushPayload.accountFor(alert("https://api.one.test", "w2"), all, a.id))
        assertNull("a server this phone has no account on", PushPayload.accountFor(alert("https://api.other.test", "w1"), all, a.id))
    }

    @Test fun whereSeveralShareTheWorkspaceThePushDeviceOwnerThenTheOpenAccountWins() {
        val a = account("one.test", "a"); val b = account("one.test", "b", device = "d1")
        assertEquals(b, PushPayload.accountFor(alert("https://api.one.test", "w1"), listOf(a, b), a.id))
        val noOwner = listOf(a, account("one.test", "b"))
        assertEquals(a, PushPayload.accountFor(alert("https://api.one.test", "w1"), noOwner, a.id))
        assertEquals(noOwner[1], PushPayload.accountFor(alert("https://api.one.test", "w1"), noOwner, noOwner[1].id))
    }

    @Test fun aWorkspaceNobodyKnowsFallsBackToTheServersAccounts() {
        val a = account("one.test", "a")
        assertEquals(a, PushPayload.accountFor(alert("https://api.one.test", "w-unknown"), listOf(a), null))
    }

    @Test fun theTapLinkIsTheAppsOwnDeepLinkShape() {
        val payload = alert("https://api.opendesk.sh", "w1")
        val target = DeepLink.parse(PushLinks.open(payload), setOf("app.opendesk.sh"))!!
        assertEquals(DeepLink.Ticket("t", "/inbox/mine"), target.link)
        assertEquals("https://api.opendesk.sh", target.server)
        assertEquals("w1", target.workspaceId)
        val alertOnly = PushPayload(1, "alert", null, null, "n", null, null, "ai_balance_low", null)
        assertEquals(DeepLink.Notifications, DeepLink.parse(PushLinks.open(alertOnly), emptySet())!!.link)
    }

    @Test fun digestsAreShortAndStable() {
        assertEquals(24, PushManager.digest("token").length)
        assertEquals(PushManager.digest("token"), PushManager.digest("token"))
        assertTrue(PushManager.digest("a") != PushManager.digest("b"))
        assertFalse(PushManager.digest("secret-token").contains("secret"))
    }

    @Test fun aCollabAlertOpensItsConversationAndAnyOtherWithoutATicketTheList() {
        val data = mapOf("v" to "1", "kind" to "alert", "type" to "collab_mention", "thread_id" to "th-1", "workspace_id" to "w1")
        val mention = PushPayload.fromData(data)!!
        assertEquals("th-1", mention.threadId)
        assertEquals("/mail/all/th-1", PushLinks.path(mention))
        assertEquals(DeepLink.Mail("th-1"), mention.target.link)
        assertEquals("/mail/assigned/th-1", PushLinks.path(PushPayload.fromData(data + ("type" to "collab_assigned"))!!))
        val other = PushPayload.fromData(data + ("type" to "ai_balance_low"))!!
        assertEquals("a thread id outside a Collab alert is ignored", "/notifications", PushLinks.path(other))
        assertEquals("a ticket wins", "/inbox/mine/t1", PushLinks.path(PushPayload.fromData(data + ("ticket_id" to "t1"))!!))
        assertNull("a malformed id is dropped", PushPayload.fromData(data + ("thread_id" to "a b/c"))!!.threadId)
    }
}
