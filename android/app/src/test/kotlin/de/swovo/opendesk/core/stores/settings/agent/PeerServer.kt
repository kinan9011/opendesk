package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.stores.Desk
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The member's own agent-to-agent sharing of the model server, written from `internal/ai/assistant/peer_settings.go`: `requireSelf` 98 (a member, and Mail on: `403 feature_disabled` otherwise), GET 124 (the
 * caller's own settings with defaults: sharing with everyone, all accounts, summaries; an account without a choice shows the default when all accounts are used, else none), PUT 138 (the whole settings:
 * `share_with` everyone|chosen, `default_mode` verbatim|summary|none, `rules` <= 2000 characters after `cleanText`, <= 200 users and <= 100 teams of this workspace, accounts <= 100 and only the caller's OWN,
 * `enabled: true` while the workspace does not allow it is `409 assistant_peer_off`; the caller is dropped from the audience), asks 247 (newest first, `limit` 1..100, a cursor). The rules are this model's own copy.
 * Nobody else's settings exist here: there is one row, the caller's.
 */
class PeerServer(desk: Desk, val selfId: String = "u1") {
    @Volatile var available = true
    @Volatile var mail = true
    var enabled = false; var shareWith = "everyone"; var allAccounts = true; var defaultMode = "summary"; var rules = ""
    val users = mutableListOf<String>(); val teams = mutableListOf<String>()
    val own = LinkedHashMap<String, JsonObject>()
    val chosen = LinkedHashMap<String, String>()
    val knownUsers = mutableSetOf("u1", "u2", "u3"); val knownTeams = mutableSetOf("tm1", "tm2")
    val asks = mutableListOf<JsonObject>()
    val puts = mutableListOf<JsonObject>()
    @Volatile var failNext: Pair<Int, String>? = null
    /** The next settings read waits on this latch (then the field is cleared). */
    @Volatile var holdNextRead: java.util.concurrent.CountDownLatch? = null

    init { desk.fallback { r -> handle(r) } }

    fun ownAccount(id: String, email: String) { own[id] = buildJsonObject { put("id", id); put("email", email); put("name", ""); put("provider", "google") } }
    fun ask(id: String, question: String = "What did Maya decide?", answer: String = "She agreed.", result: String = "answered") {
        asks += buildJsonObject {
            put("id", id); put("asker", buildJsonObject { put("id", "u2"); put("name", "Leo"); put("email", "leo@example.test") }); put("question", question); put("answer", answer); put("result", result); put("sources", 2); put("created_at", "2026-01-01T00:00:00Z")
        }
    }

    fun view(): JsonObject = buildJsonObject {
        put("available", available); put("enabled", enabled); put("share_with", shareWith)
        put("audience", buildJsonObject {
            put("users", JsonArray(users.map { u -> buildJsonObject { put("id", u); put("name", "User $u"); put("email", "$u@example.test") } }))
            put("teams", JsonArray(teams.map { t -> buildJsonObject { put("id", t); put("name", "Team $t") } }))
        })
        put("all_accounts", allAccounts); put("default_mode", defaultMode)
        put("accounts", JsonArray(own.values.map { a ->
            val id = (a["id"] as JsonPrimitive).content
            val c = chosen[id]
            buildJsonObject { for ((k, v) in a) put(k, v); put("mode", c ?: if (allAccounts) defaultMode else "none"); put("chosen", c != null) }
        }))
        put("rules", rules); put("updated_at", JsonNull)
    }

    private fun clean(s: String) = s.replace("\r\n", "\n").trim().filter { it == '\n' || it == '\t' || !Character.isISOControl(it) }.trim()

    private fun handle(r: RecordedRequest): MockResponse? {
        val path = r.url.encodedPath.removePrefix("/v1/")
        if (!path.startsWith("me/assistant-peer")) return null
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        if (!mail) return Answers.problem(403, "feature_disabled", "Mail is off.")
        return when {
            r.method == "GET" && path == "me/assistant-peer" -> { val v = view(); holdNextRead?.let { holdNextRead = null; it.await(10, java.util.concurrent.TimeUnit.SECONDS) }; Answers.one(200, v) }
            r.method == "PUT" && path == "me/assistant-peer" -> put(Answers.parse(r.bodyText))
            r.method == "GET" && path == "me/assistant-peer/asks" -> {
                val limit = (r.url.queryParameter("limit")?.toIntOrNull() ?: 50).coerceIn(1, 100)
                val from = r.url.queryParameter("cursor")?.toIntOrNull() ?: 0
                val page = asks.drop(from).take(limit)
                val more = from + limit < asks.size
                Answers.one(200, buildJsonObject { put("data", JsonArray(page)); put("next_cursor", if (more) JsonPrimitive((from + limit).toString()) else JsonNull) })
            }
            else -> null
        }
    }

    private fun strs(o: JsonObject?, k: String) = (o?.get(k) as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }

    private fun put(b: JsonObject): MockResponse {
        val modes = listOf("verbatim", "summary", "none")
        val share = (b["share_with"] as? JsonPrimitive)?.content; val default = (b["default_mode"] as? JsonPrimitive)?.content
        if (share != "everyone" && share != "chosen") return Answers.invalid("share_with must be everyone or chosen")
        if (default !in modes) return Answers.invalid("default_mode must be verbatim, summary or none")
        val rules = clean((b["rules"] as? JsonPrimitive)?.content.orEmpty())
        if (rules.codePointCount(0, rules.length) > 2000) return Answers.invalid("rules must be 2000 characters or less")
        val enabled = (b["enabled"] as? JsonPrimitive)?.content == "true"
        if (enabled && !available) return Answers.problem(409, "assistant_peer_off", "Asking a teammate's Ollie is turned off in this workspace.")
        val audience = b["audience"] as? JsonObject
        val us = strs(audience, "user_ids").filter { it != selfId }.distinct(); val ts = strs(audience, "team_ids").distinct()
        if (us.size > 200 || ts.size > 100) return Answers.invalid("too many")
        if (us.any { it !in knownUsers }) return Answers.invalid("audience.user_ids must be people in this workspace")
        if (ts.any { it !in knownTeams }) return Answers.invalid("audience.team_ids must be teams in this workspace")
        val accounts = (b["accounts"] as? JsonArray).orEmpty().map { it as JsonObject }
        for (a in accounts) {
            if ((a["mode"] as? JsonPrimitive)?.content !in modes) return Answers.invalid("each account mode must be verbatim, summary or none")
            if ((a["id"] as? JsonPrimitive)?.content !in own.keys) return Answers.invalid("accounts must be your own mail accounts in this workspace")
        }
        puts += b
        this.enabled = enabled; shareWith = share!!; allAccounts = (b["all_accounts"] as? JsonPrimitive)?.content == "true"; defaultMode = default!!; this.rules = rules
        users.clear(); users += us; teams.clear(); teams += ts
        chosen.clear(); for (a in accounts) chosen[(a["id"] as JsonPrimitive).content] = (a["mode"] as JsonPrimitive).content
        return Answers.one(200, view())
    }
}
