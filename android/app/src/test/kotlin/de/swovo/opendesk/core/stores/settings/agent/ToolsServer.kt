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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The MCP tool servers of the model server, written from `internal/ai/mcp/handlers.go` (list 238: admin, `{data}`; create 265: huma name 1..60, url <= 2000, `auth` {kind none|bearer|header|oauth, token <= 4096,
 * header_name <= 100, header_value <= 4096}, `validName` 52, `validateURL` 45 over `netsafe` (https, no credentials, a public host), `applyAuth` 114 (bearer needs a token, header a name and a value), the server
 * CONNECTS before it saves and answers `201` whatever came of it: `connected`, `needs_auth` or `error`; at most 10 servers `422 limit_reached`; update 351: a changed `url` on a bearer or header server needs the secret
 * again "Enter the token again for the new address.", `tools` by name (an unknown name `422 unknown_tool`), at most 64 enabled tools `422 limit_reached`; delete 537 (204); sync 576). The view never carries a secret,
 * only `auth.has_secret` (`store.go` view 241). The rules are this model's own copy.
 */
class ToolsServer(desk: Desk) {
    @Volatile var role = "admin"
    val servers = LinkedHashMap<String, JsonObject>()
    /** What the server holds as secrets (id to token or header value): never in an answer. */
    val secrets = HashMap<String, String>()
    val writes = mutableListOf<String>()
    @Volatile var failNext: Pair<Int, String>? = null
    @Volatile var delayMs = 0L
    /** What connecting to a new address finds: connected (with the tools), needs_auth, or error. */
    @Volatile var connectOutcome = "connected"
    @Volatile var enabledToolLimit = 64
    val connectTools = listOf(Triple("search", true, false), Triple("create_issue", false, false), Triple("delete_issue", false, true))
    private var next = 100

    init { desk.fallback { r -> handle(r) } }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun rune(s: String) = s.codePointCount(0, s.length)

    fun tools(names: List<Triple<String, Boolean, Boolean>>) = JsonArray(names.map { (n, ro, destructive) ->
        buildJsonObject { put("name", n); put("title", JsonNull); put("description", "Does $n"); put("input_schema", buildJsonObject { put("type", "object") }); put("read_only", ro); put("destructive", destructive); put("enabled", ro); put("policy", if (ro) "auto" else "confirm"); put("verified_only", false) }
    })

    fun seed(id: String, name: String, url: String = "https://mcp.example.com/sse", kind: String = "none", status: String = "connected", error: String? = null, hasSecret: Boolean = false, enabled: Boolean = true, toolNames: List<Triple<String, Boolean, Boolean>> = connectTools, headerName: String? = null): JsonObject {
        val o = buildJsonObject {
            put("id", id); put("name", name); put("slug", name.lowercase().replace(' ', '_')); put("url", url); put("enabled", enabled)
            put("auth", buildJsonObject { put("kind", kind); headerName?.let { put("header_name", it) }; put("has_secret", hasSecret) })
            put("status", status); put("error", error?.let { JsonPrimitive(it) } ?: JsonNull); put("server_info", JsonNull); put("tools", tools(toolNames))
            put("last_synced_at", "2026-01-01T00:00:00Z"); put("created_at", "2026-01-01T00:00:00Z"); put("updated_at", "2026-01-01T00:00:00Z")
        }
        servers[id] = o
        return o
    }

    private fun handle(r: RecordedRequest): MockResponse? {
        val parts = r.url.encodedPath.removePrefix("/v1/").split('/')
        if (parts.size < 2 || parts[0] != "ai" || parts[1] != "mcp-servers") return null
        if (role != "admin") return Answers.forbidden()
        val tail = parts.drop(2)
        return when {
            tail.isEmpty() && r.method == "GET" -> Answers.one(200, buildJsonObject { put("data", JsonArray(servers.values.toList())) })
            tail.isEmpty() && r.method == "POST" -> create(Answers.parse(r.bodyText))
            tail.size == 1 && r.method == "PATCH" -> update(tail[0], Answers.parse(r.bodyText))
            tail.size == 1 && r.method == "DELETE" -> delete(tail[0])
            tail.size == 2 && tail[1] == "sync" && r.method == "POST" -> sync(tail[0])
            else -> null
        }
    }

    private fun publicHttps(raw: String): String? {
        val u = runCatching { java.net.URI(raw.trim()) }.getOrNull() ?: return "Enter a full URL starting with https://."
        val host = u.host?.lowercase() ?: return "Enter a full URL starting with https://."
        if (u.userInfo != null) return "The URL cannot contain a username or password."
        if (u.scheme != "https") return "The URL must use https://."
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".internal") || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.") || host == "::1" || host.startsWith("[")) return "The URL must point to a public internet address."
        return null
    }

    private fun validName(raw: String): Pair<String?, String> {
        val n = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return when { n.isEmpty() -> null to "Name is required."; rune(n) > 60 -> null to "Name must be 60 characters or less."; else -> n to "" }
    }

