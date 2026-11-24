package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.model.Envelope
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.RecordingSlot
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.net.dispatcher
import de.swovo.opendesk.core.net.json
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class TicketCountsStoreTest {
    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loads = AtomicInteger()
    @Volatile private var mine = 2
    private lateinit var store: TicketCountsStore
    private lateinit var client: ApiClient

    @Before fun start() = runBlocking {
        server = MockWebServer().also { it.start() }
        server.dispatcher = dispatcher { if (it.route == "GET /v1/tickets/counts") { loads.incrementAndGet(); json(body = """{"mine":$mine,"open":9,"on_hold":1,"pending":3}""") } else json(404) }
        client = ApiClient(testInstance(server), apiHttpClient(), RecordingSlot(), testApp(), scope, allowDevHosts = true)
        client.adopt(ApiJson.decodeFromString(AuthResult.serializer(), tokens()))
        store = TicketCountsStore(scope, debounceMs = 20)
    }

    @After fun stop() { scope.cancel(); runCatching { server.close() } }

    private fun await(c: () -> Boolean) = runBlocking { withTimeout(4000) { while (!c()) delay(10) } }
    private fun event(type: String) = RealtimeUpdate.Event(Envelope(id = type, seq = 1, workspaceId = "w", type = type))

    @Test fun loadsTheCountsOnStart() {
        store.start(client)
        await { store.state.value.counts != null }
        assertEquals(2, store.state.value.counts!!.mine)
        assertEquals(1, loads.get())
    }

    @Test fun aTicketEventReloadsOnceEvenForABurst() {
        store.start(client); await { store.state.value.loadedOnce }
        mine = 5
        repeat(5) { store.handle(event("ticket.updated")) }
        await { store.state.value.counts?.mine == 5 }
        runBlocking { delay(150) }
        assertEquals("a burst is one reload", 2, loads.get())
    }

    @Test fun aResyncReloads() {
        store.start(client); await { store.state.value.loadedOnce }
        mine = 7
        store.handle(RealtimeUpdate.Resync)
        await { store.state.value.counts?.mine == 7 }
    }

    @Test fun otherEventsLeaveTheCountsAlone() {
        store.start(client); await { store.state.value.loadedOnce }
        for (type in listOf("contact.updated", "notification.created", "kb.article.updated", "member.added")) store.handle(event(type))
        runBlocking { delay(150) }
        assertEquals(1, loads.get())
    }

    @Test fun stopForgetsEverythingAndIgnoresLaterEvents() {
        store.start(client); await { store.state.value.loadedOnce }
        store.stop()
        assertNull(store.state.value.counts)
        store.handle(event("ticket.created"))
        runBlocking { delay(150) }
        assertEquals(1, loads.get())
    }

    @Test fun aFailureShowsAMessageAndKeepsTheLastCounts() {
        store.start(client); await { store.state.value.loadedOnce }
        server.dispatcher = dispatcher { json(500, """{"detail":"boom"}""") }
        store.handle(event("ticket.updated"))
        await { store.state.value.error != null }
        assertEquals("boom", store.state.value.error)
        assertEquals(2, store.state.value.counts?.mine)
    }
}
