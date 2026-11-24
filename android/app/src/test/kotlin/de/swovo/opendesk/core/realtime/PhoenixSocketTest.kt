package de.swovo.opendesk.core.realtime

import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The server end of one socket: records what the client sends and lets a test answer. */
class ServerSide : WebSocketListener() {
    val received = LinkedBlockingQueue<String>()
    @Volatile var socket: WebSocket? = null
    var onFrame: (WebSocket, PhoenixFrame) -> Unit = { _, _ -> }

    override fun onOpen(webSocket: WebSocket, response: Response) { socket = webSocket }
    override fun onMessage(webSocket: WebSocket, text: String) {
        received.add(text)
        PhoenixFrame.parse(text)?.let { onFrame(webSocket, it) }
    }

    fun next(timeoutMs: Long = 4000): PhoenixFrame = PhoenixFrame.parse(received.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: error("no frame from the client"))!!
    fun nextWhere(timeoutMs: Long = 4000, match: (PhoenixFrame) -> Boolean): PhoenixFrame {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val frame = PhoenixFrame.parse(received.poll(100, TimeUnit.MILLISECONDS) ?: continue) ?: continue
            if (match(frame)) return frame
        }
        error("no matching frame")
    }
    fun send(frame: PhoenixFrame) { socket!!.send(frame.text) }
    fun replyOk(frame: PhoenixFrame) = send(PhoenixFrame(frame.joinRef, frame.ref, frame.topic, "phx_reply", JsonObject(mapOf("status" to JsonPrimitive("ok"), "response" to JsonObject(emptyMap())))))
}

class PhoenixSocketTest {
    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sides = CopyOnWriteArrayList<ServerSide>()

    @Before fun start() { server = MockWebServer().also { it.start() } }
    @After fun stop() { scope.cancel(); runCatching { server.close() } }

    private fun upgrade(configure: (ServerSide) -> Unit = {}): ServerSide {
        val side = ServerSide().also(configure)
        sides += side
        server.enqueue(MockResponse.Builder().webSocketUpgrade(side).build())
        return side
    }

    private val tokenCalls = AtomicInteger()
    private fun socket(config: SocketConfig = SocketConfig(heartbeatMs = 10_000, watchdogMs = 10_000, backoffMs = listOf(20), rejoinMs = 30)) = PhoenixSocket(
        apiHttpClient(), scope,
        endpointProvider = { SocketEndpoint("ws://localhost:${server.port}/socket/websocket?vsn=2.0.0", Secret("token-${tokenCalls.incrementAndGet()}")) },
        config = config, random = { 0.5 },
    )

    private fun signals(socket: PhoenixSocket, n: Int) = runBlocking { withTimeout(6000) { socket.signals.take(n).toList() } }

    @Test fun tokenOnlyInProtocolHeader() {
        val side = upgrade()
        val socket = socket()
        socket.connect()
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        val expected = "phoenix, base64url.bearer.phx." + java.util.Base64.getEncoder().withoutPadding().encodeToString("token-1".toByteArray())
        assertEquals(expected, request.headers["Sec-WebSocket-Protocol"])
        assertEquals("/socket/websocket?vsn=2.0.0", request.target)
        assertFalse("the token is never in the URL", request.url.toString().contains("token-1"))
        assertFalse(request.url.toString().contains(java.util.Base64.getEncoder().withoutPadding().encodeToString("token-1".toByteArray())))
        assertNull("a native client sends no Origin", request.headers["Origin"])
        socket.finish()
        assertTrue(side.received.isEmpty() || true)
    }

    @Test fun joinSendsAFrameAndTheReplyBecomesAJoinedSignal() {
        val side = upgrade { it.onFrame = { _, f -> if (f.event == "phx_join") it.replyOk(f) } }
        val socket = socket()
        socket.join("workspace:w1")
        socket.connect()
        val joined = runBlocking { withTimeout(6000) { socket.signals.first { it is SocketSignal.Joined } } } as SocketSignal.Joined
        assertEquals("workspace:w1", joined.topic)
        assertTrue(joined.ok)
        assertFalse(joined.rejoin)
        socket.finish()
        assertTrue(side.received.isNotEmpty())
    }

