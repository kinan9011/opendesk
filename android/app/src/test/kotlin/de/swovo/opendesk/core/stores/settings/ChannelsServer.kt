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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * A stand-in for the Channels endpoints, written from the Go handlers and used by every Channels store test (lesson 36: the tests model the server where the bug
 * is about the server). What it copies, with the handler it comes from:
 *
 * - `internal/email/api_mailboxes.go`: bodies `createMailboxInput` 38 and `updateMailboxInput` 84 (huma: unknown key, JSON type, enum, length), `mailboxConfigPatch` 62,
 *   list 156 (cursor-paged, `limit` 1..100, default 50, RoleAgent), get 199, patch 309 with `applyPatch` 858 (a `*string` is "not given" when `null`; `team_id` `""` clears,
 *   anything else must be a team of the workspace; `brand_id` a brand of the workspace; `status` active or disabled; a password is changed when it differs from the stored one
 *   and **a blank one clears it**, which `validateMailbox` 1064 refuses for an IMAP or SMTP mailbox: "Enter the IMAP password."), delete 540 (204), usage 585, test 613,
 *   `canSeeConfig` 633 (config, folders and trusted senders are for admins), `contracts/api.md` `MailboxCheck`.
 * - `internal/email/sender.go` `cleanFromNameFormat` 32 over `internal/fromname.Clean` (80 characters, no `<` `>`, the five variables, blank = "{agent} at {mailbox}").
 * - `internal/displayname.Check` (names: 64 characters, no markup, no link, a letter or number).
 * - `internal/email/connect.go` `connectionFailed` 77 (`422 mailbox_connection_failed` with the legs and the cause, nothing stored).
 *
 * A password is held in [secrets] only: the answers never carry one (`Mailbox` has no password key). List answers are `{"data": [...], "next_cursor": ...}`.
 */
class ChannelsServer(desk: Desk) {
    // ---- shared ----
    /** The caller's role as the server sees it: `viewer`, `agent`, `admin`. */
    @Volatile var role = "admin"
    val writes = mutableListOf<String>()
    @Volatile var failNext: Pair<Int, String>? = null
    private var next = 100
    private fun newId(prefix: String) = "$prefix${++next}"

    val teams = mutableSetOf("team1", "team2")
    val brands = LinkedHashMap<String, String>().apply { put("b1", "Acme") }

    // ---- mailboxes ----
    val mailboxes = LinkedHashMap<String, JsonObject>()
    /** What the server stores as passwords (id to IMAP password, SMTP password): never in an answer. */
    val secrets = HashMap<String, Pair<String, String>>()
    @Volatile var verifyFails = false
    @Volatile var usage = 3 to 1
    @Volatile var testAnswer: JsonObject = buildJsonObject {
        put("inbound", buildJsonObject { put("ok", true); put("error", "") }); put("outbound", buildJsonObject { put("ok", true); put("error", "") })
    }

    /** The brands, widgets and routing rules are answered by their own model servers, which hook in here. */
    var brandHook: ((RecordedRequest) -> MockResponse?)? = null
    var routingHook: ((RecordedRequest) -> MockResponse?)? = null
    var phoneHook: ((RecordedRequest) -> MockResponse?)? = null
    var supportHook: ((RecordedRequest) -> MockResponse?)? = null

    init { desk.fallback { r -> handle(r) } }

    private fun problem(code: Int, kind: String, detail: String) = json(code, """{"code":"$kind","detail":${JsonPrimitive(detail)}}""")
    private fun invalid(detail: String) = problem(422, "validation_failed", detail)
    private fun forbidden() = problem(403, "forbidden", "You don't have access.")
    private fun notFound(what: String) = problem(404, "not_found", "$what not found")
    private fun one(code: Int, o: JsonObject) = json(code, Json.encodeToString(JsonObject.serializer(), o))
    private fun parse(r: RecordedRequest): JsonObject = Json.parseToJsonElement(r.bodyText.ifBlank { "{}" }).jsonObject

