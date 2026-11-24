package de.swovo.opendesk.core.realtime

import de.swovo.opendesk.core.model.AppNotification
import de.swovo.opendesk.core.model.RealtimeToken
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.FakeClock
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.net.dispatcher
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.net.route
import de.swovo.opendesk.core.net.testApp
import de.swovo.opendesk.core.net.testInstance
import de.swovo.opendesk.core.net.RecordingSlot
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class FakeSocket(val endpoint: suspend () -> SocketEndpoint) : RealtimeSocket {
    private val channel = Channel<SocketSignal>(Channel.UNLIMITED)
    override val signals: Flow<SocketSignal> = channel.receiveAsFlow()
    val joins = CopyOnWriteArrayList<Pair<String, JsonElement>>()
    val leaves = CopyOnWriteArrayList<String>()
    val pushes = CopyOnWriteArrayList<Triple<String, String, JsonElement>>()
    @Volatile var connected = false
    @Volatile var finished = false
    val nudges = AtomicInteger()
    override fun connect() { connected = true }
    override fun disconnect() { connected = false }
    override fun finish() { finished = true; connected = false; channel.close() }
    override fun nudge() { nudges.incrementAndGet() }
    override fun join(topic: String, payload: JsonElement) { joins += topic to payload }
    override fun leave(topic: String) { leaves += topic }
    override fun push(topic: String, event: String, payload: JsonElement) { pushes += Triple(topic, event, payload) }
    fun signal(signal: SocketSignal) { channel.trySend(signal) }
}

class RealtimeServiceTest {
    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val clientScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = FakeClock(1_000_000)
    private lateinit var service: RealtimeService
    private lateinit var client: ApiClient
    private val sockets = CopyOnWriteArrayList<FakeSocket>()
    private val updates = CopyOnWriteArrayList<RealtimeUpdate>()
    private val notifications = CopyOnWriteArrayList<AppNotification>()
    private val membership = AtomicInteger()
    @Volatile private var eventPages: (since: String) -> String = { """{"data":[],"latest_seq":0,"resync":false}""" }
    private val eventRequests = CopyOnWriteArrayList<String>()
    private val typingPosts = AtomicInteger()

    @Before fun start() {
        server = MockWebServer().also { it.start() }
        server.dispatcher = dispatcher { request ->
            when (request.route) {
                "POST /v1/realtime/token" -> json(body = """{"token":"rt-token","url":null}""")
                "GET /v1/events" -> { val since = request.url.queryParameter("since").orEmpty(); eventRequests += "$since:${request.url.queryParameter("limit")}"; json(body = eventPages(since)) }
                else -> if (request.route.endsWith("/typing")) { typingPosts.incrementAndGet(); json(204, "") } else json(404)
            }
        }
        client = ApiClient(testInstance(server), apiHttpClient(), RecordingSlot(), testApp(), clientScope, allowDevHosts = true)
        runBlocking { client.adopt(de.swovo.opendesk.core.net.ApiJson.decodeFromString(de.swovo.opendesk.core.model.AuthResult.serializer(), de.swovo.opendesk.core.net.tokens())) }
        service = RealtimeService(scope, { endpoint -> FakeSocket(endpoint).also { sockets += it } }, clock, allowDevHosts = true)
        service.onNotification = { notifications += it }
        service.onMembershipChanged = { membership.incrementAndGet() }
        clientScope.launch { service.updates.collect { updates += it } }
    }

    @After fun stop() { scope.cancel(); clientScope.cancel(); runCatching { server.close() } }

    private fun begin(workspace: String = "w1", user: String = "u1") { service.start(client, workspace, user); await { sockets.isNotEmpty() && sockets.last().connected } }
    private val fake get() = sockets.last()

    private fun await(timeoutMs: Long = 4000, condition: () -> Boolean) = runBlocking { withTimeout(timeoutMs) { while (!condition()) delay(10) } }
    private fun settle() = runBlocking { delay(150) }

    private fun envelope(seq: Long, id: String = "e$seq", type: String = "ticket.updated", data: JsonObject = JsonObject(emptyMap()), topics: List<String>? = null, ws: String = "w1") = buildJsonObject {
        put("id", id); put("seq", seq); put("workspace_id", ws); put("type", type); put("data", data)
        topics?.let { put("topics", buildJsonArray { it.forEach { t -> add(JsonPrimitive(t)) } }) }
    }

