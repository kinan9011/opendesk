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
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The agent's behaviour settings of the model server, written from `internal/ai/handlers.go` (config 65: viewer, `enabled` is "the instance has a provider", `features` the workspace's settings; models 105:
 * `404 ai_disabled` without a provider, `{data, default, fast}`; update 126: admin, `404 ai_disabled` without a provider, then `hd.ValidateAIPatch`) and `internal/helpdesk/hd/ai.go` (`AISettingsPatch` 116,
 * `ValidateAIPatch` 153: `widget_model` "" or one of the models, `widget_max_replies` 1..100, `widget_blocked_topics` at most 20 of 2..100 characters without `<` `>` or a backtick or a control character, blank
 * entries dropped, case-insensitive repeats dropped, `widget_monthly_cap_usd` 0..10000 rounded to cents). The rules below are this model's own copy, not the app's.
 */
class AgentConfigServer(desk: Desk) {
    @Volatile var role = "admin"
    /** `AIConfig.Enabled`: the instance has a provider. When it has not, `GET /v1/ai/config` answers `enabled:false`, `/models` and `PATCH /settings` answer `404 ai_disabled`. */
    @Volatile var instanceEnabled = true
    val models = mutableListOf("fast-1" to "Fast one", "big-2" to "Big two")
    @Volatile var modelsFail = false
    var features: JsonObject = buildJsonObject {
        put("enabled", true); put("auto_triage", false); put("auto_summarize", false); put("widget_answers", false); put("assistant", true); put("assistant_peer", false); put("draft_tools", true)
        put("tone", "friendly"); put("reply_language", "customer"); put("instructions", ""); put("model", ""); put("fast_model", ""); put("widget_model", ""); put("widget_max_replies", 20)
        put("widget_blocked_topics", JsonArray(emptyList())); put("widget_monthly_cap_usd", 0.0); put("widget_collect_email", true)
    }
    val writes = mutableListOf<String>()
    @Volatile var failNext: Pair<Int, String>? = null
    @Volatile var configFails = false
    @Volatile var delayMs = 0L

    init { desk.fallback { r -> handle(r) } }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private val schema: Map<String, K> = mapOf(
        "enabled" to K.Opt(K.Bool), "auto_triage" to K.Opt(K.Bool), "auto_summarize" to K.Opt(K.Bool), "widget_answers" to K.Opt(K.Bool), "assistant" to K.Opt(K.Bool), "assistant_peer" to K.Opt(K.Bool),
        "assistant_auto" to K.Opt(K.Arr(10, K.Str())), "draft_tools" to K.Opt(K.Bool), "tone" to K.Opt(K.Str(max = 200)), "reply_language" to K.Opt(K.Str(enum = listOf("customer", "workspace"))),
        "instructions" to K.Opt(K.Str(max = 2000)), "model" to K.Opt(K.Str(max = 200)), "fast_model" to K.Opt(K.Str(max = 200)), "widget_model" to K.Opt(K.Str(max = 200)),
        "widget_max_replies" to K.Opt(K.Num(1, 100)), "widget_blocked_topics" to K.Opt(K.Arr(20, K.Str())), "widget_monthly_cap_usd" to K.Opt(K.Any), "widget_collect_email" to K.Opt(K.Bool),
    )

    private fun handle(r: RecordedRequest): MockResponse? {
        val path = r.url.encodedPath.removePrefix("/v1/").split('/')
        return when {
            path == listOf("ai", "config") && r.method == "GET" -> {
                if (configFails) Answers.problem(500, "internal", "boom")
                else Answers.one(200, buildJsonObject { put("enabled", instanceEnabled); put("provider", if (instanceEnabled) "openrouter" else "none"); put("features", features) })
            }
            path == listOf("ai", "models") && r.method == "GET" -> when {
                modelsFail -> Answers.problem(500, "internal", "boom")
                !instanceEnabled -> Answers.problem(404, "ai_disabled", "AI is not enabled on this instance.")
                else -> Answers.one(200, buildJsonObject { put("data", JsonArray(models.map { (id, name) -> buildJsonObject { put("id", id); put("name", name); put("vendor", "v") } })); put("default", "big-2"); put("fast", "fast-1") })
            }
            path == listOf("ai", "settings") && r.method == "PATCH" -> patch(Answers.parse(r.bodyText))
            else -> null
        }
    }

    private fun patch(body: JsonObject): MockResponse {
        if (role != "admin") return Answers.forbidden()
        if (!instanceEnabled) return Answers.problem(404, "ai_disabled", "AI is not enabled on this instance.")
        Huma.problem(body, schema)?.let { return Answers.invalid(it) }
        if (delayMs > 0) Thread.sleep(delayMs)
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val m = features.toMutableMap()
        for ((key, value) in body) {
            if (value is JsonNull) continue
            when (key) {
                "widget_model" -> {
                    val id = (value as JsonPrimitive).content.trim()
                    if (id != "" && models.none { it.first == id }) return Answers.invalid("widget_model must be one of the models in GET /v1/ai/models")
                    m[key] = JsonPrimitive(id)
                }
                "widget_blocked_topics" -> {
                    val out = mutableListOf<String>()
                    for (t in (value as JsonArray)) {
                        val s = (t as JsonPrimitive).content.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
                        if (s.isEmpty()) continue
                        val n = s.codePointCount(0, s.length)
                        if (n < 2 || n > 100 || s.any { it == '<' || it == '>' || it == '`' || Character.getType(it) == Character.CONTROL.toInt() }) return Answers.invalid("each widget_blocked_topics entry must be 2 to 100 characters of plain text")
                        if (out.none { it.equals(s, ignoreCase = true) }) out += s
                    }
                    m[key] = JsonArray(out.map { JsonPrimitive(it) })
                }
                "widget_monthly_cap_usd" -> {
                    val v = (value as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: return Answers.invalid("expected number for widget_monthly_cap_usd")
                    val rounded = Math.round(v * 100) / 100.0
                    if (rounded.isNaN() || rounded < 0 || rounded > 10_000) return Answers.invalid("widget_monthly_cap_usd must be from 0 to 10000")
                    m[key] = JsonPrimitive(rounded)
                }
                else -> m[key] = value
            }
        }
        features = JsonObject(m)
        writes += "PATCH ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(200, features)
    }

    fun bodyOf(): JsonObject = Answers.parse(writes.last().removePrefix("PATCH "))
}
