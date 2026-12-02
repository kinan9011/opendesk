package de.swovo.opendesk.demo

import de.swovo.opendesk.core.net.ApiJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The API in the demo: answers the app's own [de.swovo.opendesk.core.net.ApiClient] from memory, in the shapes of
 * contracts/api.md, so every store and screen runs its real code. One per demo entry, never shared: when the demo ends the
 * backend is [close]d and nothing of the world is reachable. Each area of the product answers its own routes (an [Area]);
 * the first to answer wins. In [strict] mode (tests) a route nobody answers throws [Unserved] instead of a `404`.
 *
 * Like the server, a keyed `POST` stores every answer below 500 (not 429, not 499) and replays it for the same key, route and
 * body; the same key with another body is `422 idempotency_key_reused`; the routes the server does not keep are not kept here.
 */
class DemoBackend private constructor(val strict: Boolean) {
    class Failure(val status: Int, val code: String, val detail: String) : Exception(detail)
    class Reply(val status: Int, val body: JsonElement?)
    /** Strict mode: the demo does not serve this route. */
    class Unserved(val route: String) : AssertionError("the demo does not serve $route")

    class Call(
        val method: String,
        /** The path under `/v1/`, segments decoded. */
        val path: List<String>,
        val query: Map<String, String>,
        val workspace: String?,
        val body: JsonElement?,
        val raw: String,
        val bearer: String?,
        val key: String?,
    ) {
        /** The segments a wildcard stood for when this call is [method] on [pattern] (a wildcard segment matches any one segment), else null. */
        fun match(method: String, pattern: String): List<String>? {
            if (method != this.method) return null
            val parts = pattern.split('/')
            if (parts.size != path.size) return null
            val captured = ArrayList<String>(1)
            for ((part, segment) in parts.zip(path)) {
                if (part == "*") captured += segment else if (part != segment) return null
            }
            return captured
        }

        fun string(key: String): String? = (body as? JsonObject)?.get(key)?.let { it as? JsonPrimitive }?.takeIf { it !is JsonNull }?.contentOrNull
        val route: String get() = method + " " + path.joinToString("/")
    }

    fun interface Area { fun handle(call: Call): Reply? }

    private val areas = CopyOnWriteArrayList<Area>()
    /** Every route asked, as `METHOD path`, in order (tests read it). */
    val hits: MutableList<String> = CopyOnWriteArrayList()
    /** The routes asked that no area serves (not strict mode: they answered 404). The coverage tests read it. */
    val unserved: MutableList<String> = CopyOnWriteArrayList()
    @Volatile private var closed = false
    private val listeners = CopyOnWriteArrayList<(String, JsonElement) -> Unit>()
    private var seq = 0L
    /** The latest event number, for `GET /v1/events`. */
    val latestSeq: Long get() = synchronized(listeners) { seq }
    private class Stored(val signature: String, val reply: Reply)
    private val stored = HashMap<String, Stored>()

    val areaCount: Int get() = areas.size

    fun add(area: Area) { areas += area }

    /** Who hears the events a write publishes (the demo's in-process realtime): `(topic, envelope)`. */
    fun listen(listener: (topic: String, envelope: JsonElement) -> Unit): AutoCloseable { listeners += listener; return AutoCloseable { listeners -= listener } }

    /** Publishes an event as the server's outbox would: workspace events to every listener, with the next sequence number. */
    fun publish(type: String, data: JsonObject, topic: String = "workspace:" + DemoSeed.WORKSPACE_ID) {
        if (closed) return
        val number = synchronized(listeners) { ++seq }
        val envelope = JsonObject(mapOf(
            "id" to JsonPrimitive("evt-$number"), "seq" to JsonPrimitive(number), "workspace_id" to JsonPrimitive(DemoSeed.WORKSPACE_ID),
            "type" to JsonPrimitive(type), "data" to data, "occurred_at" to JsonPrimitive(java.time.Instant.now().toString()),
        ))
        listeners.forEach { it(topic, envelope) }
    }

    /** The demo is over: nothing answers any more. */
    fun close() {
        closed = true
        synchronized(stored) { stored.clear() }
        areas.clear()
        listeners.clear()
        hits.clear()
    }

