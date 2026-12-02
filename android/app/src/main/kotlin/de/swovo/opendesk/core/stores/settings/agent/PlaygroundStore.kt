package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.agent.AgentRules
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicBoolean

/** What a tool did while the agent answered: the name, a status from the three the server says (anything else reads as an error) and a bounded one-line summary. */
data class PlayTool(val name: String, val status: String, val summary: String)

/** A passage an answer cited: its kind and title only. The address the server sends with it is never kept, so it can never be opened. */
data class PlaySource(val kind: String, val title: String)

/** A tool call that needs a person's approval: shown, never run here. */
data class PlayAction(val tool: String, val title: String, val summary: String)

data class PlayMessage(
    val role: String, val text: String, val usd: Double? = null, val handoff: Boolean = false, val action: PlayAction? = null, val tools: List<PlayTool> = emptyList(),
    val sources: List<PlaySource> = emptyList(), val procedures: List<String> = emptyList(), val unfinished: Boolean = false,
)

/** Who the agent talks to in the playground: optional, typed here, never saved. */
data class PlayVisitor(val name: String = "", val email: String = "", val verified: Boolean = false, val userId: String = "")

data class PlayState(
    val messages: List<PlayMessage> = emptyList(), val streaming: Boolean = false, val partial: String = "", val liveTools: List<PlayTool> = emptyList(), val error: String? = null,
    val botId: String? = null, val visitor: PlayVisitor = PlayVisitor(),
)

/**
 * A chat against the agent with the workspace's saved settings (`POST /v1/ai/agent/playground`, streamed). It costs AI balance, so one answer runs at a time and the stream is never sent again by the
 * transport; what the server sent as HTML is shown as plain text and nothing is rendered; the conversation lives in this store's memory only (never saved, logged or sent anywhere but the server's playground)
 * and is wiped when the store stops. The user's Stop, and leaving the page, end the stream ([cancel]) and keep what had arrived, marked unfinished.
 */
class PlaygroundStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate) : SettingsStore {
    private val mutable = MutableStateFlow(PlayState())
    val state: StateFlow<PlayState> = mutable.asStateFlow()
    private val botsState = MutableStateFlow(BotChoices())
    val bots: StateFlow<BotChoices> = botsState.asStateFlow()
    private val claim = AtomicBoolean(false)
    @Volatile private var generation = 0
    @Volatile private var streamJob: Job? = null
    private val write = Capability.write(SettingsPage.Playground)

    fun canWrite(): Boolean = gate.offers(write)

