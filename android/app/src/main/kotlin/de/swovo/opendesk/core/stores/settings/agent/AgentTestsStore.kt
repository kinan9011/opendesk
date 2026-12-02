package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicBoolean

/** The tools and procedures a test may name, read for its form: a list that could not be read is an error and offers no picker (the value can still be typed). */
data class TestChoices(
    val loaded: Boolean = false, val tools: List<String> = emptyList(), val toolsError: String? = null, val procedures: List<Pair<String, String>> = emptyList(), val proceduresError: String? = null,
)

/**
 * The runs of the agent's tests. [openId] is the run whose results [detail] holds (a read for another run, started earlier, is dropped when it arrives). A run costs AI balance: starting one is one attempt
 * per tap (its key is kept for the same request and replayed after a lost answer), one at a time, and the cost shown is the server's figure. Progress comes from events; a resync reads again.
 */
data class RunsState(
    val runs: List<JsonObject> = emptyList(), val loaded: Boolean = false, val error: String? = null, val openId: String? = null, val detail: JsonObject? = null, val detailError: String? = null,
)

class TestRunsStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate) {
    private val mutable = MutableStateFlow(RunsState())
    val state: StateFlow<RunsState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val startKey = AttemptKey()
    @Volatile private var generation = 0
    private val write = Capability.write(SettingsPage.Tests)

