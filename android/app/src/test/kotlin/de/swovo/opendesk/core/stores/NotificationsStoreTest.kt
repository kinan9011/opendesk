package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.AppNotification
import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.model.Membership
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.Workspace
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.RecordingSlot
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.net.dispatcher
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.route
import de.swovo.opendesk.core.net.testApp
import de.swovo.opendesk.core.net.testInstance
import de.swovo.opendesk.core.net.tokens
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class NotificationsStoreTest {
    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var store: NotificationsStore
    private lateinit var client: ApiClient
    private val requests = CopyOnWriteArrayList<String>()
    private val badges = CopyOnWriteArrayList<Int>()

    private fun n(id: String, read: Boolean = false, ticket: String? = null) =
        """{"id":"$id","type":"customer_replied","read_at":${if (read) "\"x\"" else "null"},"created_at":"2026-01-01T00:00:00Z"${ticket?.let { ""","ticket":{"id":"$it","number":1,"subject":"s"}""" } ?: ""},"data":{"contact":{"name":"Ada"}}}"""

    @Volatile private var all = listOf(n("a"), n("b", read = true), n("c", ticket = "t1"))
    @Volatile private var otherWorkspaceUnread = 2

    @Before fun start() = runBlocking {
        server = MockWebServer().also { it.start() }
        server.dispatcher = dispatcher { request ->
            requests += request.route + "|" + request.url.query.orEmpty() + "|" + (request.headers["OD-Workspace"] ?: "")
            when {
                request.route == "GET /v1/notifications" && request.headers["OD-Workspace"] == "w2" -> json(body = """{"data":[${(1..otherWorkspaceUnread).joinToString(",") { n("o$it") }}]}""")
                request.route == "GET /v1/notifications" && request.url.queryParameter("unread") == "true" -> json(body = """{"data":[${all.filter { !it.contains("\"read_at\":\"x\"") }.joinToString(",")}]}""")
                request.route == "GET /v1/notifications" && request.url.queryParameter("cursor") == "c1" -> json(body = """{"data":[${n("d")}],"next_cursor":null}""")
                request.route == "GET /v1/notifications" -> json(body = """{"data":[${all.joinToString(",")}],"next_cursor":"c1"}""")
                request.route == "POST /v1/notifications/read" -> json(204, "")
                else -> json(404)
            }
        }
        client = ApiClient(testInstance(server), apiHttpClient(), RecordingSlot(), testApp(), scope, allowDevHosts = true)
        client.adopt(ApiJson.decodeFromString(AuthResult.serializer(), tokens()))
        store = NotificationsStore(scope, debounceMs = 20).also { it.onBadge = { b -> badges += b } }
    }

    @After fun stop() { scope.cancel(); runCatching { server.close() } }

    private val memberships = listOf(Membership(Workspace("w1", "One"), Role.Agent), Membership(Workspace("w2", "Two"), Role.Agent))

    private fun begin() { store.start(client, "w1", memberships); await { store.state.value.loadedOnce && store.state.value.badge > 0 } }
    private fun await(timeoutMs: Long = 4000, c: () -> Boolean) = runBlocking { withTimeout(timeoutMs) { while (!c()) delay(10) } }

    @Test fun loadsItemsAndCountsUnreadHereAndAcrossWorkspaces() {
        begin()
        val s = store.state.value
        assertEquals(listOf("a", "b", "c"), s.items.map { it.id })
        assertEquals(2, s.unread)
        assertEquals("unread here plus the other workspace's", 4, s.badge)
        assertEquals(4, badges.last())
        assertTrue(requests.any { it.endsWith("|w2") })
    }

    @Test fun loadMoreAppendsWithoutDuplicates() {
        begin()
        runBlocking { store.loadMore() }
        assertEquals(listOf("a", "b", "c", "d"), store.state.value.items.map { it.id })
        assertEquals(null, store.state.value.nextCursor)
    }

    @Test fun markReadIsShownAtOnceAndSentToTheServer() {
        begin()
        val item = store.state.value.items.first { it.id == "a" }
        runBlocking { store.markRead(item) }
        assertFalse(store.state.value.items.first { it.id == "a" }.isUnread)
        assertEquals(1, store.state.value.unread)
        assertTrue(requests.any { it.startsWith("POST /v1/notifications/read") })
        // A read one is not sent again.
        val sent = requests.count { it.startsWith("POST /v1/notifications/read") }
        runBlocking { store.markRead(store.state.value.items.first { it.id == "a" }) }
        assertEquals(sent, requests.count { it.startsWith("POST /v1/notifications/read") })
    }

    @Test fun markReadByTicketReadsOnlyThatTicketsNotifications() {
        begin()
        runBlocking { store.markRead("t1") }
        val items = store.state.value.items.associateBy { it.id }
        assertFalse(items.getValue("c").isUnread)
        assertTrue(items.getValue("a").isUnread)
    }

    @Test fun markAllReadClearsTheUnreadListInUnreadOnlyMode() {
        begin()
        store.setUnreadOnly(true)
        await { store.state.value.unreadOnly && store.state.value.items.size == 2 }
        runBlocking { store.markAllRead() }
        assertTrue(store.state.value.items.isEmpty())
        assertEquals(0, store.state.value.unread)
    }

    @Test fun aRealtimeNotificationIsPrependedOnceAndCounted() {
        begin()
        val incoming = ApiJson.decodeFromString(AppNotification.serializer(), n("new"))
        val before = store.state.value.unread
        store.received(incoming)
        store.received(incoming)
        assertEquals("new", store.state.value.items.first().id)
        assertEquals(before + 1, store.state.value.unread)
        assertEquals(1, store.state.value.items.count { it.id == "new" })
    }

    @Test fun aResyncReloads() {
        begin()
        all = listOf(n("z"))
        store.handle(RealtimeUpdate.Resync)
        await { store.state.value.items.map { it.id } == listOf("z") }
    }

    @Test fun stopClearsEverythingAndTheBadge() {
        begin()
        store.stop()
        assertEquals(NotificationsState(), store.state.value)
        assertEquals(0, badges.last())
    }

    @Test fun aFailedLoadShowsAMessageNotAnException() {
        server.dispatcher = dispatcher { json(500, """{"detail":"boom"}""") }
        store.start(client, "w1", memberships)
        await { store.state.value.error != null }
        assertEquals("boom", store.state.value.error)
    }

    // The notification model

    private fun title(type: String, data: String = "{}") = ApiJson.decodeFromString(AppNotification.serializer(), """{"id":"x","type":"$type","data":$data}""").title

    @Test fun titlesFollowTheWebsWords() {
        assertEquals("Ada replied", title("customer_replied", """{"contact":{"name":"Ada"}}"""))
        assertEquals("The customer replied", title("customer_replied"))
        assertEquals("Grace assigned you a ticket", title("assigned", """{"actor":{"name":"Grace"}}"""))
        assertEquals("New ticket from Ada", title("new_ticket", """{"contact":{"name":"Ada"}}"""))
        assertEquals("Your Zendesk import needs new credentials", title("import_finished", """{"source_name":"Zendesk","status":"needs_credentials"}"""))
        assertEquals("Your AI provider account is out of funds", title("ai_key_failed", """{"reason":"no_funds"}"""))
        assertEquals("Bo joined the private team Core and can now see its tickets", title("team_joined", """{"user":{"name":"Bo"},"team":{"name":"Core","private":true}}"""))
        assertEquals("Someone replied to your comment", title("collab_mention", """{"reply_to":"c1"}"""))
        assertEquals("Reminder: Review", title("wiki_reminder", """{"label":"Review"}"""))
        assertEquals("Notification", title("something_new"))
    }

    @Test fun anUnknownKindStaysReadable() {
        val item = ApiJson.decodeFromString(AppNotification.serializer(), """{"id":"x","type":"future_kind","unknown":1}""")
        assertEquals(null, item.kind)
        assertTrue(item.isUnread)
        assertEquals(null, item.preview)
    }

    @Test fun supportChannelPreviewUsesItsDetail() {
        val item = ApiJson.decodeFromString(AppNotification.serializer(), """{"id":"x","type":"support_channel_unhealthy","data":{"detail":"Token expired"}}""")
        assertEquals("Token expired", item.preview)
    }
}
