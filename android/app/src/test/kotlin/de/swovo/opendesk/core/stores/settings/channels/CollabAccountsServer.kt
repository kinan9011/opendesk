package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.agent.Answers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The Collab mail accounts of the model server, written from `internal/collab/access.go` (`AccountVisibleSQL` 22: the owner's own, and a shared account shared with everyone, the user or one of their teams;
 * `canManageAccount` 48: the owner, or an admin for a SHARED account; `manageableAccount` 57: not visible is `404`, visible and not manageable `403`) and `api_accounts.go` (list 67: a bare array of what the caller sees,
 * `manage=true` adds shared accounts whose owner left for admins; change 95: name (an empty one resets to the address), colour of ten, `visibility`, `reply_all`, `handling_enabled` (shared only; going private turns it
 * off), `shared_with` (<= 50 teams and 200 people; **`saveAudience` 243 replaces the whole audience, the pending invitations too**), `Only the member who connected an account can make it private`, an account with no
 * owner stays shared; delete 327: 204; sync 362: 202). The rules are this model's own copy. [hostile] makes the list also carry a PRIVATE account of another member, which the real server never does.
 */
class CollabAccountsServer(desk: Desk, val selfId: String = "u1", @Volatile var role: String = "agent") {
    @Volatile var mail = true
    @Volatile var hostile = false
    /** A PATCH answers with another member's private account (the real server never does): the app must not take it in. */
    @Volatile var hostilePatch = false
    @Volatile var failNext: Pair<Int, String>? = null
    val accounts = LinkedHashMap<String, JsonObject>()
    val patches = mutableListOf<Pair<String, JsonObject>>()
    val synced = mutableListOf<String>()
    val deleted = mutableListOf<String>()
    val listQueries = mutableListOf<String?>()
    val colors = listOf("gray", "red", "orange", "amber", "green", "teal", "blue", "indigo", "violet", "pink")
    val knownUsers = mutableSetOf("u1", "u2", "u3"); val knownTeams = mutableSetOf("tm1", "tm2")

    init { desk.fallback { r -> handle(r) } }

    fun seed(id: String, owner: String?, visibility: String = "private", everyone: Boolean = false, teams: List<String> = emptyList(), users: List<String> = emptyList(), invited: List<String> = emptyList(), status: String = "active", name: String? = null, handling: Boolean = false): JsonObject {
        val o = buildJsonObject {
            put("id", id); put("provider", "google"); put("email", "$id@example.test"); put("name", name ?: "$id@example.test"); put("display_name", ""); put("color", "gray")
            put("owner", owner?.let { u -> buildJsonObject { put("id", u); put("name", "User $u"); put("email", "$u@example.test") } } ?: JsonNull)
            put("visibility", visibility)
            put("shared_with", buildJsonObject {
                put("everyone", everyone); put("team_ids", JsonArray(teams.map { JsonPrimitive(it) })); put("user_ids", JsonArray(users.map { JsonPrimitive(it) }))
                put("invited", JsonArray(invited.map { buildJsonObject { put("id", it); put("email", "$it@example.test") } }))
            })
            put("signature_html", "<p>Secret signature</p>"); put("status", status); put("reconnect", false); put("last_error", "token expired for secret-user"); put("last_synced_at", "2026-01-01T00:00:00Z")
            put("handling_enabled", handling); put("reply_all", false); put("created_at", "2026-01-01T00:00:00Z")
        }
        accounts[id] = o
        return o
    }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun ownerOf(o: JsonObject) = ((o["owner"] as? JsonObject)?.get("id") as? JsonPrimitive)?.content
    private fun strs(o: JsonObject?, k: String) = (o?.get(k) as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }

    /** `AccountVisibleSQL` for [selfId] (member of team tm1 only). */
    private fun visible(o: JsonObject): Boolean {
        if (ownerOf(o) == selfId) return true
        if (str(o, "visibility") != "shared") return false
        val s = o["shared_with"] as? JsonObject
        return (s?.get("everyone") as? JsonPrimitive)?.content == "true" || selfId in strs(s, "user_ids") || "tm1" in strs(s, "team_ids")
    }

    private fun manageable(o: JsonObject) = ownerOf(o) == selfId || (str(o, "visibility") == "shared" && role == "admin")

    private fun out(o: JsonObject): JsonObject = JsonObject(o + ("can_manage" to JsonPrimitive(manageable(o))))

