package de.swovo.opendesk.core.realtime

import de.swovo.opendesk.BuildConfig
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.instance.InstanceUrl
import de.swovo.opendesk.core.model.AppNotification
import de.swovo.opendesk.core.model.Envelope
import de.swovo.opendesk.core.model.EventsPage
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.RealtimeToken
import de.swovo.opendesk.core.model.array
import de.swovo.opendesk.core.model.bool
import de.swovo.opendesk.core.model.get
import de.swovo.opendesk.core.model.obj
import de.swovo.opendesk.core.model.string
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.support.Clock
import de.swovo.opendesk.core.support.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What a screen hears from realtime. */
sealed interface RealtimeUpdate {
    data class Event(val envelope: Envelope) : RealtimeUpdate
    /** Events were lost beyond retention (or the events API was unreachable): reload everything. */
    data object Resync : RealtimeUpdate
}

enum class PresenceState(val rank: Int, val wire: String) { Replying(2, "replying"), Viewing(1, "viewing"), Idle(0, "idle") }

data class PresenceViewer(val userId: String, val name: String, val avatar: String?, val state: PresenceState)
data class TypingAgent(val userId: String, val name: String, val atMs: Long)

/** The AI writing a chat reply as its bot, as it streams (contracts/realtime.md "Live events"). Never stored. */
data class LiveReply(
    val replyId: String,
    val ticketId: String,
    val bot: String = "",
    val text: String = "",
    val tools: List<Tool> = emptyList(),
    val messageId: String? = null,
    val handoff: Boolean = false,
    val ended: Boolean = false,
    val atMs: Long = 0,
) {
    data class Tool(val name: String, val status: String)

    /** Markdown so far, without `[n]` citation markers. */
    val displayText: String get() = text.replace(Regex("""\[\d+]"""), "")
    val runningTool: String? get() = tools.lastOrNull { it.status == "running" }?.name
}

/**
 * One socket per signed-in workspace: `workspace:<wid>` and `user:<uid>` for events (kept
 * contiguous by seq), and `ticket:<wid>:<id>` for presence, typing and Ollie's live replies on
 * the open ticket, plus quiet watches on the tickets visible in the list. All of its work runs on
 * [scope], which must run one task at a time (a single-threaded dispatcher).
 */
