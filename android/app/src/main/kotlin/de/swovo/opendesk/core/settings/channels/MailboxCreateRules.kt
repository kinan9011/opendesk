package de.swovo.opendesk.core.settings.channels

import de.swovo.opendesk.core.settings.DisplayName
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What this instance offers for a new mailbox (`GET /v1/mailboxes/connect-options`, `internal/email/connect.go` 90-101): the form draws only what is on. */
data class ConnectOptions(val forwarding: Boolean, val forwardingDomain: String, val imap: Boolean, val systemSend: Boolean) {
    val canReceive get() = forwarding || imap
    companion object {
        fun parse(o: JsonObject): ConnectOptions {
            val f = o["forwarding"] as? JsonObject
            fun flag(src: JsonObject?, k: String) = (src?.get(k) as? JsonPrimitive)?.booleanOrNull == true
            return ConnectOptions(flag(f, "enabled"), ((f?.get("domain") as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()).trim().lowercase().take(253), flag(o, "mailbox_imap"), flag(o, "system_send"))
        }
    }
}

enum class Receive { Forwarding, Imap }
enum class Send { Smtp, System }

/** A server the mailbox signs in to: the host, how the connection is secured (`tls` on 993/465, `starttls` on 143/587), the port and the sign-in name (the address when left empty). */
data class Endpoint(val host: String = "", val security: String = "tls", val port: String = "", val username: String = "")

/** The form of a new mailbox. The passwords are NOT here: they are typed into write-only boxes and handed to the store at the moment of sending. */
data class MailboxDraft(
    val name: String = "", val address: String = "", val senderName: String = "", val receive: Receive = Receive.Forwarding, val imap: Endpoint = Endpoint(port = "993"), val send: Send = Send.Smtp,
    val smtp: Endpoint = Endpoint(port = "465"), val samePassword: Boolean = true, val brandId: String? = null, val teamId: String? = null,
)

/**
 * The rules of a new mailbox, mirrored from `internal/email/api_mailboxes.go` `validateMailbox` 1064, `normalizeEndpoint` 1212, `validAddress` 1253 and `netguard.go` `validHost` 68. What the server decides alone (a host that
 * resolves to a private address, the plan limit, an address that exists) is mapped by code. **Every key the form draws is sent explicitly** (the kinds, the ports, the security, the sign-in names): none relies on a server
 * default, and `verify` is always true so the server signs in to the servers first and saves nothing when it cannot.
 */
object MailboxCreateRules {
    const val MAX_NAME = 64
    const val MAX_ADDRESS = 254
    const val MAX_PASSWORD = 1024

    fun defaultPort(receive: Boolean, security: String) = if (receive) (if (security == "tls") 993 else 143) else (if (security == "tls") 465 else 587)

    /** `validAddress`: at most 254 characters, no space or `<>"`, one address, a dot in its domain. */
    fun addressProblem(raw: String, forwardingDomain: String): String? {
        val a = raw.trim().lowercase()
        if (a.isEmpty() || a.length > MAX_ADDRESS || a.any { it.isWhitespace() || it == '<' || it == '>' || it == '"' || it.isISOControl() }) return "Enter a valid email address."
        val at = a.indexOf('@')
        if (at <= 0 || at != a.lastIndexOf('@') || at == a.length - 1) return "Enter a valid email address."
        val domain = a.substring(at + 1)
        if ('.' !in domain || domain.startsWith('.') || domain.endsWith('.') || ".." in domain) return "Enter a valid email address."
        if (forwardingDomain.isNotEmpty() && domain.equals(forwardingDomain, true)) return "The mailbox address cannot be on the inbound forwarding domain."
        return null
    }

    private fun privateLiteral(h: String): Boolean {
        val p = h.split('.').takeIf { it.size == 4 && it.all { x -> x.isNotEmpty() && x.all(Char::isDigit) && x.length <= 3 } }?.map { it.toInt() } ?: return false
        if (p.any { it > 255 }) return false
        val (a, b) = p[0] to p[1]
        return a == 0 || a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) || (a == 100 && b in 64..127) || a >= 224
    }

