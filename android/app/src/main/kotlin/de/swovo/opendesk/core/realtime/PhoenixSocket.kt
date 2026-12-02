package de.swovo.opendesk.core.realtime

import de.swovo.opendesk.core.support.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/** Heartbeat every 25 s with an 8 s watchdog; reconnects with backoff ±25% (contracts/realtime.md, the iPhone client's values). */
class SocketConfig(
    val heartbeatMs: Long = 25_000,
    val watchdogMs: Long = 8_000,
    val backoffMs: List<Long> = listOf(120, 350, 800, 1500, 3000, 5000, 10_000),
    val rejoinMs: Long = 1_000,
) {
    /** The wait before reconnect number [attempt]; [random] in 0..1 spreads it by ±25%. */
    fun delayFor(attempt: Int, random: Double): Long {
        val base = backoffMs[minOf(attempt, backoffMs.size - 1)].toDouble()
        return (base + base * 0.25 * (2 * random - 1)).toLong()
    }
}

/** What [RealtimeService] needs of a socket; the OkHttp one below is the real one. */
interface RealtimeSocket {
    val signals: Flow<SocketSignal>
    fun connect()
    fun disconnect()
    fun finish()
    fun nudge()
    fun join(topic: String, payload: JsonElement = JsonObject(emptyMap()))
    fun leave(topic: String)
    fun push(topic: String, event: String, payload: JsonElement)
}

/**
 * A Phoenix Channels client over OkHttp's WebSocket. Every (re)connect asks [endpointProvider]
 * for a fresh endpoint (a fresh realtime token), joins every topic again, and a stale socket's
 * callbacks are ignored by generation.
 */