class RealtimeService(
    private val scope: CoroutineScope,
    private val socketFactory: (endpoint: suspend () -> SocketEndpoint) -> RealtimeSocket,
    private val clock: Clock = SystemClock,
    private val allowDevHosts: Boolean = BuildConfig.DEBUG,
) {
    enum class Status { Idle, Connecting, Live, Reconnecting, Offline }

    private val mutableStatus = MutableStateFlow(Status.Idle)
    val status: StateFlow<Status> = mutableStatus.asStateFlow()
    private val mutablePresence = MutableStateFlow<Map<String, List<PresenceViewer>>>(emptyMap())
    val presence: StateFlow<Map<String, List<PresenceViewer>>> = mutablePresence.asStateFlow()
    private val mutableTyping = MutableStateFlow<Map<String, List<TypingAgent>>>(emptyMap())
    val typing: StateFlow<Map<String, List<TypingAgent>>> = mutableTyping.asStateFlow()
    private val mutableCustomerTyping = MutableStateFlow<Map<String, Long>>(emptyMap())
    val customerTypingAt: StateFlow<Map<String, Long>> = mutableCustomerTyping.asStateFlow()
    private val mutableLive = MutableStateFlow<Map<String, LiveReply>>(emptyMap())
    val live: StateFlow<Map<String, LiveReply>> = mutableLive.asStateFlow()
    /** Ticks once a second while someone is typing, so views re-evaluate expiry. */
    private val mutableClock = MutableStateFlow(clock.nowMs())
    val tick: StateFlow<Long> = mutableClock.asStateFlow()

    private val mutableUpdates = MutableSharedFlow<RealtimeUpdate>(extraBufferCapacity = 1024)
    val updates: SharedFlow<RealtimeUpdate> = mutableUpdates.asSharedFlow()

    /** A notification for the signed-in user arrived (user channel only). */
    @Volatile var onNotification: ((AppNotification) -> Unit)? = null
    /** The signed-in user was removed from the workspace or their role changed. */
    @Volatile var onMembershipChanged: (() -> Unit)? = null

    private var api: ApiClient? = null
    private var socket: RealtimeSocket? = null
    private var pump: Job? = null
    private var clockJob: Job? = null
    private var workspaceId = ""
    private var userId = ""
    private var everOpened = false
    private val presenceRaw = mutableMapOf<String, Map<String, List<JsonElement>>>()
    private val ticketModes = mutableMapOf<String, Boolean>() // ticket id -> active
    private var activeTicket: String? = null
    private var activeContactId: String? = null
    private var watched: List<String> = emptyList()
    private var lastTypingSentMs = 0L
    private var lastSeq: Long? = null
    private var catching = false
    private val buffer = mutableListOf<Envelope>()
    private val seen = LinkedHashSet<String>()

    // MARK: Lifecycle

    fun start(api: ApiClient, workspaceId: String, userId: String) {
        scope.launch { startNow(api, workspaceId, userId) }
    }

    private fun startNow(api: ApiClient, workspaceId: String, userId: String) {
        stopNow()
        this.api = api
        this.workspaceId = workspaceId
        this.userId = userId
        lastSeq = null
        mutableStatus.value = Status.Connecting
        val instance = api.instance
        val created = socketFactory {
            val token: RealtimeToken = api.post("v1/realtime/token")
            SocketEndpoint(socketUrl(instance, token), token.token)
        }
        socket = created
        pump = scope.launch { created.signals.collect { handle(it) } }
        created.join("workspace:$workspaceId")
        created.join("user:$userId")
        created.connect()
        reconcileTickets()
    }

    fun stop() { scope.launch { stopNow() } }

    private fun stopNow() {
        pump?.cancel()
        pump = null
        clockJob?.cancel()
        clockJob = null
        socket?.finish()
        socket = null
        api = null
        ticketModes.clear()
        presenceRaw.clear()
        mutablePresence.value = emptyMap()
        mutableTyping.value = emptyMap()
        mutableCustomerTyping.value = emptyMap()
        mutableLive.value = emptyMap()
        activeTicket = null
        activeContactId = null
        watched = emptyList()
        everOpened = false
        buffer.clear()
        seen.clear()
        catching = false
        mutableStatus.value = Status.Idle
    }

    /** The app came back to the foreground: sockets die while suspended. */
    fun resume() {
        scope.launch {
            val current = socket ?: return@launch
            current.nudge()
            if (lastSeq != null) catchUp()
        }
    }

    /** `<gateway>/websocket?vsn=2.0.0`, the token never in it. */
    internal fun socketUrl(instance: Instance, token: RealtimeToken): String {
        val fromToken = token.url?.takeIf { it.isNotEmpty() }?.let { InstanceUrl.validatedGateway(it, instance.appOrigin, allowDevHosts) }
        val base = instance.gatewayUrl ?: fromToken ?: instance.resolvedGatewayUrl
        return base.trimEnd('/') + "/websocket?vsn=2.0.0"
    }

    // MARK: Signals

    private fun handle(signal: SocketSignal) {
        when (signal) {
            SocketSignal.Connecting -> mutableStatus.value = if (everOpened) Status.Reconnecting else Status.Connecting
            SocketSignal.Open -> { everOpened = true; mutableStatus.value = Status.Live }
            SocketSignal.Closed -> if (mutableStatus.value != Status.Idle) mutableStatus.value = if (everOpened) Status.Reconnecting else Status.Offline
            is SocketSignal.Joined -> {
                if (!signal.ok) return
                if (signal.topic == "workspace:$workspaceId") {
                    scope.launch { if (!signal.rejoin && lastSeq == null) baseline() else catchUp() }
                } else {
                    val id = ticketId(signal.topic)
                    if (id != null && ticketModes[id] == true) push(id, "presence", presencePayload(PresenceState.Viewing))
                }
            }
            is SocketSignal.Message -> route(signal.frame)
        }
    }

    private fun presencePayload(state: PresenceState) = JsonObject(mapOf("state" to JsonPrimitive(state.wire)))

    private fun route(frame: PhoenixFrame) {
        if (frame.topic == "workspace:$workspaceId" && frame.event == "event") {
            val envelope = decodeEnvelope(frame.payload) ?: return
            receive(envelope)
            return
        }
        if (frame.topic == "user:$userId" && frame.event == "event") {
            val envelope = decodeEnvelope(frame.payload) ?: return
            if (envelope.workspaceId != workspaceId) return
            if (envelope.type != "notification.created") {
                if (envelope.id in seen) return
                markSeen(envelope.id)
            }
            apply(envelope, viaUser = true)
            return
        }
        val ticket = ticketId(frame.topic) ?: return
        when (frame.event) {
            "presence_state" -> {
                presenceRaw[ticket] = frame.payload.obj.orEmpty().mapValues { (_, value) -> value["metas"].array.orEmpty() }
                publishPresence(ticket)
            }
            "presence_diff" -> {
                val state = (presenceRaw[ticket] ?: emptyMap()).toMutableMap()
                for ((key, value) in frame.payload["joins"].obj.orEmpty()) {
                    val metas = value["metas"].array.orEmpty()
                    val refs = metas.mapNotNull { it["phx_ref"].string }.toSet()
                    state[key] = state[key].orEmpty().filter { it["phx_ref"].string !in refs } + metas
                }
                for ((key, value) in frame.payload["leaves"].obj.orEmpty()) {
                    val refs = value["metas"].array.orEmpty().mapNotNull { it["phx_ref"].string }.toSet()
                    val left = state[key].orEmpty().filter { it["phx_ref"].string !in refs }
                    if (left.isEmpty()) state.remove(key) else state[key] = left
                }
                presenceRaw[ticket] = state
                publishPresence(ticket)
            }
            "typing" -> {
                val user = frame.payload["user_id"].string ?: return
                if (user == userId) return
                val name = frame.payload["name"].string ?: "Someone"
                val now = clock.nowMs()
                val list = mutableTyping.value[ticket].orEmpty().filter { it.userId != user && now - it.atMs < TYPING_WINDOW_MS } + TypingAgent(user, name, now)
                mutableTyping.update { it + (ticket to list) }
                runClock()
            }
            "customer_typing" -> {
                // contact_id comes from the visitor's token: only the ticket's own contact counts.
                val contact = frame.payload["contact_id"].string ?: return
                if (ticket != activeTicket || contact != activeContactId) return
                mutableCustomerTyping.update { it + (ticket to clock.nowMs()) }
                runClock()
            }
            "live" -> {
                val type = frame.payload["type"].string ?: return
                val data = frame.payload["data"] ?: return
                data["ticket_id"].string?.let { if (it != ticket) return }
                applyLive(ticket, type, data)
            }
        }
    }

    private fun decodeEnvelope(payload: JsonElement): Envelope? = try {
        ApiJson.decodeFromJsonElement(Envelope.serializer(), payload)
    } catch (_: Exception) {
        null
    }

    private fun publishPresence(ticket: String) {
        val viewers = presenceRaw[ticket].orEmpty().mapNotNull { (key, metas) ->
            val all = metas.map { meta ->
                PresenceViewer(
                    userId = meta["user_id"].string ?: key, name = meta["name"].string ?: "Someone", avatar = meta["avatar"].string,
                    state = PresenceState.entries.firstOrNull { it.wire == meta["state"].string } ?: PresenceState.Viewing,
                )
            }
            all.maxByOrNull { it.state.rank }?.takeIf { it.userId != userId }
        }.sortedWith(compareByDescending<PresenceViewer> { it.state.rank }.thenBy { it.name })
        mutablePresence.update { if (viewers.isEmpty()) it - ticket else it + (ticket to viewers) }
    }

    private fun applyLive(ticket: String, type: String, data: JsonElement) {
        val replyId = data["reply_id"].string ?: return
        val now = clock.nowMs()
        var base = mutableLive.value[ticket]?.takeIf { it.replyId == replyId } ?: LiveReply(replyId, ticket, atMs = now)
        when (type) {
            "ai.reply.started" -> base = base.copy(bot = data["bot"]["name"].string ?: "")
            "ai.reply.delta" -> base = base.copy(text = base.text + (data["text"].string ?: ""))
            "ai.reply.tool" -> {
                val tool = data["tool"].string ?: ""
                val status = data["status"].string ?: "running"
                val index = base.tools.indexOfFirst { it.name == tool && it.status == "running" }
                base = base.copy(tools = if (index >= 0) base.tools.mapIndexed { i, t -> if (i == index) t.copy(status = status) else t } else base.tools + LiveReply.Tool(tool, status))
            }
            "ai.reply.ended" -> {
                val messageId = data["message_id"].string
                if (messageId == null) {
                    mutableLive.update { it - ticket }
                    return
                }
                base = base.copy(ended = true, messageId = messageId, handoff = data["handoff"].bool ?: false)
            }
            else -> return
        }
        base = base.copy(atMs = now)
        mutableLive.update { it + (ticket to base) }
        scope.launch {
            delay(LIVE_STALE_MS + 100)
            val current = mutableLive.value[ticket]
            if (current != null && current.replyId == replyId && clock.nowMs() - current.atMs >= LIVE_STALE_MS) mutableLive.update { it - ticket }
        }
    }

    /** The posted message is in the thread: the preview gives way to it. */
    fun clearLive(ticketId: String, messageId: String) {
        if (mutableLive.value[ticketId]?.messageId == messageId) mutableLive.update { it - ticketId }
    }

    private fun runClock() {
        if (clockJob?.isActive == true) return
        clockJob = scope.launch {
            while (true) {
                delay(1000)
                val now = clock.nowMs()
                mutableClock.value = now
                mutableTyping.update { map -> map.mapNotNull { (k, v) -> v.filter { now - it.atMs < TYPING_WINDOW_MS }.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap() }
                mutableCustomerTyping.update { map -> map.filterValues { now - it < TYPING_WINDOW_MS } }
                if (mutableTyping.value.isEmpty() && mutableCustomerTyping.value.isEmpty()) {
                    clockJob = null
                    return@launch
                }
            }
        }
    }

    fun typingAgents(ticketId: String): List<TypingAgent> = mutableTyping.value[ticketId].orEmpty().filter { clock.nowMs() - it.atMs < TYPING_WINDOW_MS }

    fun isCustomerTyping(ticketId: String): Boolean = mutableCustomerTyping.value[ticketId]?.let { clock.nowMs() - it < TYPING_WINDOW_MS } ?: false

    // MARK: Tickets

    /** The ticket on screen: joined for presence, typing and live replies. */
    fun setActiveTicket(id: String?, contactId: String?) {
        scope.launch {
            activeTicket = id
            activeContactId = contactId
            reconcileTickets()
        }
    }

    /** Tickets visible in the list: joined quietly for presence pulses. */
    fun setWatched(ids: List<String>) {
        scope.launch {
            val next = ids.take(MAX_WATCHED)
            if (next == watched) return@launch
            watched = next
            reconcileTickets()
        }
    }

    fun setPresenceState(state: PresenceState) {
        scope.launch {
            val ticket = activeTicket ?: return@launch
            if (ticketModes[ticket] == true) push(ticket, "presence", presencePayload(state))
        }
    }

    /**
     * Tells the team (the socket) and, on chat, the visitor (the API, which checks the ticket)
     * that a reply is being written. At most one per 2.5 s.
     */
    fun noteTyping() {
        scope.launch {
            val ticket = activeTicket ?: return@launch
            val now = clock.nowMs()
            if (ticketModes[ticket] != true || now - lastTypingSentMs < 2500) return@launch
            lastTypingSentMs = now
            push(ticket, "typing", JsonObject(emptyMap()))
            val client = api
            if (activeContactId != null && client != null) {
                scope.launch { try { client.post<de.swovo.opendesk.core.model.EmptyBody>("v1/tickets/$ticket/typing") } catch (_: Exception) { } }
            }
        }
    }

    private fun reconcileTickets() {
        val current = socket ?: return
        val desired = mutableMapOf<String, Boolean>()
        for (id in watched) desired[id] = false
        activeTicket?.let { desired[it] = true }
        val leaves = mutableListOf<String>()
        val joins = mutableListOf<Pair<String, JsonElement>>()
        for ((id, active) in ticketModes.toMap()) {
            if (desired[id] == active) continue
            ticketModes.remove(id)
            presenceRaw.remove(id)
            mutablePresence.update { it - id }
            if (desired[id] == null) {
                mutableLive.update { it - id }
                mutableTyping.update { it - id }
            }
            leaves += "ticket:$workspaceId:$id"
        }
        for ((id, active) in desired) {
            if (ticketModes.containsKey(id)) continue
            ticketModes[id] = active
            joins += "ticket:$workspaceId:$id" to (if (active) presencePayload(PresenceState.Viewing) else JsonObject(mapOf("watch" to JsonPrimitive(true))))
        }
        for (topic in leaves) current.leave(topic)
        for ((topic, payload) in joins) current.join(topic, payload)
    }

    private fun push(ticketId: String, event: String, payload: JsonElement) { socket?.push("ticket:$workspaceId:$ticketId", event, payload) }

    private fun ticketId(topic: String): String? = topic.removePrefix("ticket:$workspaceId:").takeIf { topic.startsWith("ticket:$workspaceId:") }

    // MARK: Seq sync (web: realtime/seq.ts)

    private suspend fun baseline() {
        val client = api ?: return
        val started = workspaceId
        val page = try {
            client.get<EventsPage>("v1/events", mapOf("since" to "0", "limit" to "1"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return
        }
        if (started != workspaceId) return
        if (lastSeq == null) {
            lastSeq = page.latestSeq
            // Lists loaded before the join can miss events published in between.
            emitUpdate(RealtimeUpdate.Resync)
        }
    }

    private fun receive(envelope: Envelope) {
        if (catching) {
            buffer += envelope
            return
        }
        val last = lastSeq
        if (last == null) {
            applyOne(envelope)
            return
        }
        if (envelope.seq <= last) return
        if (envelope.seq == last + 1) {
            applyOne(envelope)
            return
        }
        buffer += envelope
        scope.launch { catchUp() }
    }

    private suspend fun catchUp() {
        val client = api ?: return
        if (catching || lastSeq == null) return
        catching = true
        val started = workspaceId
        try {
            for (round in 0 until MAX_CATCHUP_ROUNDS) {
                val last = lastSeq ?: break
                val page = client.get<EventsPage>("v1/events", mapOf("since" to last.toString()))
                if (started != workspaceId) return
                if (page.resync) {
                    emitUpdate(RealtimeUpdate.Resync)
                    lastSeq = page.latestSeq
                    break
                }
                val fresh = page.data.filter { it.seq > last }.sortedBy { it.seq }
                for (envelope in fresh) applyOne(envelope)
                if (fresh.isEmpty() || (lastSeq ?: 0) >= page.latestSeq) {
                    lastSeq = maxOf(lastSeq ?: 0, page.latestSeq)
                    break
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Can't reach the events API: reload rather than show stale data.
            emitUpdate(RealtimeUpdate.Resync)
        }
        catching = false
        val pending = buffer.sortedBy { it.seq }
        buffer.clear()
        for (envelope in pending) receive(envelope)
    }

    private fun applyOne(envelope: Envelope) {
        lastSeq = maxOf(lastSeq ?: envelope.seq, envelope.seq)
        if (envelope.id in seen) return
        markSeen(envelope.id)
        apply(envelope, viaUser = false)
    }

    private fun markSeen(id: String) {
        if (!seen.add(id)) return
        if (seen.size > SEEN_LIMIT) seen.remove(seen.first())
    }

    private fun apply(envelope: Envelope, viaUser: Boolean) {
        when (envelope.type) {
            "notification.created" -> {
                // The workspace copy carries everyone's notifications; ours arrive on user:<me>.
                if (viaUser || "user:$userId" in envelope.topics.orEmpty()) {
                    envelope.member("notification", AppNotification.serializer())?.let { onNotification?.invoke(it) }
                }
            }
            "member.removed" -> if (envelope.string("user_id") == userId) onMembershipChanged?.invoke()
            "member.added", "member.updated" -> if (envelope.member("member", Member.serializer())?.id == userId) onMembershipChanged?.invoke()
            "message.created" -> {
                val message = envelope.data["message"]
                val ticket = envelope.string("ticket_id") ?: message["ticket_id"].string
                val id = message["id"].string
                if (ticket != null && id != null) clearLive(ticket, id)
            }
        }
        emitUpdate(RealtimeUpdate.Event(envelope))
    }

    private fun emitUpdate(update: RealtimeUpdate) { mutableUpdates.tryEmit(update) }

    companion object {
        const val MAX_WATCHED = 30
        const val TYPING_WINDOW_MS = 5_000L
        const val LIVE_STALE_MS = 45_000L
        private const val SEEN_LIMIT = 1000
        private const val MAX_CATCHUP_ROUNDS = 20
    }
}