    private val tokenChars = Regex("^[!#$%&'*+\\-.^_`|~0-9A-Za-z]+$")
    private val refused = setOf("connection", "keep-alive", "proxy-authenticate", "proxy-authorization", "proxy-connection", "te", "trailer", "trailers", "transfer-encoding", "upgrade", "host", "cookie", "accept", "user-agent", "mcp-session-id", "mcp-protocol-version", "last-event-id")
    private fun validHeaderName(n: String) = tokenChars.matches(n) && n.lowercase() !in refused && !n.lowercase().startsWith("content-")
    private fun validSecret(v: String) = v == v.trim() && v.none { (it < ' ' && it != '\t') || it == '\u007f' }

    private val authSchema = mapOf("kind" to K.Str(enum = listOf("none", "bearer", "header", "oauth")), "token" to K.Str(max = 4096), "header_name" to K.Str(max = 100), "header_value" to K.Str(max = 4096))
    private val createSchema = mapOf("name" to K.Str(max = 60, min = 1), "url" to K.Str(max = 2000), "auth" to K.Opt(K.Obj(authSchema)))
    private val patchSchema = mapOf(
        "name" to K.Opt(K.Str(max = 60, min = 1)), "url" to K.Opt(K.Str(max = 2000)), "enabled" to K.Opt(K.Bool), "auth" to K.Opt(K.Obj(authSchema)),
        "tools" to K.Opt(K.Any),
    )

    private fun applyAuth(id: String?, cur: JsonObject?, auth: JsonObject): Triple<String, String?, String>? {
        // kind, header name, secret
        val kind = str(auth, "kind") ?: return null
        val prevKind = cur?.let { (it["auth"] as JsonObject).let { a -> str(a, "kind") } } ?: "none"
        val prevSecret = id?.let { secrets[it] }.orEmpty()
        return when (kind) {
            "none" -> Triple("none", null, "")
            "bearer" -> {
                val t = str(auth, "token").orEmpty()
                if (t.isEmpty() && (prevKind != "bearer" || prevSecret.isEmpty())) return Triple("", null, "Enter the bearer token.")
                if (t.isNotEmpty() && !validSecret(t)) return Triple("", null, "The token contains characters that are not allowed in a header.")
                Triple("bearer", null, t.ifEmpty { prevSecret })
            }
            "header" -> {
                val name = str(auth, "header_name")?.trim().orEmpty().ifEmpty { ((cur?.get("auth") as? JsonObject)?.let { str(it, "header_name") }).orEmpty() }
                if (name.isEmpty()) return Triple("", null, "Enter the header name.")
                if (!validHeaderName(name)) return Triple("", null, "Use a valid header name. Hop-by-hop, Host, Cookie and Content headers are not allowed.")
                val v = str(auth, "header_value").orEmpty()
                if (v.isEmpty() && (prevKind != "header" || prevSecret.isEmpty())) return Triple("", null, "Enter the header value.")
                if (v.isNotEmpty() && !validSecret(v)) return Triple("", null, "The header value contains characters that are not allowed in a header.")
                Triple("header", name, v.ifEmpty { prevSecret })
            }
            else -> Triple("oauth", null, "")
        }
    }

    private fun connected(kind: String): Pair<String, JsonArray> = when {
        connectOutcome == "needs_auth" || kind == "oauth" -> "needs_auth" to JsonArray(emptyList())
        connectOutcome == "error" -> "error" to JsonArray(emptyList())
        else -> "connected" to tools(connectTools)
    }

    private fun create(body: JsonObject): MockResponse {
        Huma.problem(body, createSchema)?.let { return Answers.invalid(it) }
        for (k in listOf("name", "url")) if (k !in body) return Answers.invalid("expected required property $k to be present")
        val name = validName(str(body, "name")!!).let { it.first ?: return Answers.invalid(it.second) }
        publicHttps(str(body, "url")!!)?.let { return Answers.problem(422, "invalid_url", it) }
        if (servers.size >= 10) return Answers.problem(422, "limit_reached", "A workspace can connect at most 10 MCP servers.")
        val authBody = (body["auth"] as? JsonObject) ?: buildJsonObject { put("kind", "none") }
        val (kind, headerName, secret) = applyAuth(null, null, authBody) ?: return Answers.invalid("auth.kind is required")
        if (kind.isEmpty()) return Answers.invalid(secret)
        if (delayMs > 0) Thread.sleep(delayMs)
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val id = "m${++next}"
        val (status, toolList) = connected(kind)
        val finalKind = if (status == "needs_auth" && kind == "none") "oauth" else kind
        servers[id] = buildJsonObject {
            put("id", id); put("name", name); put("slug", name.lowercase().replace(' ', '_')); put("url", str(body, "url")!!.trim()); put("enabled", true)
            put("auth", buildJsonObject { put("kind", finalKind); headerName?.let { put("header_name", it) }; put("has_secret", secret.isNotEmpty()) })
            put("status", status); put("error", if (status == "error") JsonPrimitive("Couldn't connect to mcp.example.com") else JsonNull); put("server_info", JsonNull); put("tools", toolList)
            put("last_synced_at", if (status == "connected") JsonPrimitive("2026-01-02T00:00:00Z") else JsonNull); put("created_at", "2026-01-02T00:00:00Z"); put("updated_at", "2026-01-02T00:00:00Z")
        }
        secrets[id] = secret
        writes += "POST ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(201, servers.getValue(id))
    }