    fun seedMailbox(
        id: String, name: String, email: String = "$id@acme.com", inbound: String = "forwarding", outbound: String = "smtp", team: String? = null, brand: String = "b1",
        status: String = "active", imapPassword: String = "", smtpPassword: String = "pw",
    ): JsonObject {
        val config = buildJsonObject {
            if (inbound == "imap") { put("imap_host", "imap.acme.com"); put("imap_port", 993); put("imap_username", email); put("imap_tls", "tls") }
            if (outbound == "smtp") { put("smtp_host", "smtp.acme.com"); put("smtp_port", 465); put("smtp_username", email); put("smtp_tls", "tls") }
        }
        val m = buildJsonObject {
            put("id", id); put("name", name); put("email", email); put("display_name", ""); put("inbound_kind", inbound); put("outbound_kind", outbound)
            put("forwarding_address", "$id@in.opendesk.test"); put("config", config); put("team_id", team?.let { JsonPrimitive(it) } ?: JsonNull)
            put("signature_html", "<p>Regards</p>"); put("auto_reply_enabled", false); put("auto_reply_subject", ""); put("auto_reply_html", "")
            put("status", status); put("last_error", ""); put("receiving", "ok"); put("sending", "ok"); put("brand_id", brand)
            put("aliases", JsonArray(emptyList())); put("from_name_format", "{agent} at {mailbox}"); put("imap_folders", JsonArray(emptyList())); put("imap_sent_folder", "")
            put("created_at", "2026-01-01T00:00:00Z")
        }
        mailboxes[id] = m
        secrets[id] = imapPassword to smtpPassword
        return m
    }

    private val mailboxSchema: Map<String, K> = mapOf(
        "name" to K.Opt(K.Str(max = 64, min = 1)), "email" to K.Opt(K.Str(max = 254)), "display_name" to K.Opt(K.Str(max = 64)),
        "inbound_kind" to K.Opt(K.Str(enum = listOf("forwarding", "imap", "google", "microsoft"))), "outbound_kind" to K.Opt(K.Str(enum = listOf("smtp", "google", "microsoft", "system"))),
        "config" to K.Opt(K.Obj(mapOf(
            "imap_host" to K.Opt(K.Str()), "imap_port" to K.Opt(K.Num(1, 65535)), "imap_username" to K.Opt(K.Str()), "imap_tls" to K.Opt(K.Str(enum = listOf("tls", "starttls", "none"))),
            "smtp_host" to K.Opt(K.Str()), "smtp_port" to K.Opt(K.Num(1, 65535)), "smtp_username" to K.Opt(K.Str()), "smtp_tls" to K.Opt(K.Str(enum = listOf("tls", "starttls", "none"))),
            "sync_start" to K.Opt(K.Str(enum = listOf("recent", "new"))), "provider_mark_read" to K.Opt(K.Bool), "provider_archive_on_solve" to K.Opt(K.Bool), "provider_label" to K.Opt(K.Bool),
        ))),
        "password" to K.Opt(K.Bytes(1024)), "smtp_password" to K.Opt(K.Bytes(1024)), "team_id" to K.Opt(K.Str()), "signature_html" to K.Opt(K.Str()), "auto_reply_enabled" to K.Opt(K.Bool),
        "auto_reply_subject" to K.Opt(K.Str(max = 200)), "auto_reply_html" to K.Opt(K.Str()), "status" to K.Opt(K.Str(enum = listOf("active", "disabled"))),
        "ai_answers" to K.Opt(K.Bool), "ai_answers_mode" to K.Opt(K.Str(enum = listOf("draft", "send"))), "ai_answers_outside_hours" to K.Opt(K.Bool),
        "brand_id" to K.Opt(K.Str()), "aliases" to K.Opt(K.Arr(200, K.Str())), "imap_folders" to K.Opt(K.Arr(10, K.Str())), "imap_sent_folder" to K.Opt(K.Str(max = 255)),
        "alias_teams" to K.Opt(K.Any), "alias_settings" to K.Opt(K.Any), "from_name_format" to K.Opt(K.Str(max = 200)), "trusted_form_senders" to K.Opt(K.Arr(50, K.Str())),
        "keep_automatic_mail" to K.Opt(K.Bool), "personal_replies" to K.Opt(K.Any), "verify" to K.Bool, "bot_id" to K.Any,
    )

