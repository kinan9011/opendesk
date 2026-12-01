package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.model.Envelope
import de.swovo.opendesk.core.model.Ticket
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
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** A MockWebServer standing in for the help desk: a ticket list that pages, plus routes a test adds. */
class Desk : AutoCloseable {
    val server = MockWebServer().also { it.start() }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val tickets = java.util.Collections.synchronizedList(mutableListOf<String>())
    val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val routes = ConcurrentHashMap<String, (RecordedRequest) -> MockResponse>()
    private val fallbacks = CopyOnWriteArrayList<(RecordedRequest) -> MockResponse?>()
    @Volatile var pageSize = 50
    /** Whether the server model replays the stored answer for a repeated `Idempotency-Key` (on, as the real server). */
    @Volatile var replay = true
    private val stored = ConcurrentHashMap<String, MockResponse>()
    val replayed = java.util.concurrent.atomic.AtomicInteger()
    val client: ApiClient

    init {
        server.dispatcher = dispatcher { request ->
            requests += request
            // The server's idempotency rule (`internal/idempotency.keep`): an answer below 500 (not 429, not informational) is stored under the key and replayed for the same key.
            val key = request.headers["Idempotency-Key"]?.takeIf { replay }?.let { request.method + " " + request.url.encodedPath + " " + it }
            key?.let { stored[it] }?.let { replayed.incrementAndGet(); return@dispatcher it }
            val answer = routes[request.route]?.invoke(request) ?: fallbacks.firstNotNullOfOrNull { it(request) } ?: defaultRoute(request)
            if (key != null && answer.code in 200..499 && answer.code != 429) stored[key] = answer
            answer
        }
        client = ApiClient(testInstance(server), apiHttpClient(), RecordingSlot(), testApp(), scope, allowDevHosts = true)
        runBlocking { client.adopt(ApiJson.decodeFromString(AuthResult.serializer(), tokens())) }
        client.setWorkspace("w1")
    }

    fun on(route: String, handler: (RecordedRequest) -> MockResponse) { routes[route] = handler }
    /** A model server that answers whole families of routes (paths with ids): asked for a request no `on` route took; null means it is not its route. */
    fun fallback(handler: (RecordedRequest) -> MockResponse?) { fallbacks += handler }
    fun requests(route: String) = requests.filter { it.route == route }

    private fun defaultRoute(request: RecordedRequest): MockResponse = when (request.route) {
        "GET /v1/tickets" -> {
            val from = request.url.queryParameter("cursor")?.removePrefix("c")?.toIntOrNull() ?: 0
            val page = tickets.drop(from).take(pageSize)
            val next = if (from + pageSize < tickets.size) "\"c${from + pageSize}\"" else "null"
            json(body = """{"data":[${page.joinToString(",")}],"next_cursor":$next}""")
        }
        "GET /v1/tickets/summary" -> json(body = """{"complete":true,"total":${tickets.size},"awaiting":1,"urgent":0,"overdue":0,"due_soon":0}""")
        else -> json(404, """{"code":"not_found"}""")
    }

    fun await(timeoutMs: Long = 4000, condition: () -> Boolean) = runBlocking { withTimeout(timeoutMs) { while (!condition()) delay(10) } }
    fun settle(ms: Long = 120) = runBlocking { delay(ms) }

    override fun close() { scope.cancel(); runCatching { server.close() } }

    companion object {
        fun ticketJson(
            id: String, status: String = "open", priority: String = "normal", assignee: String? = null, team: String? = null,
            last: String = "2026-01-01T10:00:00Z", subject: String = "Subject $id", channel: String = "email", spam: Boolean = false,
            tags: List<String> = emptyList(), mailbox: String? = null, created: String = "2026-01-01T09:00:00Z", severity: String? = null,
        ): String = buildString {
            append("""{"id":"$id","number":${id.filter { it.isDigit() }.ifEmpty { "1" }},"subject":"$subject","status":"$status","priority":"$priority","channel":"$channel","spam":$spam""")
            append(""","last_message_at":"$last","created_at":"$created"""")
            if (assignee != null) append(""","assignee":{"id":"$assignee","name":"User $assignee"}""")
            if (team != null) append(""","team_id":"$team"""")
            if (mailbox != null) append(""","mailbox_id":"$mailbox"""")
            if (severity != null) append(""","severity":"$severity"""")
            append(""","tags":[${tags.joinToString(",") { """{"id":"t-$it","name":"$it"}""" }}]}""")
        }

        fun parse(json: String): Ticket = ApiJson.decodeFromString(Ticket.serializer(), json)

        fun event(type: String, data: String = "{}", seq: Long = 1) =
            RealtimeUpdate.Event(ApiJson.decodeFromString(Envelope.serializer(), """{"id":"e-$type-$seq","seq":$seq,"workspace_id":"w1","type":"$type","data":$data}"""))
    }
}