    private fun update(id: String, body: JsonObject): MockResponse {
        Huma.problem(body, patchSchema)?.let { return Answers.invalid(it) }
        if (delayMs > 0) Thread.sleep(delayMs)
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val cur = servers[id] ?: return Answers.notFound("MCP server")
        val m = cur.toMutableMap()
        val curAuth = cur["auth"] as JsonObject
        str(body, "name")?.let { m["name"] = JsonPrimitive(validName(it).let { p -> p.first ?: return Answers.invalid(p.second) }) }
        var urlChanged = false
        str(body, "url")?.let { u ->
            publicHttps(u)?.let { return Answers.problem(422, "invalid_url", it) }
            if (u.trim() != str(cur, "url")) { urlChanged = true; m["url"] = JsonPrimitive(u.trim()) }
        }
        var auth = curAuth
        val authBody = body["auth"] as? JsonObject
        if (authBody != null) {
            val (kind, headerName, secret) = applyAuth(id, cur, authBody) ?: return Answers.invalid("auth.kind is required")
            if (kind.isEmpty()) return Answers.invalid(secret)
            auth = buildJsonObject { put("kind", kind); headerName?.let { put("header_name", it) }; put("has_secret", secret.isNotEmpty()) }
            secrets[id] = secret
        }
        val kindNow = str(auth, "kind")
        if (urlChanged && (kindNow == "bearer" || kindNow == "header")) {
            val fresh = authBody != null && ((kindNow == "bearer" && !str(authBody, "token").isNullOrEmpty()) || (kindNow == "header" && !str(authBody, "header_value").isNullOrEmpty()))
            if (!fresh) return Answers.invalid("Enter the token again for the new address.")
        }
        m["auth"] = auth
        (body["enabled"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { m["enabled"] = it }
        (body["tools"] as? JsonObject)?.let { tools ->
            val list = (m["tools"] as JsonArray).map { (it as JsonObject).toMutableMap() }
            for ((name, patchEl) in tools) {
                val tool = list.firstOrNull { (it["name"] as JsonPrimitive).content == name } ?: return Answers.problem(422, "unknown_tool", "This server has no tool named $name.")
                val p = patchEl as? JsonObject ?: return Answers.invalid("tool settings must be an object")
                for (key in p.keys) if (key !in listOf("enabled", "policy", "verified_only")) return Answers.invalid("unexpected property $key")
                (p["enabled"] as? JsonPrimitive)?.let { tool["enabled"] = it }
                (p["policy"] as? JsonPrimitive)?.let { if (it.content != "auto" && it.content != "confirm") return Answers.invalid("Policy is auto or confirm."); tool["policy"] = it }
                (p["verified_only"] as? JsonPrimitive)?.let { tool["verified_only"] = it }
            }
            val enabledAll = servers.entries.filter { it.key != id }.sumOf { (it.value["tools"] as JsonArray).count { t -> ((t as JsonObject)["enabled"] as? JsonPrimitive)?.booleanOrNull == true } } + list.count { (it["enabled"] as? JsonPrimitive)?.booleanOrNull == true }
            if (enabledAll > enabledToolLimit) return Answers.problem(422, "limit_reached", "A workspace can enable at most 64 MCP tools.")
            m["tools"] = JsonArray(list.map { JsonObject(it) })
        }
        servers[id] = JsonObject(m)
        writes += "PATCH $id ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(200, servers.getValue(id))
    }

    private fun delete(id: String): MockResponse {
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        if (servers.remove(id) == null) return Answers.notFound("MCP server")
        secrets.remove(id)
        writes += "DELETE $id"
        return Answers.empty204()
    }

    private fun sync(id: String): MockResponse {
        if (delayMs > 0) Thread.sleep(delayMs)
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val cur = servers[id] ?: return Answers.notFound("MCP server")
        servers[id] = JsonObject(cur + mapOf("status" to JsonPrimitive("connected"), "error" to JsonNull))
        writes += "SYNC $id"
        return Answers.one(200, servers.getValue(id))
    }

    fun bodyOf(prefix: String): JsonObject = Answers.parse(writes.last { it.startsWith(prefix) }.substringAfter(' ').let { if (prefix.startsWith("PATCH")) it.substringAfter(' ') else it })
}
