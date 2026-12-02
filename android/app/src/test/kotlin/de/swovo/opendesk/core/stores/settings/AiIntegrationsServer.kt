package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.stores.Desk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * A stand-in for the AI provider, AI settings and integrations endpoints, written from the Go handlers (lesson 36).
 * Sources: `internal/ai/byok_api.go` (`ProviderView` 20, get 100, test 117, put 137, delete 197), `internal/ai/byok.go` (`ProviderKeyInput` 470, `ProviderTest` 479),
 * `internal/ai/handlers.go` (config 65, update 126), `internal/helpdesk/hd/ai.go` (`AISettingsPatch` 116, `ValidateAIPatch` 153), `internal/integrations/api.go`
 * (`Integration` 44, list 188, sync 389, update 420, delete 517). huma rejects unknown keys, wrong JSON types, enum values and ranges (`422 validation_failed`);
 * the provider key is write-only (only its last 4 characters come back); a delete answers `204` with no body.
 */
class AiIntegrationsServer(desk: Desk) {
    var providerKey: JsonObject? = null
    /** `AIConfig.Enabled` (handlers.go 26): AI is available on this server; `200` with `enabled:false` when it is not. */
    @Volatile var aiEnabled = true
    var features: JsonObject = buildJsonObject {
        put("enabled", true); put("auto_triage", false); put("auto_summarize", false); put("widget_answers", false); put("assistant", true); put("assistant_peer", false); put("draft_tools", false)
        put("tone", "friendly"); put("reply_language", "customer"); put("instructions", ""); put("widget_max_replies", 20); put("widget_monthly_cap_usd", 0.0); put("widget_collect_email", false)
    }
    val integrations = LinkedHashMap<String, JsonObject>()
    val writes = mutableListOf<String>()
    @Volatile var keyWorks = true
    /** The last api_key the server was sent: for a test that the typed key is sent and never comes back. */
    @Volatile var lastKeySeen: String? = null
    @Volatile var failNext: Pair<Int, String>? = null

    init { desk.fallback { handle(it) } }

    private fun problem(code: Int, kind: String, detail: String) = json(code, """{"code":"$kind","detail":${JsonPrimitive(detail)}}""")
    private fun invalid(detail: String) = problem(422, "validation_failed", detail)
    private fun one(code: Int, o: JsonObject) = json(code, Json.encodeToString(JsonObject.serializer(), o))
    private fun body(r: RecordedRequest): JsonObject? = runCatching { Json.parseToJsonElement(r.bodyText).jsonObject }.getOrNull()
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun refused(): MockResponse? = failNext?.let { failNext = null; problem(it.first, it.second, "refused") }

    private fun providerView(): JsonObject = buildJsonObject {
        put("mode", if (providerKey != null) "own_key" else "instance"); put("instance_provider", "openrouter"); put("billing", false); put("key", providerKey ?: JsonNull); put("decisions", buildJsonObject { })
    }

    fun handle(r: RecordedRequest): MockResponse? {
        val path = r.url.encodedPath.removePrefix("/v1/").split('/')
        return when {
            path == listOf("ai", "config") && r.method == "GET" -> one(200, buildJsonObject { put("enabled", aiEnabled); put("provider", "openrouter"); put("features", features) })
            path == listOf("ai", "settings") && r.method == "PATCH" -> patchFeatures(r)
            path == listOf("ai", "provider") && r.method == "GET" -> one(200, providerView())
            path == listOf("ai", "provider", "test") && r.method == "POST" -> testKey(r)
            path == listOf("ai", "provider") && r.method == "PUT" -> putKey(r)
            path == listOf("ai", "provider") && r.method == "DELETE" -> { refused()?.let { return it }; providerKey = null; writes += "DELETE provider"; json(204, "") }
            path.firstOrNull() == "integrations" -> integrations(path, r)
            else -> null
        }
    }

    private fun checkKeyInput(b: JsonObject): MockResponse? {
        val schema = mapOf("kind" to listOf("openrouter", "openai", "anthropic"), "api_key" to null, "base_url" to null, "model" to null, "fast_model" to null)
        for ((k, v) in b) {
            if (k !in schema) return invalid("unexpected property $k")
            if (v !is JsonPrimitive || !v.isString) return invalid("expected string for $k")
            schema[k]?.let { if (v.content !in it) return invalid("$k must be one of $it") }
        }
        // `checkKeyInput` (byok.go 497): trimmed; openai needs a valid https address (always) and a model; the key is 8 to 500 plain ASCII characters; model ids have no spaces or markup.
        val key = (b.str("api_key") ?: "").trim()
        val kind = b.str("kind") ?: return invalid("kind must be openrouter, openai or anthropic.")
        val model = (b.str("model") ?: "").trim(); val fast = (b.str("fast_model") ?: "").trim()
        if (kind == "openai") {
            val raw = (b.str("base_url") ?: "").trim()
            val url = runCatching { java.net.URI(raw) }.getOrNull()
            if (raw.length > 2000) return invalid("The URL is too long.")
            if (url == null || url.host.isNullOrEmpty() || url.isOpaque) return invalid("Enter a full URL starting with https://.")
            if (url.userInfo != null) return invalid("The URL cannot contain a username or password.")
            if (url.scheme != "https") return invalid("The URL must use https://.")
            if (model.isEmpty()) return invalid("Enter the model to use on this endpoint.")
        }
        if (key.length < 8 || key.length > 500 || key.any { it <= ' ' || it == '\u007f' || it.code > 127 }) return invalid("Enter the API key exactly as the provider shows it.")
        for (id in listOf(model, fast)) if (id.isNotEmpty() && (id.toByteArray(Charsets.UTF_8).size > 200 || id.any { it <= ' ' || it == '\u007f' || it == '<' || it == '>' || it == '"' || it.isISOControl() || it.isWhitespace() })) return invalid("Model ids are up to 200 bytes of plain text, without spaces.")
        return null
    }