    private fun page(vararg events: JsonObject, latest: Long, resync: Boolean = false) =
        """{"data":[${events.joinToString(",")}],"latest_seq":$latest,"resync":$resync}"""

    private fun deliver(topic: String, event: String, payload: JsonElement) = fake.signal(SocketSignal.Message(PhoenixFrame(null, null, topic, event, payload)))
    private fun joined(topic: String, rejoin: Boolean = false) = fake.signal(SocketSignal.Joined(topic, true, JsonObject(emptyMap()), rejoin))
    private fun applied(): List<Long> = updates.filterIsInstance<RealtimeUpdate.Event>().map { it.envelope.seq }

    // Connecting

    @Test fun startJoinsTheWorkspaceAndUserTopicsAndConnects() {
        begin()
        assertEquals(listOf("workspace:w1", "user:u1"), fake.joins.map { it.first })
        assertEquals(RealtimeService.Status.Connecting, service.status.value)
    }

    @Test fun theEndpointProviderFetchesAFreshTokenAndKeepsItOutOfTheUrl() {
        begin()
        val endpoint = runBlocking { fake.endpoint() }
        assertEquals("ws://localhost:${server.port}/socket/websocket?vsn=2.0.0", endpoint.url)
        assertEquals("phoenix, base64url.bearer.phx." + java.util.Base64.getEncoder().withoutPadding().encodeToString("rt-token".toByteArray()), endpoint.protocolHeader)
        assertFalse(endpoint.url.contains("rt-token"))
        runBlocking { fake.endpoint() }
        assertEquals("a token per connect", 2, server.requestCount)
    }

    @Test fun socketUrlPrefersTheInstanceThenAValidatedTokenUrl() {
        val instance = testInstance(server)
        val token = RealtimeToken(Secret("t"), "wss://gw.example.com/socket")
        assertEquals("wss://gw.example.com/socket/websocket?vsn=2.0.0", service.socketUrl(instance, token))
        assertEquals("a bad token url is ignored", "ws://localhost:${server.port}/socket/websocket?vsn=2.0.0", service.socketUrl(instance, RealtimeToken(Secret("t"), "ws://10.0.0.1/socket")))
        assertEquals("the instance's own gateway wins", "wss://gateway.opendesk.sh/socket/websocket?vsn=2.0.0", service.socketUrl(de.swovo.opendesk.core.instance.Instance.CLOUD, token))
    }

    @Test fun statusFollowsTheSocket() {
        begin()
        fake.signal(SocketSignal.Connecting); fake.signal(SocketSignal.Open)
        await { service.status.value == RealtimeService.Status.Live }
        fake.signal(SocketSignal.Closed)
        await { service.status.value == RealtimeService.Status.Reconnecting }
        fake.signal(SocketSignal.Connecting)
        await { service.status.value == RealtimeService.Status.Reconnecting }
    }

    @Test fun neverOpenedAndClosedIsOffline() {
        begin()
        fake.signal(SocketSignal.Closed)
        await { service.status.value == RealtimeService.Status.Offline }
    }

    @Test fun stopFinishesTheSocketAndClearsEverything() {
        begin()
        service.setActiveTicket("t1", null)
        await { fake.joins.any { it.first == "ticket:w1:t1" } }
        service.stop()
        await { fake.finished }
        await { service.status.value == RealtimeService.Status.Idle }
        assertTrue(service.presence.value.isEmpty())
    }

    @Test fun resumeNudgesTheSocket() {
        begin()
        service.resume()
        await { fake.nudges.get() == 1 }
    }

    // Seq sync

    @Test fun theFirstJoinBaselinesTheSeqThenAppliesEventsInOrder() {
        eventPages = { page(latest = 10) }
        begin()
        joined("workspace:w1")
        await { updates.any { it is RealtimeUpdate.Resync } }
        assertEquals(listOf("0:1"), eventRequests.toList())
        deliver("workspace:w1", "event", envelope(11))
        deliver("workspace:w1", "event", envelope(12))
        await { applied() == listOf(11L, 12L) }
    }