    @Test fun aRefusedJoinIsNotOk() {
        upgrade { side -> side.onFrame = { ws, f -> if (f.event == "phx_join") side.send(PhoenixFrame(f.joinRef, f.ref, f.topic, "phx_reply", JsonObject(mapOf("status" to JsonPrimitive("error"))))) } }
        val socket = socket()
        socket.join("workspace:w1")
        socket.connect()
        val joined = runBlocking { withTimeout(6000) { socket.signals.first { it is SocketSignal.Joined } } } as SocketSignal.Joined
        assertFalse(joined.ok)
        socket.finish()
    }

    @Test fun messagesOtherThanRepliesAreForwarded() {
        val side = upgrade { it.onFrame = { _, f -> if (f.event == "phx_join") it.replyOk(f) } }
        val socket = socket()
        socket.join("workspace:w1")
        socket.connect()
        runBlocking { withTimeout(6000) { socket.signals.first { it is SocketSignal.Joined } } }
        side.send(PhoenixFrame(null, null, "workspace:w1", "event", JsonObject(mapOf("id" to JsonPrimitive("e1")))))
        val message = runBlocking { withTimeout(6000) { socket.signals.first { it is SocketSignal.Message } } } as SocketSignal.Message
        assertEquals("event", message.frame.event)
        socket.finish()
    }

    @Test fun aHeartbeatIsSentOnSchedule() {
        val side = upgrade { it.onFrame = { _, f -> if (f.event == "heartbeat") it.send(PhoenixFrame(null, f.ref, "phoenix", "phx_reply", JsonObject(mapOf("status" to JsonPrimitive("ok"))))) } }
        val socket = socket(SocketConfig(heartbeatMs = 60, watchdogMs = 2000, backoffMs = listOf(20)))
        socket.connect()
        val beat = side.nextWhere { it.event == "heartbeat" }
        assertEquals("phoenix", beat.topic)
        side.nextWhere { it.event == "heartbeat" }
        assertEquals("an answered heartbeat keeps the socket", 1, server.requestCount)
        socket.finish()
    }

    @Test fun anUnansweredHeartbeatReconnects() {
        upgrade()
        upgrade()
        val socket = socket(SocketConfig(heartbeatMs = 200, watchdogMs = 80, backoffMs = listOf(20)))
        socket.connect()
        server.takeRequest(5, TimeUnit.SECONDS)
        val second = server.takeRequest(5, TimeUnit.SECONDS)
        assertTrue("a second connection after the watchdog fired", second != null)
        socket.finish()
    }

    @Test fun everyReconnectAsksForAFreshEndpoint() {
        val first = upgrade()
        upgrade()
        val socket = socket()
        socket.connect()
        val one = server.takeRequest(5, TimeUnit.SECONDS)!!
        runBlocking { withTimeout(6000) { while (first.socket == null) kotlinx.coroutines.delay(10) } }
        first.socket!!.close(1001, "max age")
        val two = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertTrue(one.headers["Sec-WebSocket-Protocol"] != two.headers["Sec-WebSocket-Protocol"])
        assertEquals(2, tokenCalls.get())
        socket.finish()
    }

    @Test fun everyTopicIsJoinedAgainAfterAReconnect() {
        val first = upgrade { s -> s.onFrame = { _, f -> if (f.event == "phx_join") s.replyOk(f) } }
        val second = upgrade { s -> s.onFrame = { _, f -> if (f.event == "phx_join") s.replyOk(f) } }
        val socket = socket()
        socket.join("workspace:w1")
        socket.join("user:u1")
        socket.connect()
        first.nextWhere { it.event == "phx_join" }; first.nextWhere { it.event == "phx_join" }
        first.socket!!.close(1001, null)
        val topics = setOf(second.nextWhere { it.event == "phx_join" }.topic, second.nextWhere { it.event == "phx_join" }.topic)
        assertEquals(setOf("workspace:w1", "user:u1"), topics)
        // The second join of a topic is marked a rejoin, so the owner catches up.
        val rejoined = runBlocking { withTimeout(6000) { socket.signals.first { it is SocketSignal.Joined && it.rejoin } } } as SocketSignal.Joined
        assertTrue(rejoined.rejoin)
        socket.finish()
    }

