package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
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
 * The mailbox create and the connect options of the model server, written from the Go and NOT from the app's rules: `internal/email/api_mailboxes.go` create 221 (admin + `settings:write`; `createMailboxInput` 36: name 1..64,
 * email <= 254, display_name <= 64, `inbound_kind` forwarding|imap|google|microsoft, `outbound_kind` smtp|google|microsoft|system, config, `password` and `smtp_password` <= 1024, team_id, brand_id, verify; `checkReceive` 1193:
 * IMAP while off is `422 imap_off`; `system` out while off is `422 system_send_off`; google and microsoft in are refused here), `validateMailbox` 1064 (name via displayname, a valid address not on the forwarding domain,
 * IMAP: host lowercased, a public host, port default 993/143 and TLS tls|starttls, username defaults to the address, `422 "Enter the IMAP password."`; SMTP likewise with 465/587 and `smtpPassword()` = `smtp_password` else
 * `password`: `422 "Enter the SMTP password."`; forwarding clears the IMAP keys, system out clears the SMTP keys), `beforeCreate` `connect.go` 245 (`verify` with IMAP in or SMTP out signs in first: `422 mailbox_connection_failed`
 * with `inbound`, `outbound`, `cause`, and nothing is saved), the team check, the duplicate address `409 conflict`, `Plan.CheckMailbox` (`402 plan_limit`), `201` with the mailbox (`forwarding_address` for forwarding); and
 * `connect.go` 124-147 (`connect-options`: `forwarding{enabled,domain}`, `mailbox_imap`, `instance_imap`, `system_send`, `system_sender`, admin + `settings:read`).
 */
class MailboxCreateServer(desk: de.swovo.opendesk.core.stores.Desk, private val channels: ChannelsServer) {
    @Volatile var role = "admin"
    @Volatile var forwardingEnabled = true
    @Volatile var forwardingDomain = "in.opendesk.test"
    @Volatile var imapAllowed = true
    @Volatile var systemSend = true
    @Volatile var optionsFail = false
    @Volatile var planLimit = 100
    /** The hosts and passwords the servers refuse: signing in to them fails. */
    val badHosts = mutableSetOf("bad.example.com"); val badPasswords = mutableSetOf("wrong")
    val teams = mutableSetOf("t1")
    val brands = mutableSetOf("b1")
    /** `METHOD path body` of every create (the body as received: a test asserts what a body held). */
    val bodies = mutableListOf<JsonObject>()
    @Volatile var failNext: Pair<Int, String>? = null
    private var next = 0

    init { desk.fallback { r -> handle(r) } }

    private fun problem(code: Int, kind: String, detail: String) = json(code, """{"code":"$kind","detail":${JsonPrimitive(detail)}}""")
    private fun invalid(detail: String) = problem(422, "validation_failed", detail)
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private val schema = mapOf(
        "name" to K.Str(max = 64, min = 1), "email" to K.Str(max = 254), "display_name" to K.Str(max = 64), "inbound_kind" to K.Str(enum = listOf("forwarding", "imap", "google", "microsoft")),
        "outbound_kind" to K.Str(enum = listOf("smtp", "google", "microsoft", "system")),
        "config" to K.Obj(mapOf(
            "imap_host" to K.Str(), "imap_port" to K.Num(), "imap_username" to K.Str(), "imap_tls" to K.Str(enum = listOf("tls", "starttls", "none")),
            "smtp_host" to K.Str(), "smtp_port" to K.Num(), "smtp_username" to K.Str(), "smtp_tls" to K.Str(enum = listOf("tls", "starttls", "none")),
        )),
        "password" to K.Str(max = 1024), "smtp_password" to K.Str(max = 1024), "team_id" to K.Str(), "brand_id" to K.Str(), "verify" to K.Bool,
    )

    private fun handle(r: RecordedRequest): MockResponse? {
        val path = r.url.encodedPath
        return when {
            path == "/v1/mailboxes/connect-options" && r.method == "GET" -> options()
            path == "/v1/mailboxes" && r.method == "POST" -> create(r)
            else -> null
        }
    }

