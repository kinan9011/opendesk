package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.stores.Desk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import java.util.concurrent.TimeUnit

/**
 * The playground of the model server, written from `internal/ai/agent_api.go` (`PlaygroundInput` 28: messages 1..40, `settings.bot_id`, `visitor`; `streamPlayground` 167: admin with `settings:write`, `text/event-stream`
 * events `delta {text}`, `tool {name, status, summary}`, `sources {sources}`, `done {text_html, sources, handoff, action, procedures, usd}`, `error` = the problem body once the stream has started and a plain problem
 * answer before it; `Playground` 207: `404 ai_disabled` without a provider, "messages must be 1 to 40, the last from the visitor", 30 a minute per user `429 rate_limited`, each text 1..4000 characters after trimming
 * (`agentTrial` 236); a bot id must be a bot of the workspace `422`). What the agent says is a script a test sets: the streamed text is plain, `done.text_html` is the answer as sanitised HTML.
 */
class PlaygroundServer(desk: Desk) {
    @Volatile var role = "admin"
    @Volatile var instanceEnabled = true
    val bots = mutableSetOf("b1", "b2")
    val bodies = mutableListOf<JsonObject>()
    @Volatile var perMinute = 30
    private var calls = 0
    /** The events of the next answer: `event` to its data. */
    @Volatile var script: List<Pair<String, JsonObject>> = defaultScript()
    /** A stream is slowed to this many bytes per 40 ms (0 = at once), so a test can look at it while it runs. */
    @Volatile var bytesPer40ms = 0L
    /** The stream stops after the events, without a `done` (a dropped connection). */
    @Volatile var dropAfterEvents = false
    /** The answer before the stream starts (a plain problem). */
    @Volatile var problem: Triple<Int, String, String>? = null

    init { desk.fallback { r -> handle(r) } }

    fun defaultScript(): List<Pair<String, JsonObject>> = listOf(
        "delta" to buildJsonObject { put("text", "Hello") }, "delta" to buildJsonObject { put("text", " there") },
        "done" to buildJsonObject { put("text_html", "<p>Hello there</p>"); put("sources", JsonArray(emptyList())); put("handoff", false); put("action", JsonNull); put("procedures", JsonArray(emptyList())); put("usd", 0.03) },
    )

    private fun event(name: String, data: JsonObject) = "event: $name\ndata: ${Json.encodeToString(JsonObject.serializer(), data)}\n\n"

    private fun handle(r: RecordedRequest): MockResponse? {
        if (r.url.encodedPath != "/v1/ai/agent/playground" || r.method != "POST") return null
        if (role != "admin") return Answers.forbidden()
        if (!instanceEnabled) return Answers.problem(404, "ai_disabled", "AI is not enabled on this instance.")
        problem?.let { return Answers.problem(it.first, it.second, it.third) }
        val body = Answers.parse(r.bodyText)
        val messages = (body["messages"] as? JsonArray)?.map { it as JsonObject } ?: return Answers.invalid("expected required property messages to be present")
        if (messages.size !in 1..40 || (messages.last()["role"] as JsonPrimitive).content != "visitor") return Answers.invalid("messages must be 1 to 40, the last from the visitor")
        for (m in messages) {
            val t = (m["text"] as JsonPrimitive).content.trim()
            if (t.isEmpty() || t.codePointCount(0, t.length) > 4000) return Answers.invalid("each message text must be 1 to 4000 characters")
        }
        for (k in body.keys) if (k !in listOf("messages", "settings", "visitor")) return Answers.invalid("unexpected property $k")
        ((body["settings"] as? JsonObject)?.get("bot_id") as? JsonPrimitive)?.content?.let { if (it !in bots) return Answers.invalid("bot_id must be a bot of this workspace") }
        calls++
        if (calls > perMinute) return Answers.problem(429, "rate_limited", "Too many playground runs. Try again in a minute.")
        bodies += body
        val text = script.joinToString("") { (n, d) -> event(n, d) }.let { if (dropAfterEvents) it.substringBeforeLast("event: done") else it }
        val b = MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body(text)
        if (bytesPer40ms > 0) b.throttleBody(bytesPer40ms, 40, TimeUnit.MILLISECONDS)
        return b.build()
    }

    fun lastBody(): JsonObject = bodies.last()
}