    suspend fun loadBots() {
        try {
            val raw = api.get<JsonObject>("v1/bots", emptyMap(), bound.scope)
            val items = (raw["data"] as? JsonArray).orEmpty().mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val id = (o["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(Ids::ok) ?: return@mapNotNull null
                id to ((o["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: id)
            }
            if (bound.live()) botsState.value = BotChoices(loaded = true, items = items)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (bound.live()) botsState.value = BotChoices(loaded = true, error = error.userMessage)
        }
    }

    /** The bot that answers (null: the workspace's default bot); an id that is not an id is dropped. */
    fun chooseBot(id: String?) { mutable.value = mutable.value.copy(botId = id?.takeIf(Ids::ok)) }

    fun setVisitor(name: String, email: String, verified: Boolean, userId: String) {
        mutable.value = mutable.value.copy(visitor = PlayVisitor(name.trim().take(100), email.trim().take(254), verified, userId.trim().take(200)))
    }

    fun newConversation() { if (!claim.get()) mutable.value = mutable.value.copy(messages = emptyList(), partial = "", liveTools = emptyList(), error = null) }

    private fun live(gen: Int) = gen == generation && bound.live()

    private fun clean(s: String?, max: Int) = PlainText.clean(s, max)

    /** Sends [raw] as the visitor's next message and shows the answer as it arrives. Null when an answer came; otherwise the line to show. */
    suspend fun send(raw: String): String? {
        if (!canWrite()) return RefusalText.Write
        val text = AgentRules.trim(AgentRules.validUtf8(raw))
        if (text.isEmpty()) return "Write a message first."
        if (text.codePointCount(0, text.length) > 4000) return "A message is at most 4,000 characters."
        if (!claim.compareAndSet(false, true)) return SettingsText.BUSY
        try {
            if (!bound.live()) return SettingsText.ENDED
            val gen = ++generation
            // A visitor turn nobody answered (a stopped answer) is not added twice: sending the same text again must not charge a second turn that repeats the first.
            val before = mutable.value.messages
            val mine = PlayMessage("visitor", text)
            val messages = if (before.lastOrNull()?.let { it.role == "visitor" && it.text == text } == true) before else before + mine
            val body = bodyFor(messages)
            // The job a Stop cancels is armed BEFORE `streaming` is announced: a Stop pressed from the first frame must find it.
            val caller = currentCoroutineContext()[Job]
            val flowJob = Job(caller)
            streamJob = flowJob
            if (live(gen)) mutable.value = mutable.value.copy(messages = messages, streaming = true, partial = "", liveTools = emptyList(), error = null)
            var done: JsonObject? = null
            var failure: String? = null
            val tools = mutableListOf<PlayTool>()
            var stopped = false
            try {
                withContext(flowJob) {
                    api.stream("v1/ai/agent/playground", body, workspace = bound.scope).collect { event ->
                        if (!live(gen)) throw CancellationException("stale")
                        val data = runCatching { Json.parseToJsonElement(event.data) as? JsonObject }.getOrNull()
                        when (event.event) {
                            "delta" -> (data?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { t -> if (live(gen)) mutable.value = mutable.value.copy(partial = (mutable.value.partial + t).take(PlainText.BLOCK_MAX * 4)) }
                            "tool" -> if (data != null && tools.size < 30) {
                                val t = PlayTool(clean(str(data, "name"), 60), str(data, "status").takeIf { it in listOf("running", "done", "error") } ?: "error", clean(str(data, "summary"), 160))
                                tools += t
                                if (live(gen)) mutable.value = mutable.value.copy(liveTools = tools.toList())
                            }
                            "done", "result" -> done = data
                            "error" -> failure = AgentText.playLine(str(data ?: JsonObject(emptyMap()), "code"), (data?.get("status") as? JsonPrimitive)?.content?.toIntOrNull() ?: 0)
                        }
                    }
                }
            } catch (c: CancellationException) {
                if (caller?.isActive == false) {
                    // The screen was left while the answer was coming: the stream is over, so the store must not say it is still streaming.
                    if (live(gen)) {
                        val half = mutable.value.partial
                        mutable.value = mutable.value.copy(messages = mutable.value.messages + (if (half.isNotEmpty()) listOf(PlayMessage("agent", PlainText.block(half), tools = tools.toList(), unfinished = true)) else emptyList()), streaming = false, partial = "", liveTools = emptyList())
                    }
                    throw c
                }
                stopped = true
            } catch (e: Throwable) {
                failure = AgentText.playLine((e as? ApiError.Problem)?.code, (e as? ApiError.Problem)?.status ?: 0)
                if (e is ApiError.Problem && e.status == 403) gate.refuseFrom(write, e)
            } finally {
                streamJob = null
                flowJob.complete()
            }
            if (!live(gen)) {
                // The workspace or account changed under this answer: nothing of it is shown, and this store does not say it is still streaming.
                if (gen == generation) mutable.value = mutable.value.copy(streaming = false, partial = "", liveTools = emptyList())
                return null
            }
            val partial = mutable.value.partial
            val finished = done
            when {
                finished != null && failure == null && !stopped -> {
                    val answer = AgentText.answerTextOr(str(finished, "text_html"), PlainText.block(partial))
                    val message = PlayMessage(
                        "agent", answer, usd = (finished["usd"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 },
                        handoff = (finished["handoff"] as? JsonPrimitive)?.booleanOrNull == true, action = actionOf(finished["action"]), tools = tools.toList(),
                        sources = sourcesOf(finished["sources"]), procedures = (finished["procedures"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { p -> clean(str(p, "name"), 60).ifEmpty { null } } }.take(10),
                    )
                    mutable.value = mutable.value.copy(messages = mutable.value.messages + message, streaming = false, partial = "", liveTools = emptyList())
                    return null
                }
                else -> {
                    val line = if (stopped) null else failure ?: AgentText.PLAY_CUT
                    val kept = if (partial.isNotEmpty()) listOf(PlayMessage("agent", PlainText.block(partial), tools = tools.toList(), unfinished = true)) else emptyList()
                    // A failed turn that left nothing of an answer takes its question back out of the history, so "Send it again" sends the question once (the text stays in the box).
                    val now = mutable.value.messages
                    val history = if (kept.isEmpty() && !stopped && now.lastOrNull() === mine) now.dropLast(1) else now
                    mutable.value = mutable.value.copy(messages = history + kept, streaming = false, partial = "", liveTools = emptyList(), error = line)
                    return line
                }
            }
        } finally {
            claim.set(false)
        }
    }

    private fun str(o: JsonObject, key: String) = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

    private fun actionOf(e: JsonElement?): PlayAction? = (e as? JsonObject)?.let { PlayAction(clean(str(it, "tool"), 60), clean(str(it, "title"), 80), clean(str(it, "summary"), 200)) }

    private fun sourcesOf(e: JsonElement?): List<PlaySource> = (e as? JsonArray).orEmpty().mapNotNull { s ->
        val o = s as? JsonObject ?: return@mapNotNull null
        val kind = str(o, "kind").takeIf { it in listOf("article", "page", "file", "snippet") } ?: return@mapNotNull null
        PlaySource(kind, clean(str(o, "title"), 100))
    }.take(20)

    /** What goes to the server: the last 40 messages at most (the oldest go first), each at most 4,000 characters; the last is always the visitor's. */
    private fun bodyFor(messages: List<PlayMessage>): JsonObject {
        val last40 = messages.takeLast(40)
        val s = mutable.value
        val v = s.visitor
        return buildJsonObject {
            put("messages", JsonArray(last40.map { m -> buildJsonObject { put("role", m.role); put("text", m.text.let { t -> if (t.codePointCount(0, t.length) > 4000) t.substring(0, t.offsetByCodePoints(0, 4000)) else t }) } }))
            s.botId?.let { put("settings", buildJsonObject { put("bot_id", it) }) }
            if (v.name.isNotEmpty() || v.email.isNotEmpty() || v.verified) put("visitor", buildJsonObject {
                if (v.name.isNotEmpty()) put("name", v.name)
                if (v.email.isNotEmpty()) put("email", v.email)
                if (v.verified) { put("verified", true); if (v.userId.isNotEmpty()) put("user_id", v.userId) }
            })
        }
    }

    /** The user's Stop, and leaving the page: the stream ends, what had arrived stays (marked unfinished). */
    fun cancel() { streamJob?.cancel() }

    /** The store stops with its workspace or account: the stream ends and nothing of the conversation stays. */
    override fun stop() {
        generation++
        streamJob?.cancel()
        mutable.value = PlayState()
    }
}
