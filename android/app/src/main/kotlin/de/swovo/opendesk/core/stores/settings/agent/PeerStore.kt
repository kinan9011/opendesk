package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.agent.PeerAccount
import de.swovo.opendesk.core.settings.agent.PeerPerson
import de.swovo.opendesk.core.settings.agent.PeerRules
import de.swovo.opendesk.core.settings.agent.PeerSettings
import de.swovo.opendesk.core.settings.agent.PeerTeam
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.PeopleChoices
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
import java.util.concurrent.atomic.AtomicBoolean

/** The fixed lines of the agent-to-agent page. */
object PeerText {
    const val COLLAB_OFF = "Mail isn't on for this workspace, so there is nothing to share."
    const val WORKSPACE_OFF = "Your workspace has not turned this on."
    const val ADMIN_OFF = "Allow it in Settings, AI. Each member then chooses for their own mail."
    const val MEMBER_OFF = "An admin can allow it in Settings, AI."
    const val OFF_NOW = "Asking a teammate's agent was turned off in this workspace. Nothing was saved."
    const val INVALID = "These settings can't be saved. Check the people, accounts and rules."
    val LINES = mapOf("assistant_peer_off" to OFF_NOW, "validation_failed" to INVALID, "ai_disabled" to AgentText.AI_DISABLED)
}

/** One ask made to the person's own agent. The question and the answer are a teammate's words about the person's mail: memory only, plain text, bounded. */
data class PeerAsk(val id: String, val asker: String, val question: String, val answer: String, val result: String, val sources: Int) {
    val resultTitle: String get() = when (result) { "answered" -> "Answered"; "declined" -> "Declined"; "not_shared" -> "Not shared"; "failed" -> "Failed"; else -> "Unknown" }

    companion object {
        fun parse(o: JsonObject): PeerAsk? {
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            val id = s("id").takeIf(Ids::ok) ?: return null
            val asker = o["asker"] as? JsonObject
            val name = (asker?.get("name") as? JsonPrimitive)?.content.orEmpty().ifEmpty { (asker?.get("email") as? JsonPrimitive)?.content.orEmpty() }
            return PeerAsk(id, PlainText.clean(name, 80), PlainText.block(s("question"), 1000), PlainText.block(s("answer"), 2000), s("result"), ((o["sources"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0).coerceAtLeast(0))
        }
    }
}

/**
 * What the page is in: it read nothing yet, its read failed, Mail is off (`403 feature_disabled`), the workspace has not allowed it (`available: false`), or it is ready. Four different words for four
 * different things; none is ever read from another store (lesson 43).
 */
data class PeerState(
    val loaded: Boolean = false, val error: String? = null, val mailOff: Boolean = false,
    /** The last answer of the server, and the draft the person edits (equal until they change something). */
    val settings: PeerSettings? = null, val draft: PeerSettings? = null,
    val saving: Boolean = false, val saveError: String? = null,
    /** A read while the person was editing found the stored settings different from the ones the draft started from (changed on the web or another phone): the draft is kept, and saving replaces what is stored. */
    val changedElsewhere: Boolean = false,
    val asks: List<PeerAsk> = emptyList(), val asksLoaded: Boolean = false, val asksError: String? = null, val asksMore: Boolean = false, val loadingMore: Boolean = false,
    val people: PeopleChoices = PeopleChoices(),
) {
    val dirty: Boolean get() = draft != null && settings != null && draft != settings
}

/**
 * The person's own agent-to-agent sharing for the open workspace (`/v1/me/assistant-peer`, `internal/ai/assistant/peer_settings.go`). Only the caller's own routes are ever asked: nobody else's choices or log
 * exist for this store. The page edits a draft; Save sends the WHOLE settings (a PUT replaces them) and the answer replaces both the settings and the draft. A refresh while the person has edits keeps their draft.
 * Asks and rules are workspace data: memory only.
 */
class PeerStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val scope: CoroutineScope) : SettingsStore {
    private val mutable = MutableStateFlow(PeerState())
    val state: StateFlow<PeerState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val write = Capability.write(SettingsPage.AgentToAgent)
    private val loadingMoreFlag = AtomicBoolean(false)
    @Volatile private var generation = 0
    @Volatile private var nextCursor: String? = null
    /** The signed-in person's own id: never in their own audience. */
    val selfId: String get() = bound.owner.userId

    fun canWrite(): Boolean = gate.offers(write)