    @Test fun oldAndDuplicateEventsAreDropped() {
        eventPages = { page(latest = 10) }
        begin(); joined("workspace:w1"); await { updates.any { it is RealtimeUpdate.Resync } }
        deliver("workspace:w1", "event", envelope(10, id = "old"))
        deliver("workspace:w1", "event", envelope(11))
        deliver("workspace:w1", "event", envelope(11))
        deliver("workspace:w1", "event", envelope(12, id = "e11"))
        settle()
        assertEquals(listOf(11L), applied())
    }

    @Test fun aGapTriggersACatchUpFromTheLastSeqAndAppliesInOrder() {
        eventPages = { since -> if (since == "0") page(latest = 10) else page(envelope(11), envelope(12), latest = 12) }
        begin(); joined("workspace:w1"); await { updates.any { it is RealtimeUpdate.Resync } }
        deliver("workspace:w1", "event", envelope(13))
        await { applied() == listOf(11L, 12L, 13L) }
        assertTrue(eventRequests.contains("10:null"))
    }

    @Test fun aRetentionGapBroadcastsAResync() {
        eventPages = { since -> if (since == "0") page(latest = 10) else page(latest = 99, resync = true) }
        begin(); joined("workspace:w1"); await { updates.count { it is RealtimeUpdate.Resync } == 1 }
        deliver("workspace:w1", "event", envelope(50))
        await { updates.count { it is RealtimeUpdate.Resync } == 2 }
    }

    @Test fun anUnreachableEventsApiReloadsInsteadOfShowingStaleData() {
        eventPages = { since -> if (since == "0") page(latest = 10) else "not json" }
        begin(); joined("workspace:w1"); await { updates.count { it is RealtimeUpdate.Resync } == 1 }
        deliver("workspace:w1", "event", envelope(30))
        await { updates.count { it is RealtimeUpdate.Resync } == 2 }
    }

    @Test fun aRejoinCatchesUpInsteadOfBaselining() {
        eventPages = { since -> if (since == "0") page(latest = 5) else page(envelope(6), latest = 6) }
        begin(); joined("workspace:w1"); await { updates.any { it is RealtimeUpdate.Resync } }
        joined("workspace:w1", rejoin = true)
        await { applied() == listOf(6L) }
    }

    // Routing

    private fun notification(id: String) = buildJsonObject { put("notification", buildJsonObject { put("id", id); put("type", "assigned") }) }

    @Test fun notificationsOnlyForTheSignedInUser() {
        begin()
        deliver("workspace:w1", "event", envelope(1, type = "notification.created", data = notification("n-everyone")))
        deliver("workspace:w1", "event", envelope(2, type = "notification.created", data = notification("n-mine"), topics = listOf("workspace:w1", "user:u1")))
        deliver("user:u1", "event", envelope(3, id = "e-user", type = "notification.created", data = notification("n-user")))
        deliver("user:u1", "event", envelope(4, id = "e-other", type = "notification.created", data = notification("n-other-ws"), ws = "w2"))
        await { notifications.size == 2 }
        assertEquals(setOf("n-mine", "n-user"), notifications.map { it.id }.toSet())
    }

    @Test fun membershipEventsForMeTriggerAReload() {
        begin()
        deliver("workspace:w1", "event", envelope(1, type = "member.removed", data = buildJsonObject { put("user_id", "u1") }))
        deliver("workspace:w1", "event", envelope(2, type = "member.removed", data = buildJsonObject { put("user_id", "someone-else") }))
        deliver("workspace:w1", "event", envelope(3, type = "member.updated", data = buildJsonObject { put("member", buildJsonObject { put("user", buildJsonObject { put("id", "u1"); put("name", "Me") }); put("role", "admin") }) }))
        deliver("workspace:w1", "event", envelope(4, type = "member.added", data = buildJsonObject { put("member", buildJsonObject { put("user", buildJsonObject { put("id", "u9") }) }) }))
        await { membership.get() == 2 }
        settle()
        assertEquals(2, membership.get())
    }

    @Test fun malformedEnvelopesAreIgnored() {
        begin()
        deliver("workspace:w1", "event", JsonObject(mapOf("nonsense" to JsonPrimitive(1))))
        deliver("workspace:w1", "other", envelope(1))
        settle()
        assertTrue(updates.none { it is RealtimeUpdate.Event })
    }

    // Presence, typing, live

