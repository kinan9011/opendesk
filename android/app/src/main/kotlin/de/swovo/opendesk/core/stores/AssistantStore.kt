package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.ai.AiNotice
import de.swovo.opendesk.core.model.AssistantApproval
import de.swovo.opendesk.core.model.AssistantPageContext
import de.swovo.opendesk.core.model.AssistantRunResult
import de.swovo.opendesk.core.model.AssistantSession
import de.swovo.opendesk.core.model.AssistantStep
import de.swovo.opendesk.core.model.AssistantTranscript
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.SseEvent
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.util.UUID

/** A change the person decided on, kept in the turn as the card's result. */
data class Decision(val approval: AssistantApproval, val approved: Boolean)

sealed interface AssistantBlock {
    val id: String
    data class Text(override val id: String, val text: String) : AssistantBlock
    data class Step(override val id: String, val step: AssistantStep) : AssistantBlock
    data class Decided(override val id: String, val decision: Decision) : AssistantBlock
}

data class AssistantTurn(val id: String, val user: Boolean, val text: String = "", val blocks: List<AssistantBlock> = emptyList(), val error: AiNotice? = null) {
    val answer: String get() = blocks.filterIsInstance<AssistantBlock.Text>().joinToString("\n\n") { it.text }
    /** A turn that holds a decision is never sent again: what it decided already ran, or is read back. */
    val retryable: Boolean get() = blocks.none { it is AssistantBlock.Decided }
}

/** A proposal waiting for a decision: the card shows it until it expires. */
data class PendingApproval(val approval: AssistantApproval, val expiresAtMs: Long?) {
    fun expired(nowMs: Long) = expiresAtMs != null && nowMs >= expiresAtMs
}

enum class RunOutcome { None, Done, Failed }

data class AssistantState(
    val session: AssistantSession? = null,
    val turns: List<AssistantTurn> = emptyList(),
    val approval: PendingApproval? = null,
    val running: Boolean = false,
    val deciding: Boolean = false,
    val loading: Boolean = false,
    val loadError: AiNotice? = null,
    val outcome: RunOutcome = RunOutcome.None,
    val finishedRuns: Int = 0,
    val sessionsChanged: Int = 0,
    /** A fixed line about what just failed or was dropped (an approval that expired); never text the model or the server wrote. */
    val notice: AiNotice? = null,
    /** What is typed in the composer and not sent; it lives with the suite (one per account and workspace), so it survives closing the panel and rotation and never crosses accounts. */
    val draft: String = "",
) {
    val title: String? get() = session?.title?.trim()?.takeIf { it.isNotEmpty() }
    val isEmpty: Boolean get() = turns.isEmpty() && session == null
}

/**
 * A conversation with Ollie: streamed answers, tool steps, and approvals for anything that would change data (contracts/ai.md "Ollie").
 * Everything the model writes is untrusted text kept as text. The run, an approval included, lives in the container's [scope], so leaving
 * the screen never cancels a decision in flight. [decide] is the only way to the decision route, and it runs once per approval: the
 * request has one key, a lost answer is read back from the transcript ([reconcile]) instead of being sent again, and a card past
 * its expiry cannot be approved. Nothing here is logged or kept beyond memory.
 */
