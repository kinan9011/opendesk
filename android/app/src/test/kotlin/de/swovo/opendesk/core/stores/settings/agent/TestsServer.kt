package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.Huma
import de.swovo.opendesk.core.stores.settings.K
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The agent's tests and runs of the model server, written from `internal/ai/agent_tests.go` and `agent_test_runs.go` (the rules are this model's own copy): list 136 (admin, `{data}` oldest first), create 150 (huma
 * `AgentTestInput` 54: name <= 200, messages 1..6 of {role visitor|agent, text <= 4000}, expectations 1..10 of {kind (seven), value <= 1000}; `cleanMessages` 260: each text 1..4000 characters, the last the visitor's;
 * `cleanExpectations` 283: a value per kind, repeats dropped, never both a handoff and no handoff; `cleanTestName` 243; 200 tests at most `422 limit_reached`), update 186, delete 203 (204); runs: start 81 /
 * `startRun` 166 (`404 ai_disabled` without a provider, 60 an hour `429 rate_limited`, `409 run_in_progress` while one is queued or running, an unknown test id `404`, no tests `422 no_tests`; `202` with the run),
 * list 97 (the 20 latest, newest first), get 111 (with `results`), cancel 127. A run is progressed by the test (`finish`, `result`), as the job would. The run's and a result's `error` are fixed messages.
 */
class TestsServer(desk: Desk) {
    @Volatile var role = "admin"
    @Volatile var instanceEnabled = true
    val tests = LinkedHashMap<String, JsonObject>()
    val runs = LinkedHashMap<String, JsonObject>()
    val results = HashMap<String, MutableList<JsonObject>>()
    val writes = mutableListOf<String>()
    @Volatile var failNext: Pair<Int, String>? = null
    @Volatile var delayMs = 0L
    @Volatile var hourlyLimit = 60
    @Volatile var runDetailDelayMs = 0L
    /** The real list is the last 20; this answers with every run so the app's own cap is what is tested. */
    @Volatile var unboundedRuns = false
    private var starts = 0
    private var next = 100

    init { desk.fallback { r -> handle(r) } }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun rune(s: String) = s.codePointCount(0, s.length)

    fun seedTest(id: String, name: String, messages: List<Pair<String, String>> = listOf("visitor" to "Can I get a refund?"), expectations: List<Pair<String, String>> = listOf("mentions" to "14 days"), last: JsonObject? = null): JsonObject {
        val o = buildJsonObject {
            put("id", id); put("name", name)
            put("messages", JsonArray(messages.map { (r, t) -> buildJsonObject { put("role", r); put("text", t) } }))
            put("expectations", JsonArray(expectations.map { (k, v) -> buildJsonObject { put("kind", k); put("value", v) } }))
            put("visitor", JsonNull); put("last_result", last ?: JsonNull); put("created_at", "2026-01-01T00:00:00Z"); put("updated_at", "2026-01-01T00:00:00Z")
        }
        tests[id] = o
        return o
    }

    fun seedRun(id: String, status: String = "done", ids: List<String> = tests.keys.toList(), passed: Int = 0, failed: Int = 0, errored: Int = 0, usd: Double = 0.05, error: String? = null): JsonObject {
        val o = buildJsonObject {
            put("id", id); put("status", status); put("draft", false); put("test_ids", JsonArray(ids.map { JsonPrimitive(it) })); put("total", ids.size); put("passed", passed); put("failed", failed); put("errored", errored)
            put("usd", usd); put("error", error?.let { JsonPrimitive(it) } ?: JsonNull); put("created_at", "2026-01-02T00:00:00Z"); put("started_at", JsonNull); put("finished_at", JsonNull)
        }
        runs[id] = o
        return o
    }

    fun result(runId: String, testId: String, status: String = "passed", answerHtml: String = "<p>Within 14 days.</p>", previous: String? = null, error: String? = null, checks: List<Triple<String, String, Boolean>> = listOf(Triple("mentions", "14 days", true))): JsonObject {
        val o = buildJsonObject {
            put("run_id", runId); put("test_id", testId); put("status", status); put("answer_html", answerHtml); put("handoff", false); put("tools", JsonArray(emptyList())); put("sources", JsonArray(emptyList()))
            put("procedures", JsonArray(emptyList())); put("action", JsonNull)
            put("checks", JsonArray(checks.map { (k, v, ok) -> buildJsonObject { put("kind", k); put("value", v); put("passed", ok); put("reason", if (ok) "It does." else "It does not.") } }))
            put("error", error?.let { JsonPrimitive(it) } ?: JsonNull); put("usd", 0.01); put("draft", false); put("previous_status", previous?.let { JsonPrimitive(it) } ?: JsonNull); put("finished_at", "2026-01-02T00:01:00Z")
        }
        results.getOrPut(runId) { mutableListOf() }.removeAll { str(it, "test_id") == testId }
        results.getValue(runId) += o
        return o
    }