    // ---- names, mirrored from internal/displayname and internal/fromname (not from the app's own copy) ----
    private fun nameProblem(label: String, raw: String, optional: Boolean): String? {
        val s = raw.trim().replace(Regex("\\s+"), " ")
        if (s.isEmpty()) return if (optional) null else "$label is required."
        if (s.codePointCount(0, s.length) > 64) return "$label must be 64 characters or less."
        if (s.any { it == '<' || it == '>' || it == '`' || it == '\\' || it.isISOControl() }) return "$label contains characters that are not allowed."
        val folded = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC).lowercase()
        if ("@" in folded || "//" in folded || "www." in folded || Regex("""[\p{L}\p{N}-]\.(?:\p{L}{2,}|xn--)""").containsMatchIn(folded) || Regex("""\d{1,3}(\.\d{1,3}){3}""").containsMatchIn(folded)) return "$label cannot contain a link, web address or email address."
        if (s.none { Character.isLetter(it.code) || Character.isDigit(it.code) }) return "$label must contain a letter or a number."
        return null
    }

    private fun formatProblem(raw: String): String? {
        val s = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (s.isEmpty()) return null
        if (s.codePointCount(0, s.length) > 80) return "from_name_format must be 80 characters or less"
        if ('<' in s || '>' in s) return "from_name_format cannot contain < or > characters"
        val rest = Regex("""\{([a-z_]+)\}""").replace(s) { if (it.groupValues[1] in listOf("agent", "agent_first", "team", "brand", "mailbox")) "" else it.value }
        if ('{' in rest || '}' in rest) return "from_name_format takes only the variables {agent}, {agent_first}, {team}, {brand} and {mailbox}"
        return null
    }

    private fun publicView(m: JsonObject, admin: Boolean): JsonObject = if (admin) m else JsonObject(m - "config" - "imap_folders" - "trusted_form_senders" - "imap_sent_folder")

    // ---- routes ----
    private fun handle(r: RecordedRequest): MockResponse? {
        val path = r.url.encodedPath
        val parts = path.removePrefix("/v1/").split('/')
        return when {
            path == "/v1/mailboxes" && r.method == "GET" -> listMailboxes(r)
            parts.firstOrNull() == "mailboxes" && parts.size == 2 && parts[1] != "connect-options" -> mailbox(r, parts[1])
            parts.firstOrNull() == "mailboxes" && parts.size == 3 && parts[2] == "usage" && r.method == "GET" -> mailboxUsage(parts[1])
            parts.firstOrNull() == "mailboxes" && parts.size == 3 && parts[2] == "test" && r.method == "POST" -> mailboxTest(parts[1])
            parts.firstOrNull() == "brands" || parts.firstOrNull() == "widgets" -> brandHook?.invoke(r) ?: if (path == "/v1/brands" && r.method == "GET") brandList() else null
            parts.firstOrNull() == "routing-rules" -> routingHook?.invoke(r)
            parts.firstOrNull() == "phone" -> phoneHook?.invoke(r)
            parts.firstOrNull() == "support-channels" -> supportHook?.invoke(r)
            else -> null
        }
    }

    private fun agentOrAbove() = role == "agent" || role == "admin"

    private fun listMailboxes(r: RecordedRequest): MockResponse {
        if (!agentOrAbove()) return forbidden()
        val limit = (r.url.queryParameter("limit")?.toIntOrNull() ?: 50).also { if (it !in 1..100) return invalid("limit out of range") }
        val from = r.url.queryParameter("cursor")?.removePrefix("c")?.toIntOrNull() ?: 0
        val all = mailboxes.values.toList()
        val page = all.drop(from).take(limit)
        val nextCursor = if (from + limit < all.size) JsonPrimitive("c${from + limit}") else JsonNull
        return one(200, buildJsonObject { put("data", JsonArray(page.map { publicView(it, role == "admin") })); put("next_cursor", nextCursor) })
    }

    private fun mailbox(r: RecordedRequest, id: String): MockResponse = when (r.method) {
        "GET" -> if (!agentOrAbove()) forbidden() else mailboxes[id]?.let { one(200, publicView(it, role == "admin")) } ?: notFound("Mailbox")
        "PATCH" -> if (role != "admin") forbidden() else patch(id, parse(r))
        "DELETE" -> if (role != "admin") forbidden() else failNext?.also { failNext = null }?.let { problem(it.first, it.second, "failed") }
            ?: if (mailboxes.remove(id) == null) notFound("Mailbox") else { secrets.remove(id); writes += "DELETE $id"; json(204, "") }
        else -> problem(405, "method_not_allowed", "no")
    }

    private fun patch(id: String, body: JsonObject): MockResponse {
        Huma.problem(body, mailboxSchema)?.let { return invalid(it) }
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val current = mailboxes[id] ?: return notFound("Mailbox")
        val m = current.toMutableMap()
        var (imapPw, smtpPw) = secrets[id] ?: ("" to "")
        var changed = false
        var credsChanged = false
        var configChanged = false
        fun str(key: String) = (body[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        str("name")?.let { v -> nameProblem("Name", v, false)?.let { return invalid(it) }; val n = v.trim().replace(Regex("\\s+"), " "); if (n != (current["name"] as JsonPrimitive).content) { m["name"] = JsonPrimitive(n); changed = true } }
        str("display_name")?.let { v -> nameProblem("Display name", v, true)?.let { return invalid(it) }; val n = v.trim().replace(Regex("\\s+"), " "); if (n != (current["display_name"] as JsonPrimitive).content) { m["display_name"] = JsonPrimitive(n); changed = true } }
        str("from_name_format")?.let { v ->
            formatProblem(v)?.let { return invalid(it) }
            val n = if (v.isBlank()) "{agent} at {mailbox}" else v.trim().split(Regex("\\s+")).joinToString(" ")
            if (n != (current["from_name_format"] as JsonPrimitive).content) { m["from_name_format"] = JsonPrimitive(n); changed = true }
        }
        str("team_id")?.let { v ->
            val next: JsonElement = if (v == "") JsonNull else if (v in teams) JsonPrimitive(v) else return invalid("team_id does not exist in this workspace")
            if (next != current["team_id"]) { m["team_id"] = next; changed = true }
        }
        str("brand_id")?.let { v -> if (v !in brands) return invalid("brand_id is not a brand of this workspace"); if (JsonPrimitive(v) != current["brand_id"]) { m["brand_id"] = JsonPrimitive(v); changed = true } }
        str("status")?.let { v -> if (JsonPrimitive(v) != current["status"]) { m["status"] = JsonPrimitive(v); changed = true } else if (v == "active") changed = true }
        (body["config"] as? JsonObject)?.let { patch ->
            val cfg = (current["config"] as? JsonObject)?.toMutableMap() ?: mutableMapOf()
            for ((k, v) in patch) if (v !is JsonNull && (k.startsWith("imap_") || k.startsWith("smtp_"))) {
                val value = if (v is JsonPrimitive && v.isString) JsonPrimitive(v.content.trim()) else v
                if (cfg[k] != value) { cfg[k] = value; configChanged = true }
            }
            if (configChanged) { m["config"] = JsonObject(cfg); changed = true }
        }
        body["password"]?.takeIf { it !is JsonNull }?.let { v -> val p = (v as JsonPrimitive).content; if (p != imapPw) { imapPw = p; credsChanged = true } }
        body["smtp_password"]?.takeIf { it !is JsonNull }?.let { v -> val p = (v as JsonPrimitive).content; if (p != smtpPw) { smtpPw = p; credsChanged = true } }
        if (credsChanged) changed = true
        if (!changed) return one(200, publicView(current, true))
        // validateMailbox (1064): a mailbox that reads over IMAP needs its password, one that sends over SMTP needs its host and password.
        val inbound = (m["inbound_kind"] as JsonPrimitive).content
        val outbound = (m["outbound_kind"] as JsonPrimitive).content
        val cfg = m["config"] as? JsonObject ?: JsonObject(emptyMap())
        fun host(k: String) = (cfg[k] as? JsonPrimitive)?.content.orEmpty()
        if (inbound == "imap") {
            if (host("imap_host").isEmpty() || host("imap_host").let { it == "localhost" || it.startsWith("10.") || it.startsWith("192.168.") }) return invalid("IMAP host must be a public server.")
            if (imapPw.isEmpty()) return invalid("Enter the IMAP password.")
        }
        if (outbound == "smtp") {
            if (host("smtp_host").isEmpty() || host("smtp_host").let { it == "localhost" || it.startsWith("10.") || it.startsWith("192.168.") }) return invalid("SMTP host must be a public server.")
            if ((smtpPw.ifEmpty { imapPw }).isEmpty()) return invalid("Enter the SMTP password.")
        }
        if (body["verify"]?.let { (it as JsonPrimitive).booleanOrNull } == true && (configChanged || credsChanged) && verifyFails) {
            return json(422, """{"status":422,"title":"Unprocessable Entity","code":"mailbox_connection_failed","detail":"We couldn't sign in. Nothing was saved.","inbound":{"ok":false,"error":"auth"},"outbound":{"ok":true,"error":""},"cause":{"code":"auth","title":"The server refused the password","fix":"Check the password.","retryable":true}}""")
        }
        secrets[id] = imapPw to smtpPw
        val out = JsonObject(m)
        mailboxes[id] = out
        writes += "PATCH $id ${Json.encodeToString(JsonObject.serializer(), body)}"
        return one(200, out)
    }

    private fun mailboxUsage(id: String): MockResponse {
        if (role != "admin") return forbidden()
        if (id !in mailboxes) return notFound("Mailbox")
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        return one(200, buildJsonObject { put("tickets", usage.first); put("open", usage.second) })
    }

    private fun mailboxTest(id: String): MockResponse {
        if (role != "admin") return forbidden()
        if (id !in mailboxes) return notFound("Mailbox")
        return one(200, testAnswer)
    }

    private fun brandList(): MockResponse =
        one(200, buildJsonObject { put("data", JsonArray(brands.map { (id, name) -> buildJsonObject { put("id", id); put("name", name); put("is_default", id == brands.keys.first()) } })); put("next_cursor", JsonNull) })

    /** Every accepted write, by its first words (`PATCH m1`). */
    fun wrote(prefix: String) = writes.filter { it.startsWith(prefix) }
    fun bodyOf(prefix: String): JsonObject = Json.parseToJsonElement(wrote(prefix).last().substringAfter(' ').substringAfter(' ')).jsonObject
}