    private fun meta(user: String, state: String, ref: String, name: String = user) = buildJsonObject {
        put("user_id", user); put("name", name); put("state", state); put("phx_ref", ref)
    }

    private fun presenceState(vararg entries: Pair<String, JsonObject>) = buildJsonObject { entries.forEach { (k, m) -> put(k, buildJsonObject { put("metas", buildJsonArray { add(m) }) }) } }

    @Test fun presenceExcludesMeSortsByStateAndMergesDiffs() {
        begin(); service.setActiveTicket("t1", null); await { fake.joins.any { it.first == "ticket:w1:t1" } }
        deliver("ticket:w1:t1", "presence_state", presenceState("u1" to meta("u1", "viewing", "a"), "u2" to meta("u2", "viewing", "b", "Zed"), "u3" to meta("u3", "replying", "c", "Amy")))
        await { service.presence.value["t1"]?.size == 2 }
        assertEquals(listOf("u3", "u2"), service.presence.value["t1"]!!.map { it.userId })
        deliver("ticket:w1:t1", "presence_diff", buildJsonObject {
            put("joins", presenceState("u4" to meta("u4", "idle", "d")))
            put("leaves", presenceState("u2" to meta("u2", "viewing", "b")))
        })
        await { service.presence.value["t1"]?.map { it.userId } == listOf("u3", "u4") }
        deliver("ticket:w1:t1", "presence_diff", buildJsonObject { put("leaves", presenceState("u3" to meta("u3", "replying", "c"), "u4" to meta("u4", "idle", "d"))) })
        await { service.presence.value["t1"] == null }
    }

    @Test fun othersTypingCountsAndExpires() {
        begin(); service.setActiveTicket("t1", null); await { fake.joins.any { it.first == "ticket:w1:t1" } }
        deliver("ticket:w1:t1", "typing", buildJsonObject { put("user_id", "u2"); put("name", "Bea") })
        deliver("ticket:w1:t1", "typing", buildJsonObject { put("user_id", "u1"); put("name", "Me") })
        await { service.typingAgents("t1").size == 1 }
        assertEquals("Bea", service.typingAgents("t1").single().name)
        clock.now += RealtimeService.TYPING_WINDOW_MS + 1
        assertTrue(service.typingAgents("t1").isEmpty())
    }

    @Test fun customerTypingCountsOnlyForTheActiveTicketsOwnContact() {
        begin(); service.setActiveTicket("t1", "c1"); await { fake.joins.any { it.first == "ticket:w1:t1" } }
        deliver("ticket:w1:t1", "customer_typing", buildJsonObject { put("contact_id", "someone-else") })
        settle()
        assertFalse(service.isCustomerTyping("t1"))
        deliver("ticket:w1:t1", "customer_typing", buildJsonObject { put("contact_id", "c1") })
        await { service.isCustomerTyping("t1") }
        clock.now += RealtimeService.TYPING_WINDOW_MS + 1
        assertFalse(service.isCustomerTyping("t1"))
    }

    private fun live(type: String, data: JsonObject) = deliver("ticket:w1:t1", "live", buildJsonObject { put("type", type); put("data", data) })

    @Test fun aLiveReplyIsAssembledAndClearedWhenItsMessageArrives() {
        begin(); service.setActiveTicket("t1", "c1"); await { fake.joins.any { it.first == "ticket:w1:t1" } }
        live("ai.reply.started", buildJsonObject { put("reply_id", "r1"); put("ticket_id", "t1"); put("bot", buildJsonObject { put("name", "Ollie") }) })
        live("ai.reply.delta", buildJsonObject { put("reply_id", "r1"); put("text", "Hello [1]") })
        live("ai.reply.delta", buildJsonObject { put("reply_id", "r1"); put("text", " there") })
        live("ai.reply.tool", buildJsonObject { put("reply_id", "r1"); put("tool", "Search"); put("status", "running") })
        await { service.live.value["t1"]?.runningTool == "Search" }
        val reply = service.live.value["t1"]!!
        assertEquals("Ollie", reply.bot)
        assertEquals("Hello  there", reply.displayText)
        live("ai.reply.tool", buildJsonObject { put("reply_id", "r1"); put("tool", "Search"); put("status", "done") })
        live("ai.reply.ended", buildJsonObject { put("reply_id", "r1"); put("message_id", "m9"); put("handoff", true) })
        await { service.live.value["t1"]?.ended == true }
        assertTrue(service.live.value["t1"]!!.handoff)
        assertNull(service.live.value["t1"]!!.runningTool)
        deliver("workspace:w1", "event", envelope(1, type = "message.created", data = buildJsonObject { put("ticket_id", "t1"); put("message", buildJsonObject { put("id", "m9"); put("ticket_id", "t1") }) }))
        await { service.live.value["t1"] == null }
    }

