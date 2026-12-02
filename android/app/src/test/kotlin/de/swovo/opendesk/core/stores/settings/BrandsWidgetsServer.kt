package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The brands and chat widgets of the model server (`ChannelsServer`), written from the Go handlers:
 *
 * - `internal/helpdesk/brands/api.go`: `brandCreate` 41, `brandPatch` 50, list 90 (viewer, not paged), create 122 (name `cleanBrandName` 401: `displayname` and at most 60 characters; colour `cleanColor` 412;
 *   locale `cleanLocale` 420; help center title `cleanTitle` 428; **an omitted `help_center.enabled` is true**, title ""; at most 50 brands: `422 limit_reached`; slug `pickSlug` 370 /
 *   `CleanSlug` 333: 3 to 40 of `a-z0-9` and single dashes, reserved words `422 slug_reserved`, taken `409 slug_taken`; a name that exists `409 name_taken`), update 201 (merge: `help_center` nested),
 *   delete 340 / `delete` 503 (the default brand `409 default_brand`; a brand with mailboxes `409 brand_in_use`; its widgets go with it, 204), default 361.
 * - `internal/helpdesk/widget/widgets.go`: `widgetCreate` 85, `widgetPatch` 93, list 312 (admin), get 344, create 363 (`settings` = `hd.DefaultWidgetSettings` when omitted; name `cleanLabel` 1..60 characters
 *   without `<` `>`; at most 50 per brand; the answer carries `secret` only past `PassesStepUp`, else `secret_available: false`), update 454 / `update` 172 (`team_id` is `hd.Nullable`: `null` clears; `settings` merge),
 *   delete 478 (204), `internal/helpdesk/widget/settings.go` `widgetSettingsPatch` 36 and `applyPatch` 160 (greeting 300 characters, intro 200, launcher label 24, title 40, subtitle 80, offline message 300, voice 5..300,
 *   suggestions at most 4 of 2..60, allowed origins at most 20 and `cleanOrigin` 119: https, or http on localhost, no path), `Snippet` 108.
 * - `internal/core/workspaces.go` rotate 836 / `rotateWidgetSecret` 860: an owner-level operation (a second factor and a recent sign-in: `403 reauth_required` while they are not there), the answer is `{secret}` once.
 */
class BrandsWidgetsServer(private val server: ChannelsServer) {
    val brands = LinkedHashMap<String, JsonObject>()
    val widgets = LinkedHashMap<String, JsonObject>()
    /** The secret the server holds for each widget (never in a list or a get). */
    val widgetSecrets = HashMap<String, String>()
    /** How many rotate calls answer `403 reauth_required` before one goes through (the sign-in prompt in between). */
    @Volatile var rotateAsks = 0
    /** Whether the caller passes the owner-level gate on a widget create (the secret is answered only then). */
    @Volatile var passesStepUp = true
    private var next = 0
    val writes = mutableListOf<String>()
    @Volatile var failNext: Pair<Int, String>? = null

    init {
        seedBrand("b1", "Acme", isDefault = true)
        server.brandHook = { r -> handle(r) }
    }

