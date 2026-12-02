package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.Envelope
import de.swovo.opendesk.core.model.OverviewList
import de.swovo.opendesk.core.model.RealtimeToken
import de.swovo.opendesk.core.model.WorkspaceOverview
import de.swovo.opendesk.core.model.WorkspacePrefs
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.ApiRequest
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.realtime.RealtimeSocket
import de.swovo.opendesk.core.realtime.SocketEndpoint
import de.swovo.opendesk.core.realtime.SocketSignal
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64

data class OverviewState(val workspaces: List<WorkspaceOverview> = emptyList(), val hidden: Set<String> = emptySet(), val loaded: Boolean = false) {
    fun overview(id: String) = workspaces.firstOrNull { it.id == id }
}

/**
 * Every workspace's sidebar numbers (`GET /v1/me/overview`), kept live while a screen that shows them is up: the open workspace through the
 * app's own socket, the others through one socket of an `all_workspaces` realtime token. An event only marks its workspace, and only when it
 * is one of the person's workspaces and changes counts; a burst refetches the overview once. What the socket says is never read as content.
 */
class OverviewStore(
    private val scope: CoroutineScope,
    private val socketFactory: (endpoint: suspend () -> SocketEndpoint) -> RealtimeSocket,
    private val socketUrl: (api: ApiClient, token: RealtimeToken) -> String,
    private val flushMs: Long = 2000,
    private val idleMs: Long = 20_000,
) {
    private val mutable = MutableStateFlow(OverviewState())
    val state: StateFlow<OverviewState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var userId = ""
    private var focus = ""
    private var memberships: Set<String> = emptySet()
    private var followers = 0
    private var socket: RealtimeSocket? = null
    private var pump: Job? = null
    private var idle: Job? = null
    private var flush: Job? = null
    private val dirty = linkedSetOf<String>()
    private var topics = emptySet<String>()
    private val listeners = java.util.concurrent.ConcurrentHashMap<Int, (Set<String>) -> Unit>()
    @Volatile private var generation = 0

    fun start(api: ApiClient, userId: String, focus: String, memberships: Set<String>) {
        // A switch of workspace restarts the store, not the screens that follow it: they keep following.
        val following = followers
        stop()
        followers = following
        this.api = api; this.userId = userId; this.focus = focus; this.memberships = memberships.filter(Ids::ok).toSet()
        val gen = generation
        scope.launch { refresh(gen); if (followers > 0) startSocket() }
    }

    fun stop() {
        generation++
        stopSocket(); idle?.cancel(); flush?.cancel(); dirty.clear(); followers = 0
        api = null
        mutable.value = OverviewState()
    }

    suspend fun refresh(gen: Int = generation) {
        val client = api ?: return
        val overview = runCatching { client.get<OverviewList>("v1/me/overview", workspace = WorkspaceScope.None) }.getOrNull()
        val prefs = runCatching { client.get<WorkspacePrefs>("v1/me/workspace-prefs", workspace = WorkspaceScope.None) }.getOrNull()
        if (gen != generation) return
        mutable.update { s -> s.copy(workspaces = overview?.workspaces?.filter { Ids.ok(it.id) } ?: s.workspaces, hidden = prefs?.hidden?.toSet() ?: s.hidden, loaded = true) }
    }

    fun subscribe(id: Int, handler: (Set<String>) -> Unit) { listeners[id] = handler }
    fun unsubscribe(id: Int) { listeners.remove(id) }

    /** A screen showing other workspaces' numbers came up: keep them live. */
    fun follow() { followers++; idle?.cancel(); idle = null; if (socket == null) startSocket() }

    /** It went away: the socket closes a little later unless another screen follows by then. */
    fun unfollow() {
        followers = maxOf(0, followers - 1)
        if (followers > 0) return
        idle?.cancel()
        idle = scope.launch { delay(idleMs); if (followers == 0) stopSocket() }
    }

    fun resume() { socket?.nudge(); if (api != null) scope.launch { refresh() } }

    private fun startSocket() {
        val client = api ?: return
        if (socket != null || memberships.size < 2 || userId.isEmpty()) return
        val created = socketFactory {
            val token = client.send(ApiRequest("POST", "v1/realtime/token", query = mapOf("all_workspaces" to "true"), body = "{}"), RealtimeToken.serializer())
            cover(token.token.reveal())
            SocketEndpoint(socketUrl(client, token), token.token)
        }
        socket = created
        pump = scope.launch { created.signals.collect { handle(it) } }
        topics = setOf("user:$userId")
        created.join("user:$userId")
        created.connect()
    }

    private fun stopSocket() { pump?.cancel(); pump = null; socket?.finish(); socket = null; topics = emptySet() }

    /** The token says which workspaces and private teams it covers: join those the person is in, leave the rest. */
    internal fun cover(token: String) {
        val s = socket ?: return
        val want = mutableSetOf("user:$userId")
        for ((workspace, teams) in covered(token)) {
            // A workspace the person is not a member of is never joined, whatever a token claims.
            if (workspace == focus || workspace !in memberships) continue
            want += "workspace:$workspace"
            teams.filter(Ids::ok).forEach { want += "team:$workspace:$it" }
        }
        val leaving = topics - want; val joining = want - topics
        topics = want
        leaving.forEach(s::leave); joining.forEach { s.join(it) }
    }

    private fun handle(signal: SocketSignal) {
        when (signal) {
            is SocketSignal.Joined -> if (signal.ok) workspaceOf(signal.topic)?.let(::mark)
            is SocketSignal.Message -> {
                if (signal.frame.event != "event") return
                val e = runCatching { ApiJson.decodeFromJsonElement(Envelope.serializer(), signal.frame.payload) }.getOrNull() ?: return
                // The open workspace's events reach the app's own socket; an unknown workspace's are not ours to act on.
                if (e.workspaceId.isEmpty() || e.workspaceId == focus || e.workspaceId !in memberships || !counts(e.type)) return
                mark(e.workspaceId)
            }
            else -> Unit
        }
    }

    /** The open workspace's own events moved its numbers. */
    fun markFocus() { if (followers > 0) mark(focus) }

    private fun mark(workspace: String) {
        if (workspace !in memberships) return
        synchronized(dirty) { dirty += workspace }
        if (flush?.isActive == true) return
        val gen = generation
        flush = scope.launch {
            // A burst is one refresh; events that arrive while it runs get a refresh of their own right after, never forgotten.
            while (gen == generation) {
                delay(flushMs)
                val changed = synchronized(dirty) { dirty.toSet().also { dirty.clear() } }
                if (changed.isEmpty()) break
                refresh(gen)
                if (gen == generation) listeners.values.forEach { it(changed) }
                if (synchronized(dirty) { dirty.isEmpty() }) break
            }
        }
    }

    companion object {
        fun counts(type: String) = type.startsWith("ticket.") || type.startsWith("collab.") || type.startsWith("notification.") || type == "message.created" || type == "event.hidden" || type == "workspace.updated"
        fun workspaceOf(topic: String): String? = topic.split(':').takeIf { it.size >= 2 && (it[0] == "workspace" || it[0] == "team") }?.get(1)?.takeIf(Ids::ok)

        /** The workspaces a token covers with their private teams: its own (`wid`, `teams`) and those of its `workspaces` claim. Read only to know what to join; the gateway checks it. */
        fun covered(token: String): Map<String, List<String>> {
            val parts = token.split('.')
            if (parts.size < 2) return emptyMap()
            val claims = try { ApiJson.parseToJsonElement(String(Base64.getUrlDecoder().decode(parts[1]))) as? JsonObject } catch (_: Exception) { null } ?: return emptyMap()
            val out = linkedMapOf<String, List<String>>()
            fun teams(e: kotlinx.serialization.json.JsonElement?) = (e as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
            (claims["wid"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { out[it] = teams(claims["teams"]) }
            (claims["workspaces"] as? JsonObject)?.forEach { (wid, entry) -> out[wid] = teams((entry as? JsonObject)?.get("teams")) }
            return out
        }
    }
}