    suspend fun load() {
        val gen = ++generation
        try {
            val raw = api.get<JsonObject>("v1/me/assistant-peer", emptyMap(), bound.scope)
            val fresh = PeerRules.parse(raw)
            if (gen != generation || !bound.live()) return
            val now = mutable.value
            val keep = now.draft?.takeIf { now.dirty }
            val elsewhere = keep != null && now.settings != null && fresh != now.settings
            mutable.value = now.copy(loaded = true, error = null, mailOff = false, settings = fresh, draft = keep ?: fresh, changedElsewhere = elsewhere || (keep != null && now.changedElsewhere))
            if (fresh.available) loadAsks(false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen != generation || !bound.live()) return
            val off = AgentText.codeOf(error) == "feature_disabled"
            mutable.value = mutable.value.copy(loaded = true, mailOff = off, error = if (off) null else error.userMessage, settings = null, draft = null)
        }
    }

    suspend fun loadAsks(more: Boolean) {
        if (more && (nextCursor == null || !loadingMoreFlag.compareAndSet(false, true))) return
        if (more) mutable.value = mutable.value.copy(loadingMore = true)
        val gen = generation
        try {
            val query = buildMap { put("limit", "20"); if (more) nextCursor?.let { put("cursor", it) } }
            val raw = api.get<JsonObject>("v1/me/assistant-peer/asks", query, bound.scope)
            val rows = (raw["data"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull(PeerAsk::parse)
            val cursor = (raw["next_cursor"] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotEmpty() }?.content
            if (gen == generation && bound.live()) {
                nextCursor = cursor
                mutable.value = mutable.value.copy(asks = if (more) (mutable.value.asks + rows).distinctBy { it.id }.take(500) else rows, asksLoaded = true, asksError = null, asksMore = cursor != null)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation && bound.live()) mutable.value = mutable.value.copy(asksLoaded = true, asksError = error.userMessage)
        } finally {
            if (more) { loadingMoreFlag.set(false); if (bound.live()) mutable.value = mutable.value.copy(loadingMore = false) }
        }
    }

    suspend fun loadPeople() { PeopleChoices.read(api, bound)?.let { mutable.value = mutable.value.copy(people = it) } }

    /** Changes the draft. A change of scope or default mode re-computes the accounts without a choice of their own. */
    fun edit(change: (PeerSettings) -> PeerSettings) {
        val draft = mutable.value.draft ?: return
        if (!bound.live() || mutable.value.saving) return
        mutable.value = mutable.value.copy(draft = PeerRules.remode(change(draft)), saveError = null)
    }

    /** Gives one account its own mode (it now has a choice of its own). */
    fun setAccountMode(id: String, mode: String) = edit { s -> s.copy(accounts = s.accounts.map { if (it.id == id) it.copy(mode = mode, chosen = true) else it }) }

    fun discard() { mutable.value = mutable.value.copy(draft = mutable.value.settings, saveError = null, changedElsewhere = false) }

    /** Sends the draft whole. Null when it was saved; otherwise the line to show (the draft is kept). */
    suspend fun save(): String? {
        if (!gate.offers(write)) return RefusalText.Write
        val draft = mutable.value.draft ?: return SettingsText.GONE
        PeerRules.problem(draft, selfId)?.let { mutable.value = mutable.value.copy(saveError = it); return it }
        mutable.value = mutable.value.copy(saving = true, saveError = null)
        try {
            val result = sender.attempt { api.put<JsonObject>("v1/me/assistant-peer", PeerRules.input(draft, selfId), bound.scope) }
            val failure = result.exceptionOrNull()
            if (failure != null) {
                val line = AgentText.line(failure, PeerText.LINES)
                gate.refuseFrom(write, failure)
                if (bound.live()) mutable.value = mutable.value.copy(saveError = line)
                if (AgentText.codeOf(failure) == "assistant_peer_off") scope.launch { load() }
                return line
            }
            val answer = result.getOrNull()?.let(PeerRules::parse) ?: return SettingsText.GONE
            generation++   // a read that started before this write must not land after it and put the old settings back
            if (bound.live()) mutable.value = mutable.value.copy(settings = answer, draft = answer, saveError = null, changedElsewhere = false)
            return null
        } finally {
            if (bound.live()) mutable.value = mutable.value.copy(saving = false)
        }
    }

    override fun handle(update: de.swovo.opendesk.core.realtime.RealtimeUpdate) {
        if (update is de.swovo.opendesk.core.realtime.RealtimeUpdate.Resync) scope.launch { load() }
    }

    override fun stop() { generation++; mutable.value = PeerState() }
}