    fun respond(request: Request): Response {
        if (closed) throw IOException("the demo has ended")
        val call = call(request)
        hits += call.route
        val reply = try {
            handleKeyed(call)
        } catch (failure: Failure) {
            problem(failure)
        }
        return response(request, reply)
    }

    private fun handleKeyed(call: Call): Reply {
        val key = call.key
        val keyed = key != null && call.method == "POST" && UNKEPT.none { call.path.joinToString("/").startsWith(it) }
        if (!keyed) return dispatch(call)
        val signature = digest(call.method + " " + call.path.joinToString("/") + "?" + call.query.toSortedMap() + "\n" + call.raw)
        synchronized(stored) { stored[key!!] }?.let {
            return if (it.signature == signature) it.reply else problem(Failure(422, "idempotency_key_reused", "This key was used with another request."))
        }
        val reply = try { dispatch(call) } catch (failure: Failure) { problem(failure) }
        if (reply.status < 500 && reply.status != 429 && reply.status != 499) synchronized(stored) { stored[key!!] = Stored(signature, reply) }
        return reply
    }

    private fun dispatch(call: Call): Reply = synchronized(areas) { dispatchLocked(call) }

    private fun dispatchLocked(call: Call): Reply {
        // The demo holds the data of one workspace; the second membership exists for the sign-in picker only (nothing in the demo switches to it).
        // A request for it is never answered with the first one's data.
        if (call.workspace != null && call.workspace != DemoSeed.WORKSPACE_ID) throw Failure(404, "not_found", "The demo has data for one workspace only.")
        for (area in areas) area.handle(call)?.let { return it }
        if (strict) throw Unserved(call.route)
        unserved += call.route
        throw Failure(404, "not_found", "The demo has nothing at this address.")
    }

    private fun problem(failure: Failure) = Reply(
        failure.status,
        JsonObject(mapOf("title" to JsonPrimitive(failure.code), "status" to JsonPrimitive(failure.status), "code" to JsonPrimitive(failure.code), "detail" to JsonPrimitive(failure.detail))),
    )

    private fun response(request: Request, reply: Reply): Response {
        val bytes = reply.body?.let { ApiJson.encodeToString(JsonElement.serializer(), it).toByteArray() } ?: ByteArray(0)
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(reply.status).message(if (reply.status in 200..299) "OK" else "Problem")
            .header("Content-Type", "application/json").header("X-Request-Id", UUID.randomUUID().toString())
            .body(bytes.toResponseBody(JSON)).build()
    }

    private fun call(request: Request): Call {
        val url = request.url
        val path = url.pathSegments.filter { it.isNotEmpty() }.let { if (it.firstOrNull() == "v1") it.drop(1) else it }
        val query = url.queryParameterNames.associateWith { url.queryParameter(it).orEmpty() }
        val raw = request.body?.let { body -> Buffer().also { body.writeTo(it) }.readUtf8() }.orEmpty()
        val json = if (request.body?.contentType()?.toString()?.startsWith("application/json") == true && raw.isNotBlank()) runCatching { ApiJson.parseToJsonElement(raw) }.getOrNull() else null
        return Call(
            request.method, path, query, request.header("OD-Workspace"), json, raw,
            request.header("Authorization")?.removePrefix("Bearer ")?.takeIf { request.header("Authorization")!!.startsWith("Bearer ") },
            request.header("Idempotency-Key"),
        )
    }

    private fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        private val JSON = "application/json".toMediaType()
        /** The routes the server never stores an answer for (`internal/idempotency`). */
        private val UNKEPT = listOf("auth/", "me/password", "me/passkeys/register/", "realtime/token", "inbound/", "billing/stripe/", "widget/", "public/", "admin/")

        /** A backend with every area the demo has. */
        fun create(strict: Boolean = false): DemoBackend = DemoBackend(strict).also { b ->
            val world = DemoWorld()
            b.add(DemoAccountArea())
            val knowledge = DemoKnowledgeArea(world)
            b.add(DemoEventsArea(b))
            b.add(knowledge)
            b.add(DemoWikiArea(world, b, knowledge::fromWiki))
            b.add(DemoReportsArea(world))
            b.add(DemoSettingsArea(world))
            val tickets = DemoTicketsArea(world, b)
            b.add(DemoDirectoryArea(world, tickets::forContact))
            b.add(tickets)
        }
    }
}