class AssistantStore(
    private val api: ApiClient,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val mutable = MutableStateFlow(AssistantState())
    val state: StateFlow<AssistantState> = mutable.asStateFlow()
    @Volatile private var runId = 0
    private var runJob: Job? = null
    /** Approvals a decision was already sent for: one request per approval, whatever is tapped again. */
    private val decided = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    // MARK: Conversations

    /** A new chat; refused while a decision is in flight (cancelling it would lose what it did), unless the conversation itself was deleted. */
    fun newChat(force: Boolean = false) {
        if (!force && mutable.value.deciding) return
        cancelRun()
        decided.clear()
        mutable.update { AssistantState(sessionsChanged = it.sessionsChanged + 1) }
    }

    suspend fun open(target: AssistantSession) {
        Ids.require(target.id)
        val cur = mutable.value
        if (cur.deciding) return
        if (target.id == cur.session?.id && cur.turns.isNotEmpty() && cur.loadError == null) return
        cancelRun(); decided.clear()
        mutable.update { it.copy(session = target, turns = emptyList(), approval = null, outcome = RunOutcome.None, loadError = null, loading = true) }
        try {
            val t = api.get<AssistantTranscript>("v1/assistant/sessions/${target.id}")
            if (mutable.value.session?.id != target.id) return
            mutable.update { it.copy(session = t.session, turns = turns(t), approval = t.approval?.let(::pending), loading = false) }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (mutable.value.session?.id == target.id) mutable.update { it.copy(loadError = AiNotice.of(e), loading = false) }
        }
    }

    fun renamed(updated: AssistantSession) { mutable.update { if (it.session?.id == updated.id) it.copy(session = updated) else it } }
    fun deleted(id: String) { if (mutable.value.session?.id == id) newChat(force = true) }

    /** Consecutive assistant items merge into one turn. */
    internal fun turns(t: AssistantTranscript): List<AssistantTurn> {
        val out = mutableListOf<AssistantTurn>()
        for (item in t.items) {
            if (item.role == "user") { out += AssistantTurn(newId(), true, item.text); continue }
            if (out.lastOrNull()?.user != false) out += AssistantTurn(newId(), false)
            val last = out.last()
            val blocks = last.blocks.toMutableList()
            if (item.text.isNotEmpty()) blocks += AssistantBlock.Text(newId(), item.text)
            item.steps.orEmpty().forEach { blocks += AssistantBlock.Step(it.id, it) }
            out[out.lastIndex] = last.copy(blocks = blocks)
        }
        return out
    }

    private fun pending(a: AssistantApproval) = PendingApproval(a, a.expiresAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() })

    // MARK: Runs

    fun setDraft(text: String) { mutable.update { it.copy(draft = text.take(MAX_TEXT)) } }

    /** Sends a message. [context] is built from ids and fixed words only (`PageContext`); the text is exactly what the person typed. */
    fun send(text: String, context: AssistantPageContext?) {
        val trimmed = text.trim().take(MAX_TEXT)
        val st = mutable.value
        if (trimmed.isEmpty() || st.running || st.loading) return
        // A new message expires a waiting proposal on the server; the card goes with it.
        mutable.update { it.copy(approval = null, notice = null, draft = if (it.draft.trim() == trimmed) "" else it.draft, turns = it.turns + AssistantTurn(newId(), true, trimmed) + AssistantTurn(newId(), false)) }
        start {
            if (mutable.value.session == null) {
                val created = api.post<AssistantSession>("v1/assistant/sessions", jsonBody())
                mutable.update { it.copy(session = created, sessionsChanged = it.sessionsChanged + 1) }
            }
            val id = Ids.require(mutable.value.session?.id ?: return@start)
            val body = jsonBody("text" to trimmed, "context" to context?.let { ApiJson.encodeToJsonElement(AssistantPageContext.serializer(), it) })
            consume(events = api.stream("v1/assistant/sessions/$id/messages", body))
        }
    }

    /** Sends the failed message again, in place of the failed answer (the failed turn and its question are replaced, never added to). */
    fun retry(context: AssistantPageContext?) {
        val st = mutable.value
        if (st.running) return
        val failed = st.turns.indexOfLast { it.error != null }
        if (failed < 0 || !st.turns[failed].retryable) return
        val question = st.turns.subList(0, failed).lastOrNull { it.user }
        mutable.update { it.copy(turns = it.turns.subList(0, maxOf(0, failed - if (question == null) 0 else 1))) }
        question?.let { send(it.text, context) }
    }

    fun stop() {
        // A decision in flight is not stopped: it would be cancelled after it may already have run.
        if (!mutable.value.running || mutable.value.deciding) return
        cancelRun()
        // Whatever arrived stays; an answer with nothing in it goes.
        mutable.update { s -> val last = s.turns.lastOrNull(); if (last != null && !last.user && last.blocks.isEmpty() && last.error == null) s.copy(turns = s.turns.dropLast(1)) else s }
    }

    /**
     * The one door to the decision route, only called by the approval card's two buttons. Approving needs the card on screen, an id that
     * is a plain id, no run in flight, and a card that has not expired; the decision is recorded before the request goes out, so a
     * second tap, a rotation or a retry cannot send a second one. Declining an expired card sends nothing.
     */
    fun decide(actionId: String, approve: Boolean) {
        val st = mutable.value
        val pending = st.approval ?: return
        // The decision is for the card the person tapped: if another one is on screen now, nothing is sent.
        if (!Ids.ok(actionId) || pending.approval.actionId != actionId || st.deciding || st.running) return
        if (pending.expired(now())) {
            mutable.update { it.copy(approval = null, notice = AiNotice.NotPending) }
            return
        }
        if (!decided.add(actionId)) return
        val turns = st.turns.toMutableList()
        if (turns.lastOrNull()?.user != false) turns += AssistantTurn(newId(), false)
        val last = turns.last()
        val block = AssistantBlock.Decided("decision-$actionId", Decision(pending.approval, approve))
        val at = last.blocks.indexOfLast { (it as? AssistantBlock.Step)?.step?.actionId == actionId }
        turns[turns.lastIndex] = last.copy(blocks = if (at >= 0) last.blocks.toMutableList().also { it.add(at + 1, block) } else last.blocks + block)
        mutable.update { it.copy(approval = null, turns = turns, deciding = true, notice = null) }
        val key = "assistant-decision-$actionId-${if (approve) "approve" else "deny"}"
        start(deciding = true, onFailure = { error -> onDecisionFailure(actionId, error) }) {
            consume(decision = true, events = api.stream("v1/assistant/actions/$actionId/decision", jsonBody("decision" to if (approve) "approve" else "deny", "token" to pending.approval.token.reveal()), idempotencyKey = key))
        }
    }

    /** A decision whose answer did not arrive: what the server did is read back, never sent again. */
    private suspend fun onDecisionFailure(actionId: String, error: Throwable) {
        when ((error as? ApiError.Problem)?.code) {
            "approval_invalid" -> mutable.update { it.copy(notice = AiNotice.InvalidApproval) }
            "approval_not_pending" -> mutable.update { it.copy(notice = AiNotice.NotPending) }
            else -> mutable.update { it.copy(notice = AiNotice.of(error)) }
        }
        reconcile(actionId)
    }

    /**
     * Reads the conversation back from the server: an approval that is still pending (the decision never reached it) is shown again, to be
     * tapped again; one that is not is applied from the steps' final states. Runs nothing.
     */
    suspend fun reconcile(actionId: String? = null) {
        val id = mutable.value.session?.id?.takeIf(Ids::ok) ?: return
        try {
            val t = api.get<AssistantTranscript>("v1/assistant/sessions/$id")
            if (mutable.value.session?.id != id) return
            val still = t.approval?.takeIf { it.actionId == actionId || actionId == null }
            if (still != null) decided.remove(still.actionId)
            mutable.update { it.copy(session = t.session, turns = turns(t), approval = t.approval?.let(::pending), deciding = false, running = false) }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            mutable.update { it.copy(deciding = false, running = false) }
        }
    }

    private fun cancelRun() {
        runJob?.cancel(); runJob = null; runId++
        mutable.update { it.copy(running = false, deciding = false) }
    }

    private fun start(deciding: Boolean = false, onFailure: (suspend (Throwable) -> Unit)? = null, work: suspend () -> Unit) {
        cancelRun()
        val id = runId
        mutable.update { it.copy(running = true, deciding = deciding, outcome = RunOutcome.None) }
        runJob = scope.launch {
            var failed = false
            try {
                work()
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (runId != id) return@launch
                failed = true
                if (onFailure != null) onFailure(e) else fail(AiNotice.of(e))
            }
            if (runId != id) return@launch
            val s = mutable.value
            if (s.turns.lastOrNull()?.error != null) failed = true
            mutable.update { it.copy(running = false, deciding = false, outcome = if (failed) RunOutcome.Failed else if (it.approval == null) RunOutcome.Done else RunOutcome.None, finishedRuns = it.finishedRuns + 1, sessionsChanged = it.sessionsChanged + 1) }
        }
    }

    private fun fail(notice: AiNotice) {
        mutable.update { s ->
            val turns = s.turns.toMutableList()
            if (turns.lastOrNull()?.user != false) turns += AssistantTurn(newId(), false)
            turns[turns.lastIndex] = turns.last().copy(error = notice)
            s.copy(turns = turns)
        }
    }

    private suspend fun consume(decision: Boolean = false, events: kotlinx.coroutines.flow.Flow<SseEvent>) {
        val id = runId
        var ended = false
        events.collect { e ->
            if (runId != id) return@collect
            val json = runCatching { ApiJson.parseToJsonElement(e.data) }.getOrNull() ?: return@collect
            when (e.event) {
                "session" -> decode(AssistantSession.serializer(), json)?.let { s -> mutable.update { it.copy(session = s, sessionsChanged = it.sessionsChanged + 1) } }
                "text" -> {
                    val delta = (json as? JsonObject)?.get("text")?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
                    if (delta.isNotEmpty()) mutateAnswer { blocks ->
                        val last = blocks.lastOrNull()
                        if (last is AssistantBlock.Text) blocks.dropLast(1) + last.copy(text = last.text + delta) else blocks + AssistantBlock.Text(newId(), delta)
                    }
                }
                "tool" -> decode(AssistantStep.serializer(), json)?.let { step ->
                    mutateAnswer { blocks ->
                        val at = blocks.indexOfFirst { it is AssistantBlock.Step && it.id == step.id }
                        if (at >= 0) blocks.toMutableList().also { it[at] = AssistantBlock.Step(step.id, step) } else blocks + AssistantBlock.Step(step.id, step)
                    }
                }
                "approval" -> decode(AssistantApproval.serializer(), json)?.let { a -> mutable.update { it.copy(approval = pending(a)) } }
                "error" -> {
                    ended = true
                    val status = (json as? JsonObject)?.get("status")?.jsonPrimitive?.intOrNull ?: 500
                    val code = (json as? JsonObject)?.get("code")?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                    // In a decision stream the caller reads the conversation back instead of showing an error (and a Retry) on the turn.
                    if (decision) throw ApiError.Problem(status, code, null, null)
                    fail(AiNotice.ofStatus(status, code))
                }
                "done" -> ended = true
                "result" -> decode(AssistantRunResult.serializer(), json)?.let { r ->
                    ended = true
                    r.session?.let { s -> mutable.update { it.copy(session = s) } }
                    val blocks = buildList<AssistantBlock> {
                        r.text?.takeIf { it.isNotEmpty() }?.let { add(AssistantBlock.Text(newId(), it)) }
                        r.steps.orEmpty().forEach { add(AssistantBlock.Step(it.id, it)) }
                    }
                    mutateAnswer { blocks }
                    mutable.update { it.copy(approval = r.approval?.let(::pending)) }
                }
            }
        }
        // A stream that stops with neither `done`, `result` nor `error` was cut off: it is not a success, whatever it wrote.
        if (runId == id && !ended) throw ApiError.transport(java.io.IOException("the stream ended early"))
        // A run that wrote nothing and asked nothing still ends cleanly.
        mutable.update { s ->
            val last = s.turns.lastOrNull()
            if (last != null && !last.user && last.blocks.isEmpty() && last.error == null && s.approval == null) s.copy(turns = s.turns.dropLast(1)) else s
        }
    }

    private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, json: JsonElement): T? = try { ApiJson.decodeFromJsonElement(serializer, json) } catch (_: Exception) { null }

    private fun mutateAnswer(change: (List<AssistantBlock>) -> List<AssistantBlock>) {
        mutable.update { s ->
            val turns = s.turns.toMutableList()
            if (turns.lastOrNull()?.user != false) turns += AssistantTurn(newId(), false)
            turns[turns.lastIndex] = turns.last().copy(blocks = change(turns.last().blocks))
            s.copy(turns = turns)
        }
    }

    companion object { const val MAX_TEXT = 8000 }
}