    private fun options(): MockResponse {
        if (role != "admin") return problem(403, "forbidden", "no")
        if (optionsFail) return problem(500, "internal", "boom")
        return json(200, Json.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("google", buildJsonObject { put("configured", false); put("oauth", false); put("api_sync", false) }); put("microsoft", buildJsonObject { put("configured", false); put("oauth", false); put("api_sync", false) })
            put("forwarding", buildJsonObject { put("enabled", forwardingEnabled); put("domain", forwardingDomain) }); put("mailbox_imap", imapAllowed); put("instance_imap", imapAllowed); put("system_send", systemSend); put("system_sender", "no-reply@opendesk.test")
        }))
    }

    private fun hostProblem(label: String, raw: String?): MockResponse? {
        val h = raw.orEmpty().trim().trimEnd('.').lowercase()
        if (h.isEmpty()) return invalid("Enter the $label server host.")
        if (h.length > 253 || h.any { it in "/:@ \t\r\n?#[]" }) return invalid("$label host: enter a host name like imap.example.com")
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal") || Regex("^(10|127)\\.\\d+\\.\\d+\\.\\d+$|^192\\.168\\.\\d+\\.\\d+$|^172\\.(1[6-9]|2\\d|3[01])\\.\\d+\\.\\d+$").matches(h)) return invalid("The $label server must be a public address.")
        return null
    }

    private fun validAddress(a: String) = a.isNotEmpty() && a.length <= 254 && a.none { it.isWhitespace() || it in "<>\"" } && a.count { it == '@' } == 1 && !a.startsWith("@") && "." in a.substringAfter('@')

    private fun create(r: RecordedRequest): MockResponse {
        if (role != "admin") return problem(403, "forbidden", "no")
        val body = Json.parseToJsonElement(r.bodyText.ifBlank { "{}" }).jsonObject
        Huma.problem(body, schema)?.let { return invalid(it) }
        if (!body.containsKey("inbound_kind") || !body.containsKey("outbound_kind") || !body.containsKey("email") || !body.containsKey("name")) return invalid("expected required property")
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val inbound = str(body, "inbound_kind")!!; val outbound = str(body, "outbound_kind")!!
        if (inbound == "imap" && !imapAllowed) return problem(422, "imap_off", "Receiving over IMAP is off on this instance. Forward the address to opendesk instead.")
        if (outbound == "system" && !systemSend) return problem(422, "system_send_off", "Sending through opendesk is off on this instance.")
        if (inbound == "google" || inbound == "microsoft") return invalid("Connect Google mailboxes with POST /v1/mailboxes/oauth/google/start.")
        if (outbound == "google" || outbound == "microsoft") return invalid("Sending through Google needs a mailbox connected with Google.")
        val name = str(body, "name")!!.trim()
        if (name.isEmpty() || name.any { it == '<' || it == '>' || it.isISOControl() } || "@" in name) return invalid("Name can't contain a link, web address or email address.")
        val email = str(body, "email")!!.trim().lowercase()
        if (!validAddress(email)) return invalid("Enter a valid email address.")
        if (email.substringAfter('@').equals(forwardingDomain, true)) return invalid("The mailbox address cannot be on the inbound forwarding domain.")
        val config = (body["config"] as? JsonObject).orEmpty().toMutableMap()
        val password = str(body, "password").orEmpty(); val smtpPassword = str(body, "smtp_password").orEmpty().ifEmpty { password }
        fun endpoint(prefix: String, label: String, tlsPort: Int, startPort: Int): MockResponse? {
            hostProblem(label, (config["${prefix}_host"] as? JsonPrimitive)?.content)?.let { return it }
            var mode = (config["${prefix}_tls"] as? JsonPrimitive)?.content.orEmpty()
            var port = (config["${prefix}_port"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
            if (mode == "none") return invalid("The $label connection must use TLS.")
            if (mode.isEmpty()) mode = if (port == 0 || port == tlsPort) "tls" else "starttls"
            if (port == 0) port = if (mode == "tls") tlsPort else startPort
            if (port < 1 || port > 65535) return invalid("The $label port must be between 1 and 65535.")
            config["${prefix}_tls"] = JsonPrimitive(mode); config["${prefix}_port"] = JsonPrimitive(port)
            if ((config["${prefix}_username"] as? JsonPrimitive)?.content.orEmpty().trim().isEmpty()) config["${prefix}_username"] = JsonPrimitive(email)
            return null
        }
        if (inbound == "forwarding") { config.remove("imap_host"); config.remove("imap_port"); config.remove("imap_username"); config.remove("imap_tls") }
        else { endpoint("imap", "IMAP", 993, 143)?.let { return it }; if (password.isEmpty()) return invalid("Enter the IMAP password.") }
        if (outbound == "system") { config.remove("smtp_host"); config.remove("smtp_port"); config.remove("smtp_username"); config.remove("smtp_tls") }
        else { endpoint("smtp", "SMTP", 465, 587)?.let { return it }; if (smtpPassword.isEmpty()) return invalid("Enter the SMTP password.") }
        val verify = (body["verify"] as? JsonPrimitive)?.booleanOrNull == true
        if (verify && (inbound == "imap" || outbound == "smtp")) {
            val inHost = (config["imap_host"] as? JsonPrimitive)?.content; val outHost = (config["smtp_host"] as? JsonPrimitive)?.content
            val inOk = inbound != "imap" || (inHost !in badHosts && password !in badPasswords)
            val outOk = outbound != "smtp" || (outHost !in badHosts && smtpPassword !in badPasswords)
            if (!inOk || !outOk) return json(422, """{"code":"mailbox_connection_failed","title":"Unprocessable Entity","detail":"The password was refused. Nothing was saved.","inbound":{"ok":$inOk},"outbound":{"ok":$outOk},"cause":{"title":"The password was refused"}}""")
        }
        str(body, "team_id")?.let { if (it !in teams) return invalid("team_id does not exist in this workspace") }
        str(body, "brand_id")?.let { if (it !in brands) return invalid("brand_id does not exist in this workspace") }
        if (channels.mailboxes.values.any { str(it, "email") == email }) return problem(409, "conflict", "A mailbox with that address already exists in this workspace.")
        if (channels.mailboxes.size >= planLimit) return problem(402, "plan_limit", "Your plan includes $planLimit mailboxes. Upgrade to add more.")
        val id = "mbn${++next}"
        val out = buildJsonObject {
            put("id", id); put("name", name); put("email", email); put("display_name", str(body, "display_name").orEmpty()); put("inbound_kind", inbound); put("outbound_kind", outbound)
            put("forwarding_address", if (inbound == "forwarding") "mb-$id@$forwardingDomain" else "")
            put("config", JsonObject(config)); put("team_id", str(body, "team_id")?.let { JsonPrimitive(it) } ?: JsonNull); put("brand_id", str(body, "brand_id") ?: "b1")
            put("status", "active"); put("receiving", "ok"); put("sending", "ok"); put("from_name_format", "{agent} at {mailbox}"); put("aliases", JsonArray(emptyList()))
            put("signature_html", ""); put("auto_reply_enabled", false); put("auto_reply_subject", ""); put("auto_reply_html", "")
        }
        channels.mailboxes[id] = out
        channels.secrets[id] = password to smtpPassword
        bodies += body
        return json(201, Json.encodeToString(JsonObject.serializer(), out))
    }
}
