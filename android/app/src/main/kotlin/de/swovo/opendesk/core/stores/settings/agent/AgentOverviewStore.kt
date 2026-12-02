package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.agent.OverviewRules
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicBoolean

/** The fixed lines of the overview: a refusal of the server is told by its code, never by its own words. */
object OverviewText {
    const val TEST_LIMIT = "This workspace has 200 tests already. Remove one before saving this answer as a test."
    const val KNOWLEDGE_UNAVAILABLE = "Knowledge sources aren't available right now. Try again later."
    const val REPLY_GONE = "That reply isn't here any more."
    const val INVALID = "That can't be saved. Check the question and the answer."
    val LINES = mapOf("limit_reached" to TEST_LIMIT, "knowledge_unavailable" to KNOWLEDGE_UNAVAILABLE, "validation_failed" to INVALID, "ai_disabled" to AgentText.AI_DISABLED)
}

data class ReportDay(val date: String, val conversations: Int, val resolved: Int, val handoffs: Int)
data class ToolUse(val tool: String, val calls: Int, val errors: Int)
data class KnowledgeGap(val question: String, val count: Int)

/** `GET /v1/ai/agent/report` as the page shows it. Every text of it is cut and cleaned here; the money is the server's own figure. */
data class OverviewReport(
    val conversations: Int, val replies: Int, val resolved: Int, val handoffs: Int, val up: Int, val down: Int, val usd: Double,
    val byDay: List<ReportDay>, val tools: List<ToolUse>, val gaps: List<KnowledgeGap>,
) {
    val empty: Boolean get() = conversations == 0 && replies == 0

    companion object {
        private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0
        private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        private fun JsonObject.rows(k: String) = (this[k] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

        fun parse(o: JsonObject): OverviewReport {
            val ratings = o["ratings"] as? JsonObject ?: JsonObject(emptyMap())
            return OverviewReport(
                o.int("conversations"), o.int("replies"), o.int("resolved"), o.int("handoffs"), ratings.int("up"), ratings.int("down"), (o["usd"] as? JsonPrimitive)?.doubleOrNull?.coerceAtLeast(0.0) ?: 0.0,
                o.rows("by_day").take(400).map { ReportDay(PlainText.clean(it.str("date"), 12), it.int("conversations"), it.int("resolved"), it.int("handoffs")) },
                o.rows("tools").take(200).map { ToolUse(PlainText.clean(it.str("tool"), 80), it.int("calls"), it.int("errors")) },
                o.rows("gaps").take(100).map { KnowledgeGap(PlainText.block(it.str("question"), 300), it.int("count")) },
            )
        }
    }
}

data class SetupStep(val id: String, val title: String, val done: Boolean, val optional: Boolean)
data class OverviewSetup(val done: Int, val total: Int, val complete: Boolean, val steps: List<SetupStep>) {
    companion object {
        fun parse(o: JsonObject): OverviewSetup = OverviewSetup(
            ((o["done_count"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0), ((o["total"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0), (o["complete"] as? JsonPrimitive)?.booleanOrNull == true,
            (o["steps"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(20).mapNotNull { s ->
                val id = (s["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.length in 1..40 } ?: return@mapNotNull null
                SetupStep(id, PlainText.clean((s["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty(), 80), (s["done"] as? JsonPrimitive)?.booleanOrNull == true, (s["optional"] as? JsonPrimitive)?.booleanOrNull == true)
            },
        )
    }
}

/** One agent reply that needs a look. The visitor's question and the agent's answer are workspace data: they live in this list only, as plain text. */
data class ReviewItem(val id: String, val ticketId: String, val number: Long, val ratedDown: Boolean, val question: String, val answer: String, val contact: String) {
    companion object {
        fun parse(o: JsonObject): ReviewItem? {
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            val id = s("id").takeIf(Ids::ok) ?: return null
            val ticket = s("ticket_id").takeIf(Ids::ok) ?: return null
            return ReviewItem(id, ticket, (o["ticket_number"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0, s("reason") == "rated_down", PlainText.block(s("question"), 500), PlainText.block(s("answer"), 1000), PlainText.clean(s("contact_name"), 60))
        }
    }
}

/** Three reads, each with its own loaded and error: a read that failed is its own error row, never zeros, "done" or "nothing to review". */
data class OverviewState(
    val range: OverviewRules.Range = OverviewRules.Range.Month,
    val report: OverviewReport? = null, val reportLoaded: Boolean = false, val reportError: String? = null,
    val setup: OverviewSetup? = null, val setupLoaded: Boolean = false, val setupError: String? = null,
    val review: List<ReviewItem> = emptyList(), val reviewLoaded: Boolean = false, val reviewError: String? = null,
    /** The review rows a write is running for. */
    val busy: Set<String> = emptySet(),
)

/**
 * The agent overview (`internal/ai/agent_api.go` report 146, `setup_api.go` 15, `agent_review.go` review 92, dismiss 107, improve 77): how the widget agent did over a range, the setup checklist and the replies that need a look.
 * The page is for admins (every route is admin plus `settings:read` or `settings:write`). A report for a range that is no longer the open one is dropped when it arrives. Writes go one at a time: a dismiss is
 * removed from the list only after the server answered (or said it is gone), and a better answer is one attempt keyed by a salted digest, so no typed text sits in a key object.
 */
class AgentOverviewStore(
    private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val scope: CoroutineScope,
    private val today: () -> LocalDate = { LocalDate.now(ZoneOffset.UTC) },
) : SettingsStore {
    private val mutable = MutableStateFlow(OverviewState())
    val state: StateFlow<OverviewState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val improveKey = AttemptKey()
    private val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
    private val write = Capability.write(SettingsPage.AgentOverview)
    @Volatile private var reportGeneration = 0
    private val reloadingReview = AtomicBoolean(false)
    @Volatile private var reviewAgain = false

    fun canWrite(): Boolean = gate.offers(write)

    suspend fun load() { loadReport(); loadSetup(); loadReview() }

    suspend fun setRange(range: OverviewRules.Range) {
        if (range == mutable.value.range && mutable.value.reportLoaded && mutable.value.reportError == null) return
        reportGeneration++
        mutable.value = mutable.value.copy(range = range, report = null, reportLoaded = false, reportError = null)
        loadReport()
    }

    suspend fun loadReport() {
        val gen = ++reportGeneration
        val range = mutable.value.range
        val (from, to) = OverviewRules.dates(range, today())
        try {
            val raw = api.get<JsonObject>("v1/ai/agent/report", mapOf("from" to from, "to" to to), bound.scope)
            if (gen == reportGeneration && bound.live()) mutable.value = mutable.value.copy(report = OverviewReport.parse(raw), reportLoaded = true, reportError = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == reportGeneration && bound.live()) mutable.value = mutable.value.copy(report = null, reportLoaded = true, reportError = error.userMessage)
        }
    }

    suspend fun loadSetup() {
        try {
            val raw = api.get<JsonObject>("v1/ai/agent/setup", emptyMap(), bound.scope)
            if (bound.live()) mutable.value = mutable.value.copy(setup = OverviewSetup.parse(raw), setupLoaded = true, setupError = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (bound.live()) mutable.value = mutable.value.copy(setup = null, setupLoaded = true, setupError = error.userMessage)
        }
    }

    suspend fun loadReview() {
        try {
            val raw = api.get<JsonObject>("v1/ai/agent/review", emptyMap(), bound.scope)
            val items = (raw["data"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull(ReviewItem::parse).take(50)
            if (bound.live()) mutable.value = mutable.value.copy(review = items, reviewLoaded = true, reviewError = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (bound.live()) mutable.value = mutable.value.copy(review = emptyList(), reviewLoaded = true, reviewError = error.userMessage)
        }
    }

    private fun setBusy(id: String, on: Boolean) { if (bound.live()) mutable.value = mutable.value.copy(busy = if (on) mutable.value.busy + id else mutable.value.busy - id) }
    private fun removeFromReview(id: String) { if (bound.live()) mutable.value = mutable.value.copy(review = mutable.value.review.filter { it.id != id }) }

    /** Takes a reply off the queue. Null when it is gone from the list; otherwise the line to show. A reply the server no longer knows leaves the list too. */
    suspend fun dismiss(messageId: String): String? {
        if (!gate.offers(write)) return RefusalText.Write
        if (!Ids.ok(messageId)) return SettingsText.GONE
        if (mutable.value.review.none { it.id == messageId }) return SettingsText.GONE
        setBusy(messageId, true)
        try {
            val result = sender.attempt { api.post<EmptyBody>("v1/ai/agent/review/${Ids.require(messageId)}/dismiss", null, bound.scope) }
            val failure = result.exceptionOrNull()
            if (failure == null) { removeFromReview(messageId); return null }
            if (failure.statusOrZero == 404) { removeFromReview(messageId); return OverviewText.REPLY_GONE }
            gate.refuseFrom(write, failure)
            return AgentText.line(failure, OverviewText.LINES)
        } finally {
            setBusy(messageId, false)
        }
    }

    /**
     * Saves a better answer as a snippet the agent answers from at once, and optionally as a test. [messageId] is the reply it improves (it leaves the queue); null saves an answer on its own.
     * One attempt: a retry of the same text is the same request under the same key (a lost answer replays); the key is made from a salted digest of the body.
     */
    suspend fun improve(messageId: String?, question: String, answer: String, saveTest: Boolean): String? {
        if (!gate.offers(write)) return RefusalText.Write
        if (messageId != null && !Ids.ok(messageId)) return SettingsText.GONE
        OverviewRules.improveProblem(question, answer)?.let { return it }
        val body = buildJsonObject {
            put("question", question.trim()); put("answer", answer.trim())
            messageId?.let { put("message_id", it) }
            if (saveTest) put("save_test", true)
        }
        val key = improveKey.forBody(ToolsStore.saltedDigest(salt, body.toString()))
        val id = messageId ?: "new"
        setBusy(id, true)
        try {
            val result = sender.attempt { api.post<JsonObject>("v1/ai/agent/improve", body, bound.scope, idempotencyKey = key) }
            val failure = result.exceptionOrNull()
            if (failure != null) {
                if (failure.statusOrZero == 404 && messageId != null) { removeFromReview(messageId); return OverviewText.REPLY_GONE }
                gate.refuseFrom(write, failure)
                return AgentText.line(failure, OverviewText.LINES)
            }
            improveKey.reset()
            if (messageId != null) removeFromReview(messageId)
            return null
        } finally {
            setBusy(id, false)
        }
    }

    override fun handle(update: RealtimeUpdate) {
        when {
            update is RealtimeUpdate.Resync -> scope.launch { load() }
            update is RealtimeUpdate.Event && update.envelope.type == "ai_agent_review.updated" -> reloadReview()
        }
    }

    /** One reload at a time; an event that arrives during it asks for one more (lesson 12). */
    private fun reloadReview() {
        if (!reloadingReview.compareAndSet(false, true)) { reviewAgain = true; return }
        scope.launch {
            try {
                do { reviewAgain = false; loadReview() } while (reviewAgain)
            } finally { reloadingReview.set(false) }
        }
    }

    override fun stop() { reportGeneration++; mutable.value = OverviewState() }
}