/** `GET/PATCH/DELETE /v1/assistant/sessions`: the person's past conversations. */
class AssistantHistoryStore(private val api: ApiClient) {
    data class State(val sessions: List<AssistantSession> = emptyList(), val loading: Boolean = false, val error: AiNotice? = null)
    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    suspend fun load() {
        mutable.update { it.copy(loading = true) }
        try {
            val page = api.get<de.swovo.opendesk.core.model.Page<AssistantSession>>("v1/assistant/sessions", mapOf("limit" to "50"))
            mutable.update { it.copy(sessions = page.data, loading = false, error = null) }
        } catch (c: CancellationException) { throw c } catch (e: Exception) { mutable.update { it.copy(loading = false, error = AiNotice.of(e)) } }
    }

    suspend fun rename(id: String, title: String): AssistantSession? {
        Ids.require(id)
        val t = title.trim().take(120).ifEmpty { return null }
        return try {
            val updated = api.patch<AssistantSession>("v1/assistant/sessions/${Ids.require(id)}", jsonBody("title" to t))
            mutable.update { s -> s.copy(sessions = s.sessions.map { if (it.id == id) updated else it }, error = null) }
            updated
        } catch (c: CancellationException) { throw c } catch (e: Exception) {
            // A conversation that is gone leaves the list; any other failure is said, not swallowed.
            if (e is ApiError.Problem && e.status == 404) mutable.update { s -> s.copy(sessions = s.sessions.filter { it.id != id }) } else mutable.update { it.copy(error = AiNotice.of(e)) }
            null
        }
    }