    private fun active() = runs.values.any { str(it, "status") == "queued" || str(it, "status") == "running" }

    private fun handle(r: RecordedRequest): MockResponse? {
        val parts = r.url.encodedPath.removePrefix("/v1/").split('/')
        if (parts.size < 3 || parts[0] != "ai" || parts[1] != "agent") return null
        if (role != "admin") return Answers.forbidden()
        val tail = parts.drop(2)
        return when {
            tail == listOf("tests") && r.method == "GET" -> Answers.one(200, buildJsonObject { put("data", JsonArray(tests.values.toList())) })
            tail == listOf("tests") && r.method == "POST" -> createTest(Answers.parse(r.bodyText))
            tail.size == 2 && tail[0] == "tests" && r.method == "GET" -> tests[tail[1]]?.let { Answers.one(200, it) } ?: Answers.notFound("Test")
            tail.size == 2 && tail[0] == "tests" && r.method == "PATCH" -> patchTest(tail[1], Answers.parse(r.bodyText))
            tail.size == 2 && tail[0] == "tests" && r.method == "DELETE" -> deleteTest(tail[1])
            tail == listOf("test-runs") && r.method == "POST" -> startRun(Answers.parse(r.bodyText))
            tail == listOf("test-runs") && r.method == "GET" -> Answers.one(200, buildJsonObject { put("data", JsonArray(runs.values.toList().reversed().let { if (unboundedRuns) it else it.take(20) })) })
            tail.size == 2 && tail[0] == "test-runs" && r.method == "GET" -> runDetail(tail[1])
            tail.size == 3 && tail[0] == "test-runs" && tail[2] == "cancel" && r.method == "POST" -> cancelRun(tail[1])
            else -> null
        }
    }

    // ---- the server's own rules ----

