package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.model.Envelope
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.RecordingSlot
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.net.bodyText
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
    /** A key the server holds: what it was asked (method, path, body) and, once done, the answer it stored; null while the request is still running (`internal/idempotency`). */
    private class Held(val method: String, val path: String, val hash: Int, @Volatile var answer: MockResponse?)
    private val held = ConcurrentHashMap<String, Held>()
    val replayed = java.util.concurrent.atomic.AtomicInteger()
    /** How many of the next answers are lost after the server has committed them (the connection is closed instead of answering). */
    val loseAnswers = java.util.concurrent.atomic.AtomicInteger()
    private val skipPrefixes = listOf("/v1/auth/", "/v1/me/password", "/v1/me/passkeys/register/", "/v1/realtime/token", "/v1/inbound/", "/v1/billing/stripe/", "/v1/widget/", "/v1/public/", "/v1/admin/")
    val client: ApiClient

    init {
        server.dispatcher = dispatcher { request ->
            requests += request
            // The server's idempotency rule (`internal/idempotency/idempotency.go`): a request with a key claims it; the same key with another method, path or body is `422 idempotency_key_reused`;
            // while the first is still running it is `409 idempotency_in_progress`; an answer below 500 (not 429, not 499, not informational) is stored for the key and replayed to every
            // request with the same key, route and body, refusals too. 5xx and 429 release the key.
            // Only a POST outside the skip prefixes and not a stream is kept (`idempotency.go` Middleware 139, `skipPrefixes` 50, `skipped` 187); the hash covers the query and the body (`hash` 117).
            val key = request.headers["Idempotency-Key"]?.takeIf { replay && request.method == "POST" && skipPrefixes.none { p -> request.url.encodedPath.startsWith(p) } && request.headers["Accept"]?.contains("text/event-stream") != true }
            val hash = (request.url.query.orEmpty() + "?" + request.bodyText).hashCode()
            var mine: Held? = null
            if (key != null) {
                synchronized(held) {
                    val existing = held[key]
                    if (existing == null) { mine = Held(request.method, request.url.encodedPath, hash, null); held[key] = mine!! }
                    else {
                        if (existing.method != request.method || existing.path != request.url.encodedPath || existing.hash != hash) return@dispatcher json(422, """{"code":"idempotency_key_reused","detail":"This Idempotency-Key was used for a different request."}""")
                        val done = existing.answer ?: return@dispatcher json(409, """{"code":"idempotency_in_progress","detail":"A request with this Idempotency-Key is still in progress."}""")
                        replayed.incrementAndGet(); return@dispatcher lose(done)
                    }
                }
            }
            val answer = try { routes[request.route]?.invoke(request) ?: fallbacks.firstNotNullOfOrNull { it(request) } ?: defaultRoute(request) } catch (t: Throwable) { if (key != null) held.remove(key); throw t }
            // 401 is the authentication that runs before the idempotency middleware: never stored.
            if (key != null) { if (answer.code in 200..498 && answer.code != 429 && answer.code != 401) mine!!.answer = answer else held.remove(key) }
            // The answer was committed (and stored for the key) and then lost on the way back: a read timeout, a reset after the commit.
            lose(answer)
        }
        client = ApiClient(testInstance(server), apiHttpClient(), RecordingSlot(), testApp(), scope, allowDevHosts = true)
        runBlocking { client.adopt(ApiJson.decodeFromString(AuthResult.serializer(), tokens())) }
        client.setWorkspace("w1")
    }

    private fun lose(answer: MockResponse): MockResponse =
        if (loseAnswers.get() > 0 && loseAnswers.decrementAndGet() >= 0) MockResponse.Builder().code(answer.code).onResponseStart(mockwebserver3.SocketEffect.CloseSocket()).build() else answer

    /**
     * A route whose answer is held at the server until [Hold.release] (a bounded wait, never a sleep): a test acts while the request is in flight, and no timing decides what it saw.
     * [Hold.awaitArrived] returns once the request is at the server, so what the test does next really happens while it is held.
     */
    class Hold internal constructor(private val answer: () -> MockResponse) {
        private val arrived = java.util.concurrent.CountDownLatch(1)
        private val go = java.util.concurrent.CountDownLatch(1)
        fun release() = go.countDown()
        fun awaitArrived(timeoutMs: Long = 5000) = check(arrived.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) { "the held request never arrived" }
        internal fun respond(): MockResponse { arrived.countDown(); check(go.await(15, java.util.concurrent.TimeUnit.SECONDS)) { "a held request was never released by its test" }; return answer() }
    }

    fun hold(route: String, answer: () -> MockResponse): Hold = Hold(answer).also { h -> on(route) { h.respond() } }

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