    /** True when the conversation is gone (deleted, or it already was: a `404` is success). */
    suspend fun delete(id: String): Boolean {
        Ids.require(id)
        return try {
            api.delete("v1/assistant/sessions/${Ids.require(id)}")
            mutable.update { s -> s.copy(sessions = s.sessions.filter { it.id != id }, error = null) }; true
        } catch (c: CancellationException) { throw c } catch (e: Exception) {
            if (e is ApiError.Problem && e.status == 404) { mutable.update { s -> s.copy(sessions = s.sessions.filter { it.id != id }, error = null) }; true }
            else { mutable.update { it.copy(error = AiNotice.of(e)) }; false }
        }
    }

    fun clear() { mutable.value = State() }
}

/** `GET /v1/assistant/tips`: nudges from counts, never the model. Kept for a minute. */
class AssistantTipsStore(private val api: ApiClient, private val now: () -> Long = System::currentTimeMillis) {
    private val mutable = MutableStateFlow<List<de.swovo.opendesk.core.model.AssistantTip>>(emptyList())
    val tips: StateFlow<List<de.swovo.opendesk.core.model.AssistantTip>> = mutable.asStateFlow()
    private var at = 0L

    suspend fun load(force: Boolean = false) {
        if (!force && now() - at < 60_000 && mutable.value.isNotEmpty()) return
        try { mutable.value = api.get<de.swovo.opendesk.core.model.AssistantTips>("v1/assistant/tips").tips; at = now() } catch (c: CancellationException) { throw c } catch (_: Exception) { }
    }

    fun clear() { mutable.value = emptyList(); at = 0 }
}

/** One set of Ollie stores per (api, workspace, user): the conversation survives closing the panel, never crosses accounts or workspaces. */
class AssistantHolder(private val scope: CoroutineScope) {
    class Suite(val chat: AssistantStore, val history: AssistantHistoryStore, val tips: AssistantTipsStore)
    private var key: String? = null
    private var suite: Suite? = null

    @Synchronized fun suite(api: ApiClient, workspaceId: String?, userId: String?): Suite {
        val k = "${System.identityHashCode(api)}|${workspaceId.orEmpty()}|${userId.orEmpty()}"
        suite?.takeIf { key == k }?.let { return it }
        suite?.chat?.newChat()
        return Suite(AssistantStore(api, scope), AssistantHistoryStore(api), AssistantTipsStore(api)).also { key = k; suite = it }
    }

    @Synchronized fun clear() { suite?.chat?.newChat(); suite?.history?.clear(); suite?.tips?.clear(); suite = null; key = null }
}