    private fun problem(code: Int, kind: String, detail: String) = json(code, """{"code":"$kind","detail":${JsonPrimitive(detail)}}""")
    private fun invalid(detail: String) = problem(422, "validation_failed", detail)
    private fun one(code: Int, o: JsonObject, vararg h: Pair<String, String>) = json(code, Json.encodeToString(JsonObject.serializer(), o), *h)
    private fun parse(r: RecordedRequest): JsonObject = Json.parseToJsonElement(r.bodyText.ifBlank { "{}" }).jsonObject
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun bool(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.content == "true"
    private val admin get() = server.role == "admin"

    fun seedBrand(id: String, name: String, slug: String = name.lowercase(), isDefault: Boolean = false, enabled: Boolean = true, title: String = "") {
        brands[id] = buildJsonObject {
            put("id", id); put("name", name); put("slug", slug); put("is_default", isDefault); put("color", ""); put("locale", "")
            put("help_center", buildJsonObject { put("enabled", enabled); put("title", title); put("url", "https://$slug.help.test"); put("default_url", "https://$slug.help.test"); put("domain", JsonNull) })
            put("images", buildJsonObject { }); put("portal_auth", buildJsonObject { put("mode", "none") }); put("default_mailbox_id", JsonNull)
            put("mailbox_count", 0); put("widget_count", 0); put("position", brands.size); put("created_at", "2026-01-01T00:00:00Z"); put("updated_at", "2026-01-01T00:00:00Z")
        }
        server.brands[id] = name
    }

    private fun defaultSettings() = buildJsonObject {
        put("greeting", "Hi! How can we help?"); put("intro", ""); put("chat_welcome", true); put("require_email", false); put("enabled", true); put("allowed_origins", JsonArray(emptyList()))
        put("color", ""); put("theme", "auto"); put("position", "right"); put("offset_x", 20); put("offset_y", 20); put("z_index", 0); put("launcher", "icon"); put("launcher_label", "")
        put("radius", "soft"); put("title", ""); put("subtitle", ""); put("show_team", true); put("suggestions", JsonArray(emptyList())); put("sound", false)
        put("topics", JsonArray(emptyList())); put("offline_message", ""); put("email_follow_up", true); put("attachments", true); put("attachment_types", JsonArray(emptyList()))
        put("voice_messages", false); put("voice_max_seconds", 60)
    }

    fun seedWidget(id: String, name: String, brand: String = "b1", team: String? = null): JsonObject {
        val w = buildJsonObject {
            put("id", id); put("brand_id", brand); put("name", name); put("key", "wk_$id"); put("team_id", team?.let { JsonPrimitive(it) } ?: JsonNull); put("bot_id", JsonNull)
            put("settings", defaultSettings()); put("images", buildJsonObject { put("avatar", ""); put("launcher", "") })
            put("install", buildJsonObject { put("snippet", "<script src=\"https://app.test/widget/v1.js\" data-key=\"wk_$id\" async></script>") })
            put("seen_at", JsonNull); put("position", widgets.size + 1); put("created_at", "2026-01-01T00:00:00Z"); put("updated_at", "2026-01-01T00:00:00Z")
        }
        widgets[id] = w; widgetSecrets[id] = "wsec_initial_$id"
        return w
    }

    // ---- names and rules, mirrored from the Go helpers (not from the app's copy) ----
    private fun brandNameProblem(raw: String): String? {
        val s = raw.trim().replace(Regex("\\s+"), " ")
        if (s.isEmpty()) return "Brand name is required."
        if (s.any { it == '<' || it == '>' || it == '`' || it == '\\' || it.isISOControl() }) return "Brand name contains characters that are not allowed."
        if (s.codePointCount(0, s.length) > 60) return "Brand name must be 60 characters or less."
        return null
    }
    private val slugRe = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
    private fun slugProblem(raw: String): MockResponse? {
        val s = raw.trim().lowercase()
        if (s.length < 3 || s.length > 40 || !slugRe.matches(s)) return invalid("slug must be 3 to 40 lowercase letters, digits and single dashes")
        if (s in listOf("admin", "api", "www", "app", "help")) return problem(422, "slug_reserved", "That address is reserved. Pick another one.")
        return null
    }
    private fun colorProblem(s: String) = if (s.trim().isNotEmpty() && !Regex("^#[0-9a-fA-F]{6}$").matches(s.trim())) "color must be a hex colour like #1a2b3c" else null
    private fun localeProblem(s: String) = if (s.trim().isNotEmpty() && !Regex("^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8}){0,3}$").matches(s.trim())) "locale must be a language tag like en or pt-BR" else null
    private fun titleProblem(s: String) = if (s.trim().codePointCount(0, s.trim().length) > 100 || s.any { it == '<' || it == '>' || it == '`' || it.isISOControl() }) "help_center.title must be 100 characters or less, without markup" else null
    /** `strings.Fields` as this model's own copy: a space is a space separator (Zs, Zl, Zp), a tab, a newline or a no-break space. */
    private fun goFields(raw: String): List<String> = raw.split(Regex("[\\p{Z}\\u0009-\\u000D\\u0085\\u00A0]+")).filter { it.isNotEmpty() }

    private fun labelProblem(field: String, raw: String, min: Int, max: Int): String? {
        val s = goFields(raw).joinToString(" ")
        val n = s.codePointCount(0, s.length)
        if (s.isEmpty() && min == 0) return null
        if (n < maxOf(min, 1) || n > max || s.any { it == '<' || it == '>' || it.isISOControl() } || s.codePoints().anyMatch { Character.getType(it) == Character.FORMAT.toInt() }) return "$field must be up to $max characters of plain text"
        return null
    }
    private fun textProblem(field: String, raw: String, max: Int): String? {
        val s = raw.trim().replace("\r\n", "\n")
        if (s.codePointCount(0, s.length) > max || s.any { it == '<' || it == '>' } || s.any { it.isISOControl() && it != '\n' } || s.codePoints().anyMatch { Character.getType(it) == Character.FORMAT.toInt() }) return "$field must be up to $max characters of plain text"
        return null
    }
    private fun originOf(raw: String): String? {
        val u = runCatching { java.net.URI(raw.trim().trimEnd('/')) }.getOrNull() ?: return null
        val scheme = u.scheme?.lowercase() ?: return null
        val host = u.host?.lowercase() ?: return null
        if (u.userInfo != null || (u.path != null && u.path.isNotEmpty() && u.path != "/") || u.query != null || u.fragment != null) return null
        if (scheme == "https") return scheme + "://" + host + (if (u.port != -1) ":${u.port}" else "")
        if (scheme == "http" && (host == "localhost" || host == "127.0.0.1" || host.endsWith(".localhost"))) return scheme + "://" + host + (if (u.port != -1) ":${u.port}" else "")
        return null
    }

    private val settingsSchema: Map<String, K> = mapOf(
        "greeting" to K.Opt(K.Str(max = 2000)), "intro" to K.Opt(K.Str(max = 1000)), "chat_welcome" to K.Opt(K.Bool), "require_email" to K.Opt(K.Bool), "enabled" to K.Opt(K.Bool),
        "allowed_origins" to K.Opt(K.Arr(50, K.Str())), "color" to K.Opt(K.Str(max = 7)), "theme" to K.Opt(K.Str(enum = listOf("auto", "light", "dark"))), "position" to K.Opt(K.Str(enum = listOf("right", "left"))),
        "offset_x" to K.Opt(K.Num(0, 200)), "offset_y" to K.Opt(K.Num(0, 200)), "z_index" to K.Opt(K.Num(0, Int.MAX_VALUE)), "launcher" to K.Opt(K.Str(enum = listOf("icon", "label"))),
        "launcher_label" to K.Opt(K.Str(max = 200)), "radius" to K.Opt(K.Str(enum = listOf("square", "soft", "round"))), "title" to K.Opt(K.Str(max = 200)), "subtitle" to K.Opt(K.Str(max = 400)),
        "show_team" to K.Opt(K.Bool), "suggestions" to K.Opt(K.Arr(10, K.Str())), "sound" to K.Opt(K.Bool), "topics" to K.Opt(K.Arr(20, K.Any)), "offline_message" to K.Opt(K.Str(max = 1000)),
        "email_follow_up" to K.Opt(K.Bool), "attachments" to K.Opt(K.Bool), "attachment_types" to K.Opt(K.Arr(50, K.Str())), "voice_messages" to K.Opt(K.Bool), "voice_max_seconds" to K.Opt(K.Num(5, 300)),
    )
    private val widgetCreateSchema = mapOf(
        "brand_id" to K.Str(), "name" to K.Str(max = 200), "team_id" to K.Opt(K.Str()), "bot_id" to K.Opt(K.Str()), "settings" to K.Opt(K.Obj(settingsSchema)),
    )
    private val widgetPatchSchema = mapOf(
        "name" to K.Opt(K.Str(max = 200)), "brand_id" to K.Opt(K.Str()), "team_id" to K.Opt(K.Str()), "bot_id" to K.Opt(K.Str()), "settings" to K.Opt(K.Obj(settingsSchema)), "position" to K.Opt(K.Num(0, 10000)),
    )
    private val brandCreateSchema = mapOf(
        "name" to K.Str(max = 200), "slug" to K.Opt(K.Str(max = 100)), "color" to K.Opt(K.Str(max = 7)), "locale" to K.Opt(K.Str(max = 35)),
        "help_center" to K.Opt(K.Obj(mapOf("enabled" to K.Opt(K.Bool), "title" to K.Opt(K.Str(max = 200))))), "portal_auth" to K.Opt(K.Any),
    )
    private val brandPatchSchema = brandCreateSchema.mapValues { (k, v) -> if (k == "name") K.Opt(v) else v } + ("position" to K.Opt(K.Num(0, 10000)))

    // ---- routes ----
    private fun handle(r: RecordedRequest): MockResponse? {
        val parts = r.url.encodedPath.removePrefix("/v1/").split('/')
        return when {
            parts == listOf("brands") -> if (r.method == "GET") brandList() else if (r.method == "POST") createBrand(parse(r)) else null
            parts.firstOrNull() == "brands" && parts.size == 2 -> when (r.method) { "PATCH" -> updateBrand(parts[1], parse(r)); "DELETE" -> deleteBrand(parts[1]); "GET" -> brands[parts[1]]?.let { one(200, it) } ?: notFound("Brand"); else -> null }
            parts.firstOrNull() == "brands" && parts.size == 3 && parts[2] == "default" && r.method == "POST" -> makeDefault(parts[1])
            parts.firstOrNull() == "brands" && parts.size == 4 && parts[2] == "images" && (r.method == "PUT" || r.method == "DELETE") -> image(parts[1], parts[3], r)
            parts.firstOrNull() == "brands" && parts.size == 3 && parts[2] == "help-domain" -> domain(parts[1], null, r)
            parts.firstOrNull() == "brands" && parts.size == 4 && parts[2] == "help-domain" && parts[3] == "check" -> domain(parts[1], "check", r)
            parts == listOf("widgets") -> if (r.method == "GET") widgetList(r) else if (r.method == "POST") createWidget(parse(r)) else null
            parts.firstOrNull() == "widgets" && parts.size == 2 -> when (r.method) { "GET" -> if (!admin) forbidden() else widgets[parts[1]]?.let { one(200, it) } ?: notFound("Widget"); "PATCH" -> updateWidget(parts[1], parse(r)); "DELETE" -> deleteWidget(parts[1]); else -> null }
            parts.firstOrNull() == "widgets" && parts.size == 4 && parts[2] == "secret" && parts[3] == "rotate" && r.method == "POST" -> rotate(parts[1])
            else -> null
        }
    }

    private fun forbidden() = problem(403, "forbidden", "You don't have access.")
    private fun notFound(what: String) = problem(404, "not_found", "$what not found")

    private fun counted(b: JsonObject): JsonObject {
        val id = str(b, "id")!!
        val boxes = server.mailboxes.values.count { str(it, "brand_id") == id }
        val ws = widgets.values.count { str(it, "brand_id") == id }
        val base = JsonObject(b + ("mailbox_count" to JsonPrimitive(boxes)) + ("widget_count" to JsonPrimitive(ws)))
        val hc = (base["help_center"] as JsonObject).toMutableMap(); hc["domain"] = domainJson(id)
        return JsonObject(base + ("help_center" to JsonObject(hc)))
    }

    private fun brandList() = one(200, buildJsonObject { put("data", JsonArray(brands.values.map { counted(it) })); put("next_cursor", JsonNull) })

    private fun createBrand(body: JsonObject): MockResponse {
        if (!admin) return forbidden()
        Huma.problem(body, brandCreateSchema)?.let { return invalid(it) }
        if ("name" !in body) return invalid("required property name is missing")
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        brandNameProblem(str(body, "name")!!)?.let { return invalid(it) }
        str(body, "color")?.let { c -> colorProblem(c)?.let { return invalid(it) } }
        str(body, "locale")?.let { l -> localeProblem(l)?.let { return invalid(it) } }
        val hc = body["help_center"] as? JsonObject
        hc?.let { h -> str(h, "title")?.let { t -> titleProblem(t)?.let { return invalid(it) } } }
        if (brands.size >= 50) return problem(422, "limit_reached", "A workspace can have at most 50 brands.")
        val name = str(body, "name")!!.trim().replace(Regex("\\s+"), " ")
        val slug = str(body, "slug")?.takeIf { it.isNotBlank() }?.let { s -> slugProblem(s)?.let { return it }; s.trim().lowercase() } ?: name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').padEnd(3, 'x')
        if (brands.values.any { str(it, "slug") == slug }) return problem(409, "slug_taken", "That help center address is taken. Pick another one.")
        if (brands.values.any { str(it, "name").equals(name, ignoreCase = true) }) return problem(409, "name_taken", "A brand with this name already exists.")
        val id = "b${++next + 100}"
        val enabled = hc?.get("enabled")?.let { (it as? JsonPrimitive)?.content == "true" } ?: true
        seedBrand(id, name, slug, enabled = enabled, title = hc?.let { str(it, "title")?.trim() }.orEmpty())
        brands[id] = JsonObject(brands[id]!! + ("color" to JsonPrimitive(str(body, "color")?.trim()?.lowercase().orEmpty())) + ("locale" to JsonPrimitive(str(body, "locale")?.trim().orEmpty())))
        writes += "POST brands ${Json.encodeToString(JsonObject.serializer(), body)}"
        return one(201, counted(brands[id]!!))
    }

    private fun updateBrand(id: String, body: JsonObject): MockResponse {
        if (!admin) return forbidden()
        Huma.problem(body, brandPatchSchema)?.let { return invalid(it) }
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val cur = brands[id] ?: return notFound("Brand")
        val m = cur.toMutableMap()
        var changed = false
        str(body, "name")?.let { v -> brandNameProblem(v)?.let { return invalid(it) }; val n = v.trim().replace(Regex("\\s+"), " "); if (n != str(cur, "name")) { m["name"] = JsonPrimitive(n); changed = true } }
        str(body, "slug")?.let { v ->
            slugProblem(v)?.let { return it }
            val s = v.trim().lowercase()
            if (s != str(cur, "slug")) { if (brands.values.any { it !== cur && str(it, "slug") == s }) return problem(409, "slug_taken", "That help center address is taken. Pick another one."); m["slug"] = JsonPrimitive(s); changed = true }
        }
        str(body, "color")?.let { v -> colorProblem(v)?.let { return invalid(it) }; val c = v.trim().lowercase(); if (c != str(cur, "color")) { m["color"] = JsonPrimitive(c); changed = true } }
        str(body, "locale")?.let { v -> localeProblem(v)?.let { return invalid(it) }; if (v.trim() != str(cur, "locale")) { m["locale"] = JsonPrimitive(v.trim()); changed = true } }
        (body["help_center"] as? JsonObject)?.let { h ->
            val hc = (cur["help_center"] as JsonObject).toMutableMap()
            (h["enabled"] as? JsonPrimitive)?.let { e -> if (e.content != (hc["enabled"] as JsonPrimitive).content) { hc["enabled"] = e; changed = true } }
            str(h, "title")?.let { t -> titleProblem(t)?.let { return invalid(it) }; if (t.trim() != (hc["title"] as JsonPrimitive).content) { hc["title"] = JsonPrimitive(t.trim()); changed = true } }
            m["help_center"] = JsonObject(hc)
        }
        if (!changed) return one(200, counted(cur))
        brands[id] = JsonObject(m)
        server.brands[id] = str(brands[id]!!, "name")!!
        writes += "PATCH brands/$id ${Json.encodeToString(JsonObject.serializer(), body)}"
        return one(200, counted(brands[id]!!))
    }

    private fun deleteBrand(id: String): MockResponse {
        if (!admin) return forbidden()
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val b = brands[id] ?: return notFound("Brand")
        if (bool(b, "is_default")) return problem(409, "default_brand", "The default brand cannot be deleted. Make another brand the default first.")
        if (server.mailboxes.values.any { str(it, "brand_id") == id }) return problem(409, "brand_in_use", "Move or remove this brand's addresses and aliases first.")
        brands.remove(id); server.brands.remove(id)
        widgets.entries.removeIf { str(it.value, "brand_id") == id }
        writes += "DELETE brands/$id"
        return json(204, "")
    }

    private fun makeDefault(id: String): MockResponse {
        if (!admin) return forbidden()
        if (id !in brands) return notFound("Brand")
        for ((k, v) in brands.toMap()) brands[k] = JsonObject(v + ("is_default" to JsonPrimitive(k == id)))
        writes += "POST brands/$id/default"
        return one(200, counted(brands[id]!!))
    }

    private fun widgetList(r: RecordedRequest): MockResponse {
        if (!admin) return forbidden()
        val brand = r.url.queryParameter("brand_id")
        return one(200, buildJsonObject { put("data", JsonArray(widgets.values.filter { brand == null || str(it, "brand_id") == brand })); put("next_cursor", JsonNull) })
    }

    private fun createWidget(body: JsonObject): MockResponse {
        if (!admin) return forbidden()
        Huma.problem(body, widgetCreateSchema)?.let { return invalid(it) }
        if ("brand_id" !in body || "name" !in body) return invalid("required property is missing")
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val brand = str(body, "brand_id")!!
        if (brand !in brands) return invalid("brand not found in this workspace")
        labelProblem("name", str(body, "name")!!, 1, 60)?.let { return invalid(it) }
        if (widgets.values.count { str(it, "brand_id") == brand } >= 50) return problem(422, "limit_reached", "A brand can have at most 50 widgets.")
        val team = str(body, "team_id")?.takeIf { it.isNotBlank() }
        if (team != null && team !in server.teams) return invalid("team_id does not exist in this workspace")
        val id = "w${++next + 100}"
        seedWidget(id, str(body, "name")!!.trim().split(Regex("\\s+")).joinToString(" "), brand, team)
        (body["settings"] as? JsonObject)?.let { s -> applySettings(id, s)?.let { widgets.remove(id); return it } }
        writes += "POST widgets ${Json.encodeToString(JsonObject.serializer(), body)}"
        val secret = widgetSecrets[id]!!
        val out = JsonObject(widgets[id]!! + ("secret_available" to JsonPrimitive(passesStepUp)) + (if (passesStepUp) mapOf("secret" to JsonPrimitive(secret)) else emptyMap()))
        return one(201, out, "Cache-Control" to "no-store")
    }

    private fun updateWidget(id: String, body: JsonObject): MockResponse {
        if (!admin) return forbidden()
        Huma.problem(body, widgetPatchSchema)?.let { return invalid(it) }
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val cur = widgets[id] ?: return notFound("Widget")
        val m = cur.toMutableMap()
        str(body, "name")?.let { n -> labelProblem("name", n, 1, 60)?.let { return invalid(it) }; m["name"] = JsonPrimitive(n.trim().split(Regex("\\s+")).joinToString(" ")) }
        str(body, "brand_id")?.let { b -> if (b !in brands) return invalid("brand not found in this workspace"); m["brand_id"] = JsonPrimitive(b) }
        if ("team_id" in body) {
            val t = body["team_id"]
            m["team_id"] = if (t is JsonNull) JsonNull else { val v = (t as JsonPrimitive).content; if (v.isBlank()) JsonNull else if (v in server.teams) JsonPrimitive(v) else return invalid("team_id does not exist in this workspace") }
        }
        (body["position"] as? JsonPrimitive)?.let { m["position"] = it }
        widgets[id] = JsonObject(m)
        (body["settings"] as? JsonObject)?.let { s -> applySettings(id, s)?.let { return it } }
        writes += "PATCH widgets/$id ${Json.encodeToString(JsonObject.serializer(), body)}"
        return one(200, widgets[id]!!)
    }

    private fun applySettings(id: String, patch: JsonObject): MockResponse? {
        val settings = (widgets[id]!!["settings"] as JsonObject).toMutableMap()
        for ((k, v) in patch) {
            if (v is JsonNull) continue
            val text = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
            when (k) {
                "greeting" -> { val s = text!!.trim().replace("\r\n", "\n"); if (s.codePointCount(0, s.length) > 300) return invalid("greeting must be 300 characters or less"); if (s.any { it.isISOControl() && it != '\n' } || s.codePoints().anyMatch { Character.getType(it) == Character.FORMAT.toInt() }) return invalid("greeting contains characters that are not allowed"); settings[k] = JsonPrimitive(s) }
                "intro" -> { textProblem("intro", text!!, 200)?.let { return invalid(it) }; settings[k] = JsonPrimitive(text.trim()) }
                "offline_message" -> { textProblem("offline_message", text!!, 300)?.let { return invalid(it) }; settings[k] = JsonPrimitive(text.trim()) }
                "color" -> { val c = text!!.trim(); if (c.isNotEmpty() && !Regex("^#[0-9a-fA-F]{6}$").matches(c)) return invalid("color must look like #1a2b3c"); settings[k] = JsonPrimitive(c.lowercase()) }
                "launcher_label" -> { labelProblem(k, text!!, 0, 24)?.let { return invalid(it) }; settings[k] = JsonPrimitive(text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")) }
                "title" -> { labelProblem(k, text!!, 0, 40)?.let { return invalid(it) }; settings[k] = JsonPrimitive(text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")) }
                "subtitle" -> { labelProblem(k, text!!, 0, 80)?.let { return invalid(it) }; settings[k] = JsonPrimitive(text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")) }
                "suggestions" -> {
                    val out = mutableListOf<String>()
                    for (e in v as JsonArray) { val s = (e as JsonPrimitive).content; labelProblem("each suggestion", s, 2, 60)?.let { return invalid(it) }; val c = s.trim().split(Regex("\\s+")).joinToString(" "); if (c !in out) out += c }
                    if (out.size > 4) return invalid("at most 4 suggestions")
                    settings[k] = JsonArray(out.map { JsonPrimitive(it) })
                }
                "allowed_origins" -> {
                    if ((v as JsonArray).size > 20) return invalid("at most 20 allowed_origins")
                    val out = mutableListOf<String>()
                    for (e in v) { val o = originOf((e as JsonPrimitive).content) ?: return invalid("allowed_origins entries must look like https://example.com"); if (o !in out) out += o }
                    settings[k] = JsonArray(out.map { JsonPrimitive(it) })
                }
                "topics" -> {
                    val list = v as JsonArray
                    if (list.size > 8) return invalid("at most 8 topics")
                    val out = mutableListOf<JsonObject>(); val seen = mutableSetOf<String>()
                    for (e in list) {
                        val o = e as JsonObject
                        val label = (o["label"] as? JsonPrimitive)?.content.orEmpty()
                        labelProblem("each topic label", label, 2, 40)?.let { return invalid(it) }
                        val clean = goFields(label).joinToString(" ")
                        var tid = (o["id"] as? JsonPrimitive)?.content?.trim().orEmpty()
                        if (tid.isEmpty()) tid = "tp_" + (100000 + out.size).toString() else if (!Regex("^[A-Za-z0-9_-]{1,40}$").matches(tid)) return invalid("topic ids are 1 to 40 letters, digits, _ or -")
                        if (!seen.add(tid)) return invalid("topic ids must be unique")
                        val team = (o["team_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                        if (team != null && team !in server.teams) return invalid("team_id does not exist in this workspace")
                        out += buildJsonObject { put("id", tid); put("label", clean); put("team_id", team?.let { JsonPrimitive(it) } ?: JsonNull) }
                    }
                    settings[k] = JsonArray(out)
                }
                "attachment_types" -> {
                    val given = (v as JsonArray).map { (it as JsonPrimitive).content }
                    val catalog = listOf("png", "jpg", "gif", "webp", "heic", "pdf", "txt", "csv", "rtf", "doc", "docx", "odt", "xls", "xlsx", "ods", "ppt", "pptx", "odp", "mp4", "mov", "mp3", "m4a", "wav", "webm", "ogg", "zip")
                    given.firstOrNull { it !in catalog }?.let { return invalid("attachment_types has an unknown type: " + it.take(20)) }
                    settings[k] = JsonArray(catalog.filter { it in given }.map { JsonPrimitive(it) })
                }
                else -> settings[k] = v
            }
        }
        widgets[id] = JsonObject(widgets[id]!! + ("settings" to JsonObject(settings)))
        return null
    }

    private fun deleteWidget(id: String): MockResponse {
        if (!admin) return forbidden()
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        if (widgets.remove(id) == null) return notFound("Widget")
        widgetSecrets.remove(id)
        writes += "DELETE widgets/$id"
        return json(204, "")
    }

    private fun rotate(id: String): MockResponse {
        if (!admin) return forbidden()
        if (id !in widgets) return notFound("Widget")
        if (rotateAsks > 0) { rotateAsks--; return problem(403, "reauth_required", "Sign in again to continue.") }
        val secret = "wsec_rotated_${++next}"
        widgetSecrets[id] = secret
        writes += "POST widgets/$id/secret/rotate"
        return one(200, buildJsonObject { put("secret", secret) }, "Cache-Control" to "no-store")
    }


    // ---- pictures and address: `brands/api.go` upload 436 (admin; slot enum; 60 an hour; multipart `file`; `images.ReadUpload` `http.go` 50: over 5 MB is `413 too_large`, not a PNG/JPEG/GIF/WebP is
    // `422 unsupported_image`, a side under 16 or over 4096 or over 16 megapixels is `422 image_too_large` (`process.go` 134-146, read from the header); the answer is the whole brand) and delete 468 (the whole brand, 200);
    // `helpdomains/api.go` set 37 (admin; `CleanHostname` `hostname.go` 29: lowercase, a URL's host, no port, ASCII labels, a subdomain of a registrable domain and not the instance's own host: `422 hostname_invalid`;
    // 30 an hour; the same host again changes nothing; another brand's verified host is `409 domain_taken`; a new one starts `pending` and is checked right away), check 74 (6 a minute; `404` without a domain),
    // remove 95 (204; nothing to remove is the same). `domain.go` `HelpDomain`/`Records`: a TXT `_opendesk-verify.<host>` = `opendesk-verify=<token>` and a CNAME to the instance's target.
    class Upload(val brand: String, val slot: String, val filename: String, val bytes: ByteArray)
    val uploads = mutableListOf<Upload>()
    /** What DNS holds per hostname: whether the TXT and the CNAME record are found (the model's DNS, set by a test). */
    val dns = HashMap<String, Pair<Boolean, Boolean>>()
    @Volatile var imageLimit = 60
    @Volatile var domainSetLimit = 30
    @Volatile var checkLimit = 6
    private var imagesDone = 0; private var domainSets = 0; private var checks = 0
    /** A check waits on this latch before answering (the server's live DNS check takes seconds). */
    @Volatile var checkHold: java.util.concurrent.CountDownLatch? = null
    private val domains = HashMap<String, String>() // brand -> hostname
    private val ownHosts = setOf("app.test", "api.test", "gateway.test")

    private fun slotOk(s: String) = s in listOf("logo", "help_center_logo", "help_center_favicon")
    private fun setImage(id: String, slot: String, url: String?) {
        val cur = brands[id]!!
        val images = (cur["images"] as JsonObject).toMutableMap()
        for (s in listOf("logo", "help_center_logo", "help_center_favicon")) if (s !in images) images[s] = JsonNull
        images[slot] = url?.let { JsonPrimitive(it) } ?: JsonNull
        brands[id] = JsonObject(cur + ("images" to JsonObject(images)))
    }

    /** The bytes of the multipart part named `file`, read as Latin-1 so binary is lossless; null when there is none. */
    private fun filePart(r: RecordedRequest): Pair<String, ByteArray>? {
        val boundary = r.headers["Content-Type"]?.substringAfter("boundary=", "")?.trim('"')?.takeIf { it.isNotEmpty() } ?: return null
        val raw = String(r.body!!.toByteArray(), Charsets.ISO_8859_1)
        for (part in raw.split("--$boundary").drop(1)) {
            val head = part.substringBefore("\r\n\r\n", "")
            if (!head.contains("name=\"file\"")) continue
            val name = Regex("filename=\"([^\"]*)\"").find(head)?.groupValues?.get(1).orEmpty()
            val body = part.substringAfter("\r\n\r\n").removeSuffix("\r\n")
            return name to body.toByteArray(Charsets.ISO_8859_1)
        }
        return null
    }

    /** The width and height a PNG or JPEG header claims (the server reads the same from its decoder's config before it decodes); null for anything else. */
    private fun dims(b: ByteArray): Pair<Int, Int>? {
        fun u16(i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
        fun u32(i: Int) = (u16(i) shl 16) or u16(i + 2)
        if (b.size > 24 && b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte()) return u32(16) to u32(20)
        if (b.size > 4 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) {
            var i = 2
            while (i + 9 < b.size) {
                if (b[i] != 0xFF.toByte()) return null
                val m = b[i + 1].toInt() and 0xFF
                if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) return u16(i + 7) to u16(i + 5)
                i += 2 + u16(i + 2)
            }
        }
        return null
    }

    private fun image(id: String, slot: String, r: RecordedRequest): MockResponse {
        if (!admin) return forbidden()
        if (!slotOk(slot)) return invalid("expected value to be one of logo, help_center_logo, help_center_favicon")
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        brands[id] ?: return notFound("Brand")
        if (r.method == "DELETE") { setImage(id, slot, null); writes += "DELETE images $id/$slot"; return one(200, counted(brands[id]!!)) }
        if (++imagesDone > imageLimit) return problem(429, "rate_limited", "Too many requests. Wait a moment and try again.")
        val (name, file) = filePart(r) ?: return invalid("file is required")
        if (file.size > 5 shl 20) return problem(413, "too_large", "Pictures can be at most 5 MB.")
        val (w, h) = dims(file) ?: return problem(422, "unsupported_image", "Use a PNG, JPEG, GIF or WebP picture.")
        if (w < 16 || h < 16 || w > 4096 || h > 4096 || w.toLong() * h > (16L shl 20)) return problem(422, "image_too_large", "Pictures must be 16 to 4096 pixels on each side, 16 megapixels at most.")
        uploads += Upload(id, slot, name, file)
        setImage(id, slot, "https://api.test/v1/images/${java.util.UUID.nameUUIDFromBytes(file)}")
        writes += "PUT images $id/$slot"
        return one(200, counted(brands[id]!!))
    }

    // Letters of any script are taken as they are: the real server maps them with UTS46 non-transitional processing (a sharp s stays one), never with IDNA2003 ("ss"), and this model applies no mapping at all.
    private val hostLabels = Regex("^([\\p{L}\\p{N}]([\\p{L}\\p{N}-]{0,61}[\\p{L}\\p{N}])?\\.)+\\p{L}([\\p{L}\\p{N}-]{0,61}[\\p{L}\\p{N}])?$")
    /** `CleanHostname` as far as a model can: this is its own copy of the rules, with a bare two-label domain standing for the public-suffix rule. */
    private fun cleanHost(raw: String): String? {
        var s = raw.trim().lowercase()
        if ("://" in s) s = s.substringAfter("://").substringBefore('/') else s = s.substringBefore('/').substringBefore('?').substringBefore('#')
        s = s.trimEnd('.')
        if (':' in s || !hostLabels.matches(s) || s.length > 253) return null
        if (s.split('.').size < 3 || s in ownHosts) return null
        return s
    }

    private fun domainJson(brand: String): JsonElement {
        val host = domains[brand] ?: return JsonNull
        val (txt, cname) = dns[host] ?: (false to false)
        val active = txt && cname
        return buildJsonObject {
            put("hostname", host); put("status", if (active) "active" else "pending"); put("problem", if (active) "" else if (!txt) "txt_missing" else "cname_missing")
            put("records", JsonArray(listOf(
                buildJsonObject { put("type", "TXT"); put("name", "_opendesk-verify.$host"); put("value", "opendesk-verify=tok-$brand"); put("ok", txt) },
                buildJsonObject { put("type", "CNAME"); put("name", host); put("value", "cname.help.test"); put("ok", cname) },
            )))
            put("checked_at", "2026-01-02T00:00:00Z"); put("verified_at", if (active) JsonPrimitive("2026-01-02T00:00:00Z") else JsonNull); put("created_at", "2026-01-01T00:00:00Z")
        }
    }

    private fun domain(id: String, sub: String?, r: RecordedRequest): MockResponse {
        if (!admin) return forbidden()
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        brands[id] ?: return notFound("Brand")
        return when {
            r.method == "PUT" && sub == null -> {
                val body = parse(r)
                Huma.problem(body, mapOf("hostname" to K.Str(max = 300)))?.let { return invalid(it) }
                val host = cleanHost(str(body, "hostname").orEmpty()) ?: return problem(422, "hostname_invalid", "Enter a hostname such as help.example.com.")
                if (++domainSets > domainSetLimit) return problem(429, "rate_limited", "Too many requests. Wait a moment and try again.")
                if (domains[id] != host) {
                    if (domains.any { (b, h) -> b != id && h == host && (dns[h] == (true to true)) }) return problem(409, "domain_taken", "Another help center already uses this domain.")
                    domains[id] = host
                }
                writes += "PUT help-domain $id ${r.bodyText}"
                one(200, counted(brands[id]!!))
            }
            r.method == "POST" && sub == "check" -> {
                if (++checks > checkLimit) return problem(429, "rate_limited", "Too many requests. Wait a moment and try again.")
                if (domains[id] == null) return notFound("Help center domain")
                checkHold?.await(15, java.util.concurrent.TimeUnit.SECONDS)
                writes += "POST help-domain/check $id"
                one(200, counted(brands[id]!!))
            }
            r.method == "DELETE" && sub == null -> { domains.remove(id); writes += "DELETE help-domain $id"; json(204, "") }
            else -> notFound("Route")
        }
    }

    fun bodyOf(prefix: String): JsonObject = Json.parseToJsonElement(writes.last { it.startsWith(prefix) }.removePrefix(prefix).trim()).jsonObject
}
