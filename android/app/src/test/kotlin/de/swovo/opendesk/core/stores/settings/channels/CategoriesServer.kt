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
 * The inbox categories of the model server, written from `internal/collab/api_categories.go` (read 140 for every member: the workspace set, and the teams for an admin or the member's own; workspace PUT 150
 * (admin; `locked` left out keeps; enabled with no categories = the default four; off stores none) and DELETE 191; team PUT 218 (`404 Team`) and DELETE 260; team order 293: every team with its own set, once, else
 * `422 "List every team with its own categories, once."`) and `category_sets.go` `cleanCategories` 432 (2..10; names <= 40 characters, no links, unique case-insensitively; keys `^[a-z0-9_-]{1,40}$`, made from the
 * name when left out, the first is `primary` and only the first; ten colours; a description is cut at 300). The rules are this model's own copy.
 */
class CategoriesServer(desk: Desk, @Volatile var role: String = "admin") {
    @Volatile var mail = true
    @Volatile var failNext: Pair<Int, String>? = null
    /** The next read waits on this latch (then the field is cleared): a read that started before a write and answers after it, with no timing. */
    @Volatile var holdNextRead: java.util.concurrent.CountDownLatch? = null
    var workspace: JsonObject? = null
    var locked = false
    val teams = LinkedHashMap<String, JsonObject>()
    val knownTeams = mutableSetOf("tm1", "tm2", "tm3")
    val writes = mutableListOf<Pair<String, JsonObject>>()
    val presets = listOf(
        cat("primary", "Primary", "gray", "Mail from people."), cat("updates", "Updates", "blue", "Automatic notifications."), cat("newsletters", "Newsletters", "violet", "Newsletters."),
        cat("promotions", "Promotions", "amber", "Marketing."), cat("social", "Social", "teal", "Social networks."),
    )
    val colors = listOf("gray", "red", "orange", "amber", "green", "teal", "blue", "indigo", "violet", "pink")

    init { desk.fallback { r -> handle(r) } }

    private fun cat(key: String, name: String, color: String, desc: String) = buildJsonObject { put("key", key); put("name", name); put("color", color); put("description", desc) }

    fun seedWorkspace(enabled: Boolean = true, categories: List<JsonObject> = presets.take(4), lock: Boolean = false) {
        workspace = buildJsonObject { put("enabled", enabled); put("categories", JsonArray(if (enabled) categories else emptyList())); put("updated_at", "2026-01-01T00:00:00Z"); put("updated_by", JsonNull) }; locked = lock
    }
    fun seedTeam(id: String, name: String, categories: List<JsonObject> = presets.take(2)) { teams[id] = buildJsonObject { put("team_id", id); put("team_name", name); put("enabled", true); put("categories", JsonArray(categories)); put("position", teams.size); put("updated_at", "2026-01-01T00:00:00Z"); put("updated_by", JsonNull) } }

    private fun view(): JsonObject = buildJsonObject {
        put("workspace", workspace?.let { JsonObject(it + ("locked" to JsonPrimitive(locked))) } ?: JsonNull)
        put("teams", JsonArray(teams.values.sortedBy { (it["position"] as JsonPrimitive).content.toInt() }.toList()))
        put("presets", JsonArray(presets)); put("gmail_categories", JsonArray(emptyList())); put("sorting", "rules"); put("suggest", false)
    }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun chars(s: String) = s.codePointCount(0, s.length)