class PhoenixSocket(
    http: OkHttpClient,
    private val scope: CoroutineScope,
    private val endpointProvider: suspend () -> SocketEndpoint,
    private val config: SocketConfig = SocketConfig(),
    private val random: () -> Double = Math::random,
) : RealtimeSocket {
    private class Channel_(val payload: JsonElement, var joinRef: String? = null, var joinedOnce: Boolean = false)

    // No read timeout: the heartbeat, not the transport, decides a socket is dead.
    private val client = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).callTimeout(0, TimeUnit.MILLISECONDS).build()
    private val out = Channel<SocketSignal>(Channel.UNLIMITED)
    override val signals: Flow<SocketSignal> = out.receiveAsFlow()

    private val lock = Any()
    private var socket: WebSocket? = null
    private var generation = 0
    private var running = false
    private var opened = false
    private var refCounter = 0
    private var attempt = 0
    private val channels = mutableMapOf<String, Channel_>()
    private val pendingJoins = mutableMapOf<String, String>()
    private var heartbeatRef: String? = null
    private var heartbeatJob: Job? = null

    private fun emit(signal: SocketSignal) { out.trySend(signal) }

    // MARK: Lifecycle

    override fun connect() {
        synchronized(lock) {
            if (running) return
            running = true
            attempt = 0
        }
        open()
    }

    override fun disconnect() {
        synchronized(lock) {
            running = false
            channels.clear()
            pendingJoins.clear()
            teardownLocked()
        }
        emit(SocketSignal.Closed)
    }

    override fun finish() {
        disconnect()
        out.close()
    }

    /** After the app comes back: check the socket with a heartbeat now, or reconnect at once. */
    override fun nudge() {
        val reopen = synchronized(lock) {
            if (!running) return
            if (socket != null && opened) {
                sendHeartbeatLocked()
                false
            } else {
                attempt = 0
                teardownLocked()
                true
            }
        }
        if (reopen) open()
    }

    private fun open() {
        scope.launch {
            val current = synchronized(lock) {
                if (!running || socket != null) return@launch
                ++generation
            }
            emit(SocketSignal.Connecting)
            val endpoint = try {
                endpointProvider()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                synchronized(lock) { if (current == generation) scheduleReconnectLocked() }
                return@launch
            }
            synchronized(lock) {
                if (!running || current != generation || socket != null) return@launch
                val request = Request.Builder().url(endpoint.url).header("Sec-WebSocket-Protocol", endpoint.protocolHeader).build()
                opened = false
                socket = client.newWebSocket(request, listener(current))
                for (topic in channels.keys.toList()) sendJoinLocked(topic)
                startHeartbeatLocked(current)
            }
        }
    }

    private fun teardownLocked() {
        // Anything still running for the old socket sees a newer generation and stops.
        generation++
        heartbeatJob?.cancel()
        heartbeatJob = null
        heartbeatRef = null
        socket?.close(1001, null)
        socket = null
        opened = false
        pendingJoins.clear()
        channels.values.forEach { it.joinRef = null }
    }

    private fun scheduleReconnectLocked() {
        if (!running) return
        teardownLocked()
        emit(SocketSignal.Closed)
        val wait = config.delayFor(attempt++, random())
        val scheduled = generation
        scope.launch {
            delay(wait)
            val go = synchronized(lock) { scheduled == generation }
            if (go) open()
        }
    }

    // MARK: Channels

    override fun join(topic: String, payload: JsonElement) {
        synchronized(lock) {
            if (channels.containsKey(topic)) return
            channels[topic] = Channel_(payload)
            if (socket != null) sendJoinLocked(topic)
        }
    }

    override fun leave(topic: String) {
        synchronized(lock) {
            val channel = channels.remove(topic) ?: return
            val joinRef = channel.joinRef
            if (socket != null && joinRef != null) sendLocked(PhoenixFrame(joinRef, nextRefLocked(), topic, "phx_leave", JsonObject(emptyMap())))
        }
    }

    override fun push(topic: String, event: String, payload: JsonElement) {
        synchronized(lock) {
            val joinRef = channels[topic]?.joinRef ?: return
            if (socket == null) return
            sendLocked(PhoenixFrame(joinRef, nextRefLocked(), topic, event, payload))
        }
    }

    fun joinedTopics(): Set<String> = synchronized(lock) { channels.keys.toSet() }

    private fun sendJoinLocked(topic: String) {
        val channel = channels[topic] ?: return
        val ref = nextRefLocked()
        channel.joinRef = ref
        pendingJoins[ref] = topic
        sendLocked(PhoenixFrame(ref, ref, topic, "phx_join", channel.payload))
    }

    // MARK: Wire

    private fun nextRefLocked(): String = (++refCounter).toString()

    private fun sendLocked(frame: PhoenixFrame) { socket?.send(frame.text) }

    private fun listener(current: Int) = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(lock) {
                if (current != generation) return
                opened = true
                attempt = 0
            }
            emit(SocketSignal.Open)
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handle(text, current)
        // The server ended it (a socket lives at most MAX_SOCKET_AGE): answer the close and start again.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = dropped(current)
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(current)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(current)
    }

    private fun dropped(current: Int) {
        synchronized(lock) {
            if (current != generation) return
            AppLog.warn(AppLog.Event.SocketClosed)
            scheduleReconnectLocked()
        }
    }

    private fun handle(text: String, current: Int) {
        val frame = PhoenixFrame.parse(text) ?: return
        synchronized(lock) {
            if (current != generation) return
            if (frame.event == "phx_reply") {
                if (frame.topic == "phoenix") {
                    if (frame.ref == heartbeatRef) heartbeatRef = null
                    return
                }
                val topic = frame.ref?.let { pendingJoins.remove(it) } ?: return
                val ok = (frame.payload as? JsonObject)?.get("status")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } == "ok"
                val rejoin = channels[topic]?.joinedOnce ?: false
                if (ok) channels[topic]?.joinedOnce = true
                if (!ok) AppLog.warn(AppLog.Event.SocketJoinRefused)
                emit(SocketSignal.Joined(topic, ok, (frame.payload as? JsonObject)?.get("response") ?: kotlinx.serialization.json.JsonNull, rejoin))
                return
            }
            if (frame.event == "phx_error" || frame.event == "phx_close") {
                // The server dropped the channel: join it again after a breath.
                val topic = frame.topic
                val channel = channels[topic]
                if (channel != null && frame.joinRef == channel.joinRef) {
                    channel.joinRef = null
                    scope.launch {
                        delay(config.rejoinMs)
                        synchronized(lock) {
                            if (socket != null && channels[topic]?.joinRef == null && channels.containsKey(topic)) sendJoinLocked(topic)
                        }
                    }
                }
                return
            }
            emit(SocketSignal.Message(frame))
        }
    }

    // MARK: Heartbeat

    private fun startHeartbeatLocked(current: Int) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (true) {
                delay(config.heartbeatMs)
                synchronized(lock) { if (current == generation && socket != null) sendHeartbeatLocked() }
            }
        }
    }

    private fun sendHeartbeatLocked() {
        val ref = nextRefLocked()
        heartbeatRef = ref
        sendLocked(PhoenixFrame(null, ref, "phoenix", "heartbeat", JsonObject(emptyMap())))
        val current = generation
        scope.launch {
            delay(config.watchdogMs)
            synchronized(lock) {
                if (current == generation && heartbeatRef == ref) {
                    AppLog.warn(AppLog.Event.SocketHeartbeatMissed)
                    scheduleReconnectLocked()
                }
            }
        }
    }
}