    /** `normalizeEndpoint` and `validHost` as far as the app can know them: the shape of a host name and the obviously private ones. Null or the server's own line. */
    fun hostProblem(label: String, raw: String): String? {
        val h = raw.trim().trimEnd('.').lowercase()
        if (h.isEmpty()) return "Enter the $label server host."
        if (h.length > 253 || h.any { it in "/:@ \t\r\n?#[]" || it.isISOControl() }) return "$label host: enter a host name like imap.example.com"
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal") || privateLiteral(h)) return "The $label server must be a public address."
        return null
    }

    private fun endpointProblem(label: String, e: Endpoint): String? {
        hostProblem(label, e.host)?.let { return it }
        if (e.security != "tls" && e.security != "starttls") return "Pick how the $label connection is secured."
        val port = e.port.trim().toIntOrNull() ?: return "The $label port must be between 1 and 65535."
        if (port < 1 || port > 65535) return "The $label port must be between 1 and 65535."
        return null
    }

    /** Why the form cannot be sent, or null. [imapPassword] and [smtpPassword] are only looked at (blank or not), never kept. */
    fun problem(d: MailboxDraft, options: ConnectOptions, imapPassword: String, smtpPassword: String): String? {
        val name = d.name.trim()
        if (name.isEmpty()) return "Give the mailbox a name."
        DisplayName.problem("Name", name)?.let { return it }
        d.senderName.trim().takeIf { it.isNotEmpty() }?.let { s -> if (s.codePointCount(0, s.length) > MAX_NAME) return "A sender name is at most $MAX_NAME characters."; DisplayName.problem("Sender name", s)?.let { p -> return p } }
        addressProblem(d.address, options.forwardingDomain)?.let { return it }
        when (d.receive) {
            Receive.Forwarding -> if (!options.forwarding) return "Receiving by forwarding is off on this server."
            Receive.Imap -> {
                if (!options.imap) return "Receiving over IMAP is off on this server. Forward the address to opendesk instead."
                endpointProblem("IMAP", d.imap)?.let { return it }
                if (imapPassword.isBlank()) return "Enter the IMAP password."
                if (imapPassword.length > MAX_PASSWORD) return "The IMAP password is too long."
            }
        }
        when (d.send) {
            Send.System -> if (!options.systemSend) return "Sending through opendesk is off on this server."
            Send.Smtp -> {
                endpointProblem("SMTP", d.smtp)?.let { return it }
                val own = !(d.receive == Receive.Imap && d.samePassword)
                val pw = if (own) smtpPassword else imapPassword
                if (pw.isBlank()) return "Enter the SMTP password."
                if (pw.length > MAX_PASSWORD) return "The SMTP password is too long."
            }
        }
        return null
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.endpoint(prefix: String, e: Endpoint, address: String) {
        put("${prefix}_host", e.host.trim().trimEnd('.').lowercase())
        put("${prefix}_port", e.port.trim().toInt())
        put("${prefix}_tls", e.security)
        put("${prefix}_username", e.username.trim().ifEmpty { address })
    }

    /** The create body: explicit kinds, servers, ports, security and sign-in names; the passwords only as far as the chosen kinds need them; `verify: true`. Call only after [problem] is null. */
    fun body(d: MailboxDraft, imapPassword: String, smtpPassword: String): JsonObject {
        val address = d.address.trim().lowercase()
        return buildJsonObject {
            put("name", d.name.trim()); put("email", address)
            d.senderName.trim().takeIf { it.isNotEmpty() }?.let { put("display_name", it) }
            put("inbound_kind", if (d.receive == Receive.Imap) "imap" else "forwarding")
            put("outbound_kind", if (d.send == Send.Smtp) "smtp" else "system")
            val config = buildJsonObject {
                if (d.receive == Receive.Imap) endpoint("imap", d.imap, address)
                if (d.send == Send.Smtp) endpoint("smtp", d.smtp, address)
            }
            if (config.isNotEmpty()) put("config", config)
            if (d.receive == Receive.Imap) put("password", imapPassword)
            if (d.send == Send.Smtp && !(d.receive == Receive.Imap && d.samePassword)) put("smtp_password", smtpPassword)
            d.teamId?.let { put("team_id", it) }
            d.brandId?.let { put("brand_id", it) }
            put("verify", true)
        }
    }
}