    private fun idOf(o: JsonObject) = (o["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(Ids::ok)

    suspend fun load() {
        try {
            val raw = api.get<JsonObject>("v1/ai/agent/test-runs", emptyMap(), bound.scope)
            val runs = (raw["data"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter { idOf(it) != null }.take(20)
            if (bound.live()) mutable.value = mutable.value.copy(runs = runs, loaded = true, error = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (bound.live()) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    /** Reads one run with its results. An answer for a run that is no longer the open one is dropped. */
    suspend fun open(runId: String) {
        if (!Ids.ok(runId)) return
        val gen = ++generation
        mutable.value = mutable.value.copy(openId = runId, detail = null, detailError = null)
        try {
            val raw = api.get<JsonObject>("v1/ai/agent/test-runs/${Ids.require(runId)}", emptyMap(), bound.scope)
            if (gen == generation && bound.live() && idOf(raw) == runId) mutable.value = mutable.value.copy(detail = raw, detailError = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation && bound.live()) mutable.value = mutable.value.copy(detailError = error.userMessage)
        }
    }

    fun closeDetail() { generation++; mutable.value = mutable.value.copy(openId = null, detail = null, detailError = null) }

    /** Starts a run of [testIds] (every test when null) and opens it. Null when it started; otherwise the line to show. */
    suspend fun start(testIds: List<String>?): String? {
        if (!gate.offers(write)) return RefusalText.Write
        if (testIds != null && testIds.any { !Ids.ok(it) }) return SettingsText.GONE
        val body = buildJsonObject { testIds?.let { ids -> put("test_ids", JsonArray(ids.map { JsonPrimitive(it) })) } }
        val result = sender.attempt { api.post<JsonObject>("v1/ai/agent/test-runs", body, bound.scope, idempotencyKey = startKey.forBody(body.toString())) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            gate.refuseFrom(write, failure)
            return AgentText.line(failure, mapOf("run_in_progress" to AgentText.RUN_ACTIVE, "no_tests" to AgentText.NO_TESTS, "ai_disabled" to AgentText.AI_DISABLED, "rate_limited" to AgentText.RUN_RATE, "not_found" to AgentText.TEST_GONE))
        }
        startKey.reset()
        val run = result.getOrNull() ?: return null
        applyRun(run)
        idOf(run)?.let { open(it) }
        return null
    }

    /** Stops a run: the tests answered so far keep their results. A refusal leaves the run as it is. */
    suspend fun cancel(runId: String): String? {
        if (!gate.offers(write)) return RefusalText.Write
        if (!Ids.ok(runId)) return SettingsText.GONE
        val result = sender.attempt { api.post<JsonObject>("v1/ai/agent/test-runs/${Ids.require(runId)}/cancel", null, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { load(); return SettingsText.GONE }
            gate.refuseFrom(write, failure)
            return failure.userMessage
        }
        result.getOrNull()?.let { applyRun(it) }
        return null
    }

    /** A run the server told of (an answer, or an event): it replaces the row of that run, or joins at the top. The open run's counts follow; its results stay. */
    fun applyRun(run: JsonObject) {
        val id = idOf(run) ?: return
        if (!bound.live()) return
        val now = mutable.value
        val rest = now.runs.filter { idOf(it) != id }
        val runs = if (now.runs.any { idOf(it) == id }) now.runs.map { if (idOf(it) == id) run else it } else (listOf(run) + rest).take(20)
        val detail = now.detail?.takeIf { idOf(it) == id }?.let { JsonObject(run + ("results" to (it["results"] ?: JsonArray(emptyList())))) } ?: now.detail
        mutable.value = now.copy(runs = runs, detail = detail)
    }

    /** A result event for the open run: it replaces that test's result there. A result for another run is not shown. */
    fun applyResult(result: JsonObject) {
        val runId = (result["run_id"] as? JsonPrimitive)?.content ?: return
        val testId = (result["test_id"] as? JsonPrimitive)?.content ?: return
        val now = mutable.value
        val detail = now.detail ?: return
        if (now.openId != runId || idOf(detail) != runId) return
        val results = (detail["results"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter { (it["test_id"] as? JsonPrimitive)?.content != testId } + result
        mutable.value = now.copy(detail = JsonObject(detail + ("results" to JsonArray(results))))
    }

    fun stop() { generation++; mutable.value = RunsState() }
}

/** The agent's saved tests (`/v1/ai/agent/tests`) with their runs and the tools and procedures a test may name. */
class AgentTestsStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val scope: CoroutineScope) : SettingsStore {
    val tests = SpecListStore(api, bound, gate, scope, AgentSpecs.tests)
    val runs = TestRunsStore(api, bound, gate)
    private val choicesState = MutableStateFlow(TestChoices())
    val choices: StateFlow<TestChoices> = choicesState.asStateFlow()
    private val reloadingRuns = AtomicBoolean(false)

    fun canWrite(): Boolean = tests.canWrite()

    suspend fun load() { tests.load(); runs.load(); loadChoices() }

    private val toolKey = Regex("^[a-zA-Z0-9_-]+$")
    private val slugRe = Regex("^[a-z0-9_]{1,24}$")

    suspend fun loadChoices() {
        var tools = emptyList<String>(); var toolsError: String? = null
        var procedures = emptyList<Pair<String, String>>(); var proceduresError: String? = null
        try {
            val raw = api.get<JsonObject>("v1/ai/mcp-servers", emptyMap(), bound.scope)
            tools = (raw["data"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().flatMap { server ->
                val slug = (server["slug"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { slugRe.matches(it) } ?: return@flatMap emptyList()
                (server["tools"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { t ->
                    val name = (t["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { toolKey.matches(it) } ?: return@mapNotNull null
                    "${slug}__$name".takeIf { it.length <= 64 }
                }
            }.take(200)
        } catch (cancelled: CancellationException) { throw cancelled } catch (error: Throwable) { toolsError = error.userMessage }
        try {
            val raw = api.get<JsonObject>("v1/ai/procedures", emptyMap(), bound.scope)
            procedures = (raw["data"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { p ->
                val id = (p["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(Ids::ok) ?: return@mapNotNull null
                id to ((p["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: id)
            }.take(100)
        } catch (cancelled: CancellationException) { throw cancelled } catch (error: Throwable) { proceduresError = error.userMessage }
        if (bound.live()) choicesState.value = TestChoices(true, tools, toolsError, procedures, proceduresError)
    }

    override fun handle(update: RealtimeUpdate) {
        tests.handle(update)
        when {
            update is RealtimeUpdate.Resync -> if (reloadingRuns.compareAndSet(false, true)) scope.launch { try { runs.load(); runs.state.value.openId?.let { runs.open(it) } } finally { reloadingRuns.set(false) } }
            update is RealtimeUpdate.Event -> when (update.envelope.type) {
                "ai_agent_test_run.created", "ai_agent_test_run.updated" -> ((update.envelope.data as? JsonObject)?.get("run") as? JsonObject)?.let { runs.applyRun(it) }
                "ai_agent_test_result.updated" -> ((update.envelope.data as? JsonObject)?.get("result") as? JsonObject)?.let { result ->
                    runs.applyResult(result)
                    val testId = (result["test_id"] as? JsonPrimitive)?.content
                    tests.state.value.items.firstOrNull { (it["id"] as? JsonPrimitive)?.content == testId }?.let { t -> tests.adoptRecord(JsonObject(t + ("last_result" to result))) }
                }
            }
        }
    }

    override fun stop() { tests.stop(); runs.stop() }
}