    @Test fun aLiveReplyEndedWithNothingPostedIsDropped() {
        begin(); service.setActiveTicket("t1", null); await { fake.joins.any { it.first == "ticket:w1:t1" } }
        live("ai.reply.delta", buildJsonObject { put("reply_id", "r1"); put("text", "x") })
        await { service.live.value["t1"] != null }
        live("ai.reply.ended", buildJsonObject { put("reply_id", "r1") })
        await { service.live.value["t1"] == null }
    }

    @Test fun liveEventsForAnotherTicketAreIgnored() {
        begin(); service.setActiveTicket("t1", null); await { fake.joins.any { it.first == "ticket:w1:t1" } }
        live("ai.reply.delta", buildJsonObject { put("reply_id", "r1"); put("ticket_id", "t2"); put("text", "x") })
        settle()
        assertTrue(service.live.value.isEmpty())
    }

    // Ticket topics

    @Test fun theActiveTicketJoinsWithPresenceAndWatchedOnesQuietly() {
        begin()
        service.setActiveTicket("t1", null)
        service.setWatched(listOf("t2", "t3"))
        await { fake.joins.size == 5 }
        val joins = fake.joins.toMap()
        assertEquals("viewing", (joins["ticket:w1:t1"] as JsonObject)["state"]!!.toString().trim('"'))
        assertEquals("true", (joins["ticket:w1:t2"] as JsonObject)["watch"].toString())
        assertEquals("true", (joins["ticket:w1:t3"] as JsonObject)["watch"].toString())
    }

    @Test fun changingTheActiveTicketLeavesTheOldAndJoinsTheNew() {
        begin()
        service.setActiveTicket("t1", null)
        await { fake.joins.any { it.first == "ticket:w1:t1" } }
        service.setActiveTicket("t2", null)
        await { fake.leaves.contains("ticket:w1:t1") && fake.joins.any { it.first == "ticket:w1:t2" } }
        service.setActiveTicket(null, null)
        await { fake.leaves.contains("ticket:w1:t2") }
    }

    @Test fun anActiveTicketAlsoWatchedSwitchesFromWatchToActive() {
        begin()
        service.setWatched(listOf("t1"))
        await { fake.joins.any { it.first == "ticket:w1:t1" } }
        service.setActiveTicket("t1", null)
        await { fake.leaves.contains("ticket:w1:t1") && fake.joins.count { it.first == "ticket:w1:t1" } == 2 }
    }

    @Test fun atMostThirtyTicketsAreWatched() {
        begin()
        service.setWatched((1..45).map { "t$it" })
        await { fake.joins.count { it.first.startsWith("ticket:") } == 30 }
        settle()
        assertEquals(30, fake.joins.count { it.first.startsWith("ticket:") })
    }

    @Test fun joiningATicketSendsItsPresence() {
        begin(); service.setActiveTicket("t1", null)
        await { fake.joins.any { it.first == "ticket:w1:t1" } }
        joined("ticket:w1:t1")
        await { fake.pushes.any { it.first == "ticket:w1:t1" && it.second == "presence" } }
        service.setPresenceState(PresenceState.Replying)
        await { fake.pushes.count { it.second == "presence" } == 2 }
    }

    @Test fun typingIsThrottledAndAlsoTellsTheVisitorOnChat() {
        begin(); service.setActiveTicket("t1", "c1")
        await { fake.joins.any { it.first == "ticket:w1:t1" } }
        service.noteTyping(); service.noteTyping()
        await { fake.pushes.any { it.second == "typing" } }
        await { typingPosts.get() == 1 }
        settle()
        assertEquals("one per 2.5 s", 1, fake.pushes.count { it.second == "typing" })
        clock.now += 2600
        service.noteTyping()
        await { fake.pushes.count { it.second == "typing" } == 2 }
    }
}