    private fun testName(raw: String): String {
        val m = raw.map { if (Character.getType(it) == Character.CONTROL.toInt() || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it }.joinToString("")
        val n = m.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return if (rune(n) > 100) n.substring(0, n.offsetByCodePoints(0, 99)).trim() + "…" else n
    }

    private fun messages(list: List<JsonObject>): Pair<JsonArray?, String> {
        if (list.size !in 1..6) return null to "messages must be 1 to 6"
        val out = list.map { m ->
            val role = str(m, "role") ?: ""
            if (role != "visitor" && role != "agent") return null to "each message role must be visitor or agent"
            val t = str(m, "text").orEmpty().trim()
            if (t.isEmpty() || rune(t) > 4000) return null to "each message text must be 1 to 4000 characters"
            buildJsonObject { put("role", role); put("text", t) }
        }
        if (str(out.last(), "role") != "visitor") return null to "the last message must be the visitor's"
        return JsonArray(out) to ""
    }

    private val kinds = listOf("mentions", "not_mentions", "handoff", "no_handoff", "uses_tool", "cites_knowledge", "uses_procedure")

    private fun expectations(list: List<JsonObject>): Pair<JsonArray?, String> {
        if (list.size !in 1..10) return null to "expectations must be 1 to 10"
        val out = mutableListOf<Pair<String, String>>()
        val seen = mutableSetOf<String>()
        for (e in list) {
            val kind = str(e, "kind") ?: ""
            val v = str(e, "value").orEmpty().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            val value = when (kind) {
                "mentions", "not_mentions" -> { if (v.isEmpty() || rune(v) > 1000) return null to "$kind needs a value of 1 to 1000 characters"; v }
                "uses_tool" -> { if (!Regex("^[a-zA-Z0-9_-]{1,64}$").matches(v)) return null to "uses_tool needs the tool as <server_slug>__<tool>"; v }
                "uses_procedure" -> { if (!Regex("^[A-Za-z0-9_-]{1,64}$").matches(v)) return null to "uses_procedure needs the procedure's id"; v }
                "handoff", "no_handoff", "cites_knowledge" -> ""
                else -> return null to "unknown expectation kind $kind"
            }
            if (seen.add(kind + "\u0000" + value.lowercase())) out += kind to value
        }
        if ("handoff\u0000" in seen && "no_handoff\u0000" in seen) return null to "a test can't expect both a handoff and no handoff"
        return JsonArray(out.map { (k, v) -> buildJsonObject { put("kind", k); put("value", v) } }) to ""
    }

    private val msgSchema = K.Obj(mapOf("role" to K.Str(enum = listOf("visitor", "agent")), "text" to K.Str(max = 4000)))
    private val expSchema = K.Obj(mapOf("kind" to K.Str(enum = kinds), "value" to K.Str(max = 1000)))
    private val createSchema = mapOf("name" to K.Str(max = 200), "messages" to K.Arr(6, msgSchema), "expectations" to K.Arr(10, expSchema), "visitor" to K.Opt(K.Any))
    private val patchSchema = mapOf("name" to K.Opt(K.Str(max = 200)), "messages" to K.Opt(K.Arr(6, msgSchema)), "expectations" to K.Opt(K.Arr(10, expSchema)), "visitor" to K.Opt(K.Any))

    private fun createTest(body: JsonObject): MockResponse {
        Huma.problem(body, createSchema)?.let { return Answers.invalid(it) }
        for (k in listOf("messages", "expectations")) if (k !in body) return Answers.invalid("expected required property $k to be present")
        if (delayMs > 0) Thread.sleep(delayMs)
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val m = messages((body["messages"] as JsonArray).map { it as JsonObject }).let { it.first ?: return Answers.invalid(it.second) }
        val e = expectations((body["expectations"] as JsonArray).map { it as JsonObject }).let { it.first ?: return Answers.invalid(it.second) }
        if (tests.size >= 200) return Answers.problem(422, "limit_reached", "A workspace can have at most 200 tests.")
        val name = str(body, "name")?.let { testName(it) }?.ifEmpty { null } ?: testName(str(m.first() as JsonObject, "text").orEmpty())
        val id = "t${++next}"
        val o = seedTest(id, name, m.map { str(it as JsonObject, "role")!! to str(it, "text")!! }, e.map { str(it as JsonObject, "kind")!! to str(it, "value")!! })
        writes += "POST ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(201, o)
    }

    private fun patchTest(id: String, body: JsonObject): MockResponse {
        Huma.problem(body, patchSchema)?.let { return Answers.invalid(it) }
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val cur = tests[id] ?: return Answers.notFound("Test")
        val m = cur.toMutableMap()
        str(body, "name")?.let { n -> m["name"] = JsonPrimitive(testName(n).ifEmpty { str(cur, "name") ?: "" }) }
        (body["messages"] as? JsonArray)?.let { l -> m["messages"] = messages(l.map { it as JsonObject }).let { it.first ?: return Answers.invalid(it.second) } }
        (body["expectations"] as? JsonArray)?.let { l -> m["expectations"] = expectations(l.map { it as JsonObject }).let { it.first ?: return Answers.invalid(it.second) } }
        tests[id] = JsonObject(m)
        writes += "PATCH $id ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(200, tests.getValue(id))
    }

    private fun deleteTest(id: String): MockResponse {
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        if (tests.remove(id) == null) return Answers.notFound("Test")
        writes += "DELETE $id"
        return Answers.empty204()
    }

    private fun startRun(body: JsonObject): MockResponse {
        Huma.problem(body, mapOf("test_ids" to K.Opt(K.Arr(200, K.Str())), "settings" to K.Opt(K.Any)))?.let { return Answers.invalid(it) }
        if (!instanceEnabled) return Answers.problem(404, "ai_disabled", "AI is not enabled on this instance.")
        if (++starts > hourlyLimit) return Answers.problem(429, "rate_limited", "Too many test runs. Try again later.")
        if (delayMs > 0) Thread.sleep(delayMs)
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        if (active()) return Answers.problem(409, "run_in_progress", "Tests are already running. Wait for that run to finish or stop it.")
        val wanted = (body["test_ids"] as? JsonArray)?.map { (it as JsonPrimitive).content }.orEmpty()
        if (wanted.any { it !in tests }) return Answers.notFound("Test")
        val ids = if (wanted.isEmpty()) tests.keys.toList() else wanted.distinct()
        if (ids.isEmpty()) return Answers.problem(422, "no_tests", "Add a test first.")
        val id = "r${++next}"
        val o = seedRun(id, "queued", ids, usd = 0.0)
        writes += "START ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(202, o)
    }

    private fun runDetail(id: String): MockResponse {
        if (runDetailDelayMs > 0) Thread.sleep(runDetailDelayMs)
        val run = runs[id] ?: return Answers.notFound("Run")
        return Answers.one(200, JsonObject(run + ("results" to JsonArray(results[id].orEmpty()))))
    }

    private fun cancelRun(id: String): MockResponse {
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val run = runs[id] ?: return Answers.notFound("Run")
        if (str(run, "status") == "queued" || str(run, "status") == "running") runs[id] = JsonObject(run + ("status" to JsonPrimitive("cancelled")))
        writes += "CANCEL $id"
        return Answers.one(200, runs.getValue(id))
    }

    fun bodyOf(prefix: String): JsonObject = Answers.parse(writes.last { it.startsWith(prefix) }.substringAfter(' ').let { if (prefix.startsWith("PATCH")) it.substringAfter(' ') else it })
}