    private fun testKey(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        checkKeyInput(b)?.let { return it }
        lastKeySeen = b.str("api_key")
        return one(200, buildJsonObject { put("ok", keyWorks); if (!keyWorks) { put("reason", "invalid_key"); put("message", "The provider said <b>no</b>") }; put("models", JsonArray(emptyList())) })
    }

    private fun putKey(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        checkKeyInput(b)?.let { return it }
        lastKeySeen = b.str("api_key")
        if (!keyWorks) return problem(422, "provider_test_failed", "The provider refused the key.")
        providerKey = buildJsonObject {
            put("kind", b.str("kind")!!); put("base_url_host", b.str("base_url")?.substringAfter("://")?.substringBefore('/') ?: ""); put("last4", b.str("api_key")!!.takeLast(4)); put("model", b.str("model") ?: ""); put("fast_model", b.str("fast_model") ?: "")
            put("status", "ok")
        }
        writes += "PUT provider ${r.bodyText}"
        return one(200, providerView())
    }

    private fun patchFeatures(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        val bools = listOf("enabled", "auto_triage", "auto_summarize", "widget_answers", "assistant", "assistant_peer", "draft_tools", "widget_collect_email")
        val row = features.toMutableMap()
        for ((k, v) in b) {
            val p = v as? JsonPrimitive
            when (k) {
                in bools -> if (p == null || p.isString || p.booleanOrNull == null) return invalid("expected boolean for $k")
                "tone" -> { if (p == null || !p.isString || p.content.length > 200) return invalid("tone must be friendly, professional, concise, or up to 200 characters of plain text"); if (p.content.any { it == '<' || it == '>' || it == '`' }) return invalid("tone must be friendly, professional, concise, or up to 200 characters of plain text") }
                "reply_language" -> if (p == null || p.content !in listOf("customer", "workspace")) return invalid("reply_language must be customer or workspace")
                "instructions" -> if (p == null || !p.isString || p.content.length > 2000) return invalid("instructions is too long")
                "widget_max_replies" -> if (p == null || p.isString || p.intOrNull == null || p.intOrNull!! !in 1..100) return invalid("widget_max_replies out of range")
                "widget_monthly_cap_usd" -> if (p == null || p.isString || p.doubleOrNull == null || p.doubleOrNull!! !in 0.0..10_000.0) return invalid("widget_monthly_cap_usd out of range")
                else -> return invalid("unexpected property $k")
            }
            row[k] = v
        }
        features = JsonObject(row)
        writes += "PATCH settings ${r.bodyText}"
        return one(200, features)
    }

    private fun integrations(path: List<String>, r: RecordedRequest): MockResponse? = when {
        path.size == 1 && r.method == "GET" -> json(body = """{"data":[${integrations.values.joinToString(",")}]}""")
        path.size == 2 && r.method == "PATCH" -> patchIntegration(path[1], r)
        path.size == 3 && path[2] == "sync" && r.method == "POST" -> {
            refused() ?: (integrations[path[1]]?.let { cur -> JsonObject(cur + ("synced_at" to JsonPrimitive("2026-01-01T00:00:00Z"))).also { integrations[path[1]] = it; writes += "POST sync ${path[1]}" }.let { one(200, it) } } ?: problem(404, "not_found", "Integration not found"))
        }
        path.size == 2 && r.method == "DELETE" -> refused() ?: if (integrations.remove(path[1]) != null) { writes += "DELETE ${path[1]}"; json(204, "") } else problem(404, "not_found", "Integration not found")
        else -> null
    }

    private fun patchIntegration(id: String, r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val cur = integrations[id] ?: return problem(404, "not_found", "Integration not found")
        val b = body(r) ?: return invalid("body")
        val row = cur.toMutableMap()
        for ((k, v) in b) {
            val p = v as? JsonPrimitive
            when (k) {
                "name" -> { if (p == null || !p.isString || p.content.length > 64) return invalid("name is too long"); if (p.content.isBlank()) return invalid("name is required") }
                "enabled" -> if (p == null || p.isString || p.booleanOrNull == null) return invalid("expected boolean for enabled")
                "disabled_tools", "ask_tools", "auto_tools", "token" -> return invalid("not offered here: $k")
                else -> return invalid("unexpected property $k")
            }
            row[k] = v
        }
        writes += "PATCH $id ${r.bodyText}"
        return JsonObject(row).also { integrations[id] = it }.let { one(200, it) }
    }

    fun seedIntegration(id: String, name: String, enabled: Boolean = true, status: String = "connected") {
        integrations[id] = buildJsonObject {
            put("id", id); put("provider", "github"); put("name", name); put("host", "mcp.example.com"); put("auth_type", "oauth"); put("status", status); put("enabled", enabled); put("last_error", "")
            put("tools", JsonArray(listOf(buildJsonObject { put("name", "search") }))); put("starters", JsonArray(emptyList())); put("synced_at", JsonNull)
        }
    }
}