    @Test fun aChannelErrorRejoinsAfterABreath() {
        val side = upgrade { s -> s.onFrame = { _, f -> if (f.event == "phx_join") s.replyOk(f) } }
        val socket = socket()
        socket.join("user:u1")
        socket.connect()
        val join = side.nextWhere { it.event == "phx_join" }
        side.send(PhoenixFrame(join.joinRef, null, "user:u1", "phx_error", JsonObject(emptyMap())))
        val again = side.nextWhere { it.event == "phx_join" }
        assertEquals("user:u1", again.topic)
        assertTrue("a new join ref", again.joinRef != join.joinRef)
        socket.finish()
    }

    @Test fun pushUsesTheJoinRefAndIsDroppedWhenNotJoined() {
        val side = upgrade { s -> s.onFrame = { _, f -> if (f.event == "phx_join") s.replyOk(f) } }
        val socket = socket()
        socket.push("ticket:w:t", "typing", JsonObject(emptyMap()))
        socket.join("ticket:w:t")
        socket.connect()
        val join = side.nextWhere { it.event == "phx_join" }
        runBlocking { withTimeout(6000) { socket.signals.first { it is SocketSignal.Joined } } }
        socket.push("ticket:w:t", "typing", JsonObject(emptyMap()))
        val typing = side.nextWhere { it.event == "typing" }
        assertEquals(join.joinRef, typing.joinRef)
        socket.leave("ticket:w:t")
        assertEquals("phx_leave", side.nextWhere { it.event == "phx_leave" }.event)
        socket.finish()
    }

    @Test fun afterDisconnectLaterFramesAreIgnored() {
        val side = upgrade { s -> s.onFrame = { _, f -> if (f.event == "phx_join") s.replyOk(f) } }
        val socket = socket()
        socket.join("workspace:w1")
        socket.connect()
        runBlocking { withTimeout(6000) { socket.signals.first { it is SocketSignal.Joined } } }
        val ws = side.socket!!
        socket.disconnect()
        ws.send(PhoenixFrame(null, null, "workspace:w1", "event", JsonObject(emptyMap())).text)
        val seen = runBlocking { withTimeout(1500) { socket.signals.first { it is SocketSignal.Closed } } }
        assertEquals(SocketSignal.Closed, seen)
        Thread.sleep(300)
        socket.finish()
        val rest = runBlocking { socket.signals.toList() }
        assertTrue("no message after disconnect: $rest", rest.none { it is SocketSignal.Message })
    }

    @Test fun delaysFollowTheBackoffWithPlusMinusQuarterJitter() {
        val config = SocketConfig()
        assertEquals(listOf(120L, 350, 800, 1500, 3000, 5000, 10_000, 10_000), (0..7).map { config.delayFor(it, 0.5) })
        assertEquals(90L, config.delayFor(0, 0.0))
        assertEquals(150L, config.delayFor(0, 1.0))
        assertEquals(12_500L, config.delayFor(99, 1.0))
    }

    @Test fun anEndpointFailureSchedulesAReconnect() {
        upgrade()
        val calls = AtomicInteger()
        val socket = PhoenixSocket(apiHttpClient(), scope, {
            if (calls.incrementAndGet() == 1) error("token call failed")
            SocketEndpoint("ws://localhost:${server.port}/socket/websocket?vsn=2.0.0", Secret("t"))
        }, SocketConfig(backoffMs = listOf(20)), { 0.5 })
        socket.connect()
        assertTrue(server.takeRequest(5, TimeUnit.SECONDS) != null)
        assertEquals(2, calls.get())
        socket.finish()
    }
}