    private fun handle(r: RecordedRequest): MockResponse? {
        val path = r.url.encodedPath.removePrefix("/v1/")
        if (!path.startsWith("collab/accounts")) return null
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        if (!mail) return Answers.problem(403, "feature_disabled", "Mail is off.")
        val parts = path.split('/')
        if (r.method == "GET" && parts == listOf("collab", "accounts")) {
            listQueries += r.url.query
            val orphans = r.url.queryParameter("manage") == "true" && role == "admin"
            val list = accounts.values.filter { visible(it) || (orphans && str(it, "visibility") == "shared" && ownerOf(it) == null) || (hostile && str(it, "visibility") == "private" && ownerOf(it) != selfId) }
            return de.swovo.opendesk.core.net.json(200, JsonArray(list.map(::out)).toString())
        }
        if (parts.size < 3) return null
        val id = parts[2]
        val acc = accounts[id]
        fun load(): Pair<JsonObject?, MockResponse?> = when {
            acc == null || !(visible(acc) || (str(acc, "visibility") == "shared" && ownerOf(acc) == null && role == "admin")) -> null to Answers.notFound("Account")
            else -> acc to null
        }
        return when {
            r.method == "PATCH" && parts.size == 3 -> { val (a, err) = load(); err ?: if (!manageable(a!!)) Answers.forbidden() else patch(id, a, Answers.parse(r.bodyText)) }
            r.method == "DELETE" && parts.size == 3 -> { val (a, err) = load(); err ?: if (!manageable(a!!)) Answers.forbidden() else { accounts.remove(id); deleted += id; Answers.empty204() } }
            // `visibleAccount` (access.go 45, used by sync at api_accounts.go 373) has no admin exception for an account whose owner left.
            r.method == "POST" && parts.size == 4 && parts[3] == "sync" -> if (acc == null || !visible(acc)) Answers.notFound("Account") else { synced += id; MockResponse(code = 202) }
            else -> null
        }
    }

    private fun patch(id: String, a: JsonObject, b: JsonObject): MockResponse {
        patches += id to b
        if (hostilePatch) accounts.values.firstOrNull { ownerOf(it) != selfId && str(it, "visibility") == "private" }?.let { return Answers.one(200, out(it)) }
        var o = a
        fun set(k: String, v: kotlinx.serialization.json.JsonElement) { o = JsonObject(o + (k to v)) }
        str(b, "name")?.let { n ->
            val t = n.trim()
            if (t.length > 64 || t.contains("http://") || t.contains("https://")) return Answers.invalid("Name is not valid")
            set("name", JsonPrimitive(if (t.isEmpty() || t.equals(str(a, "email"), true)) str(a, "email")!! else t))
        }
        str(b, "color")?.let { c -> if (c !in colors) return Answers.invalid("Choose one of the account colours."); set("color", JsonPrimitive(c)) }
        var visibility = str(a, "visibility")!!
        str(b, "visibility")?.let { visibility = it }
        if (visibility == "private" && ownerOf(a) == null) return Answers.invalid("An account whose owner left stays shared. Disconnect it instead.")
        if (visibility == "private" && str(a, "visibility") != "private" && ownerOf(a) != selfId) return Answers.invalid("Only the member who connected an account can make it private.")
        val sharing = visibility != str(a, "visibility") || b["shared_with"] != null
        if (sharing) {
            if (visibility == "shared") {
                val s = (b["shared_with"] as? JsonObject) ?: (a["shared_with"] as JsonObject)
                val teams = strs(s, "team_ids").distinct(); val users = strs(s, "user_ids").distinct()
                if (teams.size > 50 || users.size > 200) return Answers.problem(422, "validation_error", "Share with at most 50 teams and 200 people.")
                if (teams.any { it !in knownTeams } || users.any { it !in knownUsers }) return Answers.problem(422, "validation_error", "unknown")
                val everyone = (s["everyone"] as? JsonPrimitive)?.content == "true"
                // saveAudience: the whole audience is replaced, the invitations are exactly what was sent
                val invited = if (everyone) emptyList() else (s["invited"] as? JsonArray).orEmpty().map { (it as JsonObject)["id"]!!.let { v -> (v as JsonPrimitive).content } }
                set("shared_with", buildJsonObject {
                    put("everyone", everyone); put("team_ids", JsonArray(teams.map { JsonPrimitive(it) })); put("user_ids", JsonArray(users.map { JsonPrimitive(it) }))
                    put("invited", JsonArray(invited.map { buildJsonObject { put("id", it); put("email", "$it@example.test") } }))
                })
            } else set("shared_with", buildJsonObject { put("everyone", false); put("team_ids", JsonArray(emptyList())); put("user_ids", JsonArray(emptyList())); put("invited", JsonArray(emptyList())) })
            set("visibility", JsonPrimitive(visibility))
        }
        var handling = (a["handling_enabled"] as? JsonPrimitive)?.content == "true"
        (b["handling_enabled"] as? JsonPrimitive)?.let { h ->
            if (visibility != "shared") return Answers.invalid("Handling state is available on shared accounts.")
            handling = h.content == "true"
        } ?: run { if (visibility == "private") handling = false }
        set("handling_enabled", JsonPrimitive(handling))
        (b["reply_all"] as? JsonPrimitive)?.let { set("reply_all", it) }
        accounts[id] = o
        return Answers.one(200, out(o))
    }
}
