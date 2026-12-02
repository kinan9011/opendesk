package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.stores.Desk
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The agent overview of the model server, written from `internal/ai/agent_api.go` (report 146: admin and `settings:read`; `reportRange` 337: `from` and `to` as RFC 3339 or `YYYY-MM-DD`, a date `to` is
 * inclusive, `to` after `from` and at most 367 days apart else `422 validation_failed`), `setup_api.go` 15 (admin) and `agent_review.go` (review 92: `{data}`, admin; dismiss 107: 204, an unknown reply `404`;
 * improve 77: 201, question 3..4000 and answer 1..4000 after a trim, `422 limit_reached` only with `save_test` while 200 tests exist, `503 knowledge_unavailable`, an unknown `message_id` `404`).
 * The rules are this model's own copy. A key's answer is replayed by the `Desk`.
 */
class OverviewServer(desk: Desk) {
    @Volatile var role = "admin"
    val review = LinkedHashMap<String, JsonObject>()
    var report: JsonObject = buildJsonObject {
        put("conversations", 10); put("replies", 14); put("resolved", 6); put("handoffs", 2); put("usd", 1.25)
        put("ratings", buildJsonObject { put("up", 3); put("down", 1) })
        put("by_day", JsonArray(listOf(buildJsonObject { put("date", "2026-01-01"); put("conversations", 4); put("replies", 5); put("resolved", 2); put("handoffs", 1) })))
        put("tools", JsonArray(listOf(buildJsonObject { put("tool", "shop__lookup_order"); put("calls", 8); put("errors", 1) })))
        put("gaps", JsonArray(listOf(buildJsonObject { put("question", "Do you ship to Norway?"); put("count", 3) })))
    }
    var setup: JsonObject = buildJsonObject {
        put("done_count", 2); put("total", 6); put("complete", false)
        put("steps", JsonArray(listOf(
            buildJsonObject { put("id", "ai_on"); put("title", "Turn on AI"); put("description", "x"); put("done", true); put("optional", false); put("href", "https://evil.example/ai") },
            buildJsonObject { put("id", "knowledge"); put("title", "Give it something to know"); put("description", "x"); put("done", false); put("optional", false); put("href", "/settings/ai/knowledge") },
            buildJsonObject { put("id", "something_new"); put("title", "A step the app does not know"); put("description", "x"); put("done", false); put("optional", true); put("href", "/settings/x") },
        )))
    }
    val dismissed = mutableListOf<String>()
    val improved = mutableListOf<JsonObject>()
    var tests = 0
    @Volatile var failNext: Pair<Int, String>? = null
    @Volatile var snippetsAvailable = true
    /** The next report request waits on this until a test releases it (then the field is cleared): the late answer of an earlier range, with no timing. */
    @Volatile var holdNextReport: java.util.concurrent.CountDownLatch? = null
    /** The report's `conversations` is the number of days asked for, so an answer for one range cannot pass for another. */
    @Volatile var byRange = false

    init { desk.fallback { r -> handle(r) } }

    fun seedReview(id: String, ticket: String = "t-$id", reason: String = "rated_down", question: String = "Where is my order?", answer: String = "It ships soon.") {
        review[id] = buildJsonObject {
            put("id", id); put("ticket_id", ticket); put("ticket_number", 41); put("reason", reason); put("question", question); put("answer", answer); put("contact_name", "Ada"); put("created_at", "2026-01-01T00:00:00Z")
        }
    }

    private fun chars(s: String) = s.codePointCount(0, s.length)
    private fun problem(code: Int, kind: String, detail: String) = Answers.problem(code, kind, detail)

    private fun dateOf(v: String): java.time.LocalDate? = runCatching { java.time.LocalDate.parse(v) }.getOrNull()

    private fun handle(r: RecordedRequest): MockResponse? {
        val path = r.url.encodedPath.removePrefix("/v1/")
        if (!path.startsWith("ai/agent/")) return null
        if (role != "admin") return Answers.forbidden()
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val parts = path.removePrefix("ai/agent/").split('/')
        return when {
            r.method == "GET" && parts == listOf("report") -> {
                holdNextReport?.let { holdNextReport = null; it.await(10, java.util.concurrent.TimeUnit.SECONDS) }
                val from = r.url.queryParameter("from")?.let(::dateOf); val to = r.url.queryParameter("to")?.let(::dateOf)
                when {
                    from == null || to == null -> Answers.invalid("from must be an RFC 3339 time or a YYYY-MM-DD date.")
                    !to.plusDays(1).isAfter(from) || java.time.temporal.ChronoUnit.DAYS.between(from, to.plusDays(1)) > 367 -> Answers.invalid("to must be after from, at most a year apart.")
                    byRange -> Answers.one(200, JsonObject(report + ("conversations" to JsonPrimitive(java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1))))
                    else -> Answers.one(200, report)
                }
            }
            r.method == "GET" && parts == listOf("setup") -> Answers.one(200, setup)
            r.method == "GET" && parts == listOf("review") -> Answers.one(200, buildJsonObject { put("data", JsonArray(review.values.toList())) })
            r.method == "POST" && parts.size == 3 && parts[0] == "review" && parts[2] == "dismiss" ->
                if (parts[1] !in review) Answers.notFound("Agent reply") else { review.remove(parts[1]); dismissed += parts[1]; Answers.empty204() }
            r.method == "POST" && parts == listOf("improve") -> improve(Answers.parse(r.bodyText))
            else -> null
        }
    }

    private fun improve(b: JsonObject): MockResponse {
        fun s(k: String) = (b[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        val saveTest = (b["save_test"] as? JsonPrimitive)?.content == "true"
        if (chars(s("question")) !in 3..4000) return Answers.invalid("question must be 3 to 4000 characters")
        if (chars(s("answer")) !in 1..4000) return Answers.invalid("answer must be 1 to 4000 characters")
        if (!snippetsAvailable) return problem(503, "knowledge_unavailable", "Knowledge sources are not available.")
        if (saveTest && tests >= 200) return problem(422, "limit_reached", "A workspace can have at most 200 tests.")
        val mid = (b["message_id"] as? JsonPrimitive)?.content
        if (mid != null && mid !in review) return Answers.notFound("Agent reply")
        if (mid != null) review.remove(mid)
        if (saveTest) tests++
        improved += b
        return Answers.one(201, buildJsonObject { put("source", buildJsonObject { put("id", "src-1"); put("kind", "snippet"); put("name", "Answer") }); put("test", kotlinx.serialization.json.JsonNull) })
    }
}