    /** `cleanCategories`: null when valid, else the refusal. */
    private fun clean(list: List<JsonObject>): Pair<List<JsonObject>?, MockResponse?> {
        if (list.size !in 2..10) return null to Answers.invalid("Use 2 to 10 categories.")
        val keys = HashSet<String>(); val names = HashSet<String>(); val out = mutableListOf<JsonObject>()
        for ((i, c) in list.withIndex()) {
            val name = (str(c, "name") ?: "").trim().replace(Regex("\\s+"), " ")
            if (name.isEmpty() || chars(name) > 40 || name.contains("http") || name.contains("www.")) return null to Answers.invalid("Give each category a name of up to 40 characters, without links.")
            var key = (str(c, "key") ?: "").trim().lowercase()
            if (key.isEmpty()) {
                key = if (i == 0) "primary" else name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "category" }
                if (key == "primary" && i > 0) key = "category"
                var n = 2; val base = key; while (key in keys) { key = "$base-$n"; n++ }
            }
            if (!Regex("^[a-z0-9_-]{1,40}$").matches(key)) return null to Answers.invalid("A category key is 1 to 40 of a-z, 0-9, - and _.")
            if ((i == 0) != (key == "primary")) return null to Answers.invalid("Primary comes first, once.")
            if (key in keys || name.lowercase() in names) return null to Answers.invalid("Each category needs its own name.")
            keys += key; names += name.lowercase()
            val color = str(c, "color").orEmpty().ifEmpty { "gray" }
            if (color !in colors) return null to Answers.invalid("Choose one of the category colours.")
            out += cat(key, name, color, (str(c, "description") ?: "").replace(Regex("\\s+"), " ").trim().take(300))
        }
        return out to null
    }

    private fun setOf(b: JsonObject): Pair<JsonObject?, MockResponse?> {
        val enabled = (b["enabled"] as? JsonPrimitive)?.content == "true"
        val given = (b["categories"] as? JsonArray).orEmpty().map { it as JsonObject }
        val cats: List<JsonObject> = if (!enabled) emptyList() else if (given.isEmpty()) presets.take(4) else { val (c, err) = clean(given); if (err != null) return null to err; c!! }
        return buildJsonObject { put("enabled", enabled); put("categories", JsonArray(cats)); put("updated_at", "2026-01-02T00:00:00Z"); put("updated_by", JsonNull) } to null
    }

    private fun handle(r: RecordedRequest): MockResponse? {
        val path = r.url.encodedPath.removePrefix("/v1/")
        if (!path.startsWith("collab/categories")) return null
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        if (!mail) return Answers.problem(403, "feature_disabled", "Mail is off.")
        val parts = path.removePrefix("collab/categories").trim('/').split('/').filter { it.isNotEmpty() }
        if (r.method == "GET" && parts.isEmpty()) { val v = view(); holdNextRead?.let { holdNextRead = null; it.await(10, java.util.concurrent.TimeUnit.SECONDS) }; return Answers.one(200, v) }
        if (role != "admin") return Answers.forbidden()
        val body = if (r.method == "PUT") Answers.parse(r.bodyText) else JsonObject(emptyMap())
        return when {
            r.method == "PUT" && parts == listOf("workspace") -> { writes += "workspace" to body; val (s, err) = setOf(body); err ?: run { workspace = s; (body["locked"] as? JsonPrimitive)?.let { locked = it.content == "true" }; Answers.one(200, view()) } }
            r.method == "DELETE" && parts == listOf("workspace") -> { writes += "workspace-delete" to body; workspace = null; locked = false; Answers.one(200, view()) }
            r.method == "PUT" && parts.size == 2 && parts[0] == "teams" -> { if (parts[1] !in knownTeams) Answers.notFound("Team") else { writes += parts[1] to body; val (s, err) = setOf(body); err ?: run { val pos = teams[parts[1]]?.get("position") ?: JsonPrimitive(teams.size); teams[parts[1]] = JsonObject(s!! + mapOf("team_id" to JsonPrimitive(parts[1]), "team_name" to JsonPrimitive("Team ${parts[1]}"), "position" to pos)); Answers.one(200, view()) } } }
            r.method == "DELETE" && parts.size == 2 && parts[0] == "teams" -> { if (parts[1] !in knownTeams) Answers.notFound("Team") else { writes += (parts[1] + "-delete") to body; teams.remove(parts[1]); Answers.one(200, view()) } }
            r.method == "PUT" && parts == listOf("team-order") -> {
                writes += "order" to body
                val order = (body["team_ids"] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
                if (order.distinct().size != order.size || order.toSet() != teams.keys) Answers.invalid("List every team with its own categories, once.")
                else { order.forEachIndexed { i, id -> teams[id] = JsonObject(teams.getValue(id) + ("position" to JsonPrimitive(i))) }; Answers.one(200, view()) }
            }
            else -> null
        }
    }
}
