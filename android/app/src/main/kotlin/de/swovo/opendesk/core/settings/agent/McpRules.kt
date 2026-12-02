package de.swovo.opendesk.core.settings.agent

import de.swovo.opendesk.core.settings.DisplayName

/**
 * The shape the server checks before it connects to an address a person typed (a tool server): `internal/netsafe` `Guard.ValidateURL` (netsafe.go 140-173), `CheckHost` (113),
 * `IsPublicIP` (67), `blockedPrefixes` (20) and `blockedHostnames` (61), and `internal/ai/mcp/handlers.go` validName (52), validHeaderName (66), validSecretValue (74).
 * The app checks the shape and the literal addresses; the server's own look-up of a name is the decider, and a development instance's http loopback is refused here too (D6).
 * A host whose every label is a number (what `inet_aton` reads: one to four labels, decimal, octal or `0x` hex) is an address spelling and is refused unless it is a plain public dotted address; a host with any label that is not a number is a name and is the server's to resolve and check.
 */
object McpRules {
    const val URL_MAX_BYTES = 2000
    const val TOKEN_MAX = 4096
    const val HEADER_NAME_MAX = 100
    const val NAME_MAX = 60
    private const val BAD_URL = "Enter a full address starting with https://."
    private const val NOT_PUBLIC = "The address must point to a public internet address."

    private val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val blockedHostnames = setOf("localhost", "metadata.google.internal", "metadata.goog", "metadata.amazonaws.com", "instance-data", "instance-data.ec2.internal")

    private class Prefix(val bytes: ByteArray, val bits: Int) {
        fun contains(ip: ByteArray): Boolean {
            if (ip.size != bytes.size) return false
            var left = bits
            var i = 0
            while (left > 0) {
                val take = minOf(left, 8)
                val mask = (0xFF shl (8 - take)) and 0xFF
                if ((ip[i].toInt() and mask) != (bytes[i].toInt() and mask)) return false
                left -= take
                i++
            }
            return true
        }
    }

    /** `blockedPrefixes` of netsafe.go, in its order, but for `::ffff:0:0/96`: an IPv4-mapped address is read as the IPv4 address it holds, as the server does after `Unmap`. */
    private val blocked: List<Prefix> = listOf(
        "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12", "192.0.0.0/24", "192.0.2.0/24", "192.88.99.0/24", "192.168.0.0/16",
        "198.18.0.0/15", "198.51.100.0/24", "203.0.113.0/24", "224.0.0.0/4", "240.0.0.0/4", "::/128", "::1/128", "64:ff9b::/96", "64:ff9b:1::/48", "100::/64",
        "2001::/32", "2001:10::/28", "2001:20::/28", "2001:db8::/32", "2002::/16", "fc00::/7", "fe80::/10", "fec0::/10", "ff00::/8", "fd00:ec2::254/128", "169.254.169.254/32",
    ).map { text ->
        val (address, bits) = text.split('/')
        Prefix(literalAddress(address) ?: error("not an address: $address"), bits.toInt())
    }


    /**
     * The bytes of an IP address written out in full, or null: dotted IPv4, or IPv6 with colons (with a `::` once, and an IPv4 tail). Only the text is read, a name is never looked up (the platform's own parser
     * falls back to a DNS query for text that is not a literal). An IPv4-mapped address (`::ffff:a.b.c.d`) is the four bytes it holds, as the server reads it after `Unmap`.
     */
    internal fun literalAddress(text: String): ByteArray? {
        if (':' !in text) {
            val m = ipv4.matchEntire(text) ?: return null
            val parts = m.groupValues.drop(1)
            if (parts.any { (it.length > 1 && it.startsWith('0')) || it.toInt() > 255 }) return null
            return ByteArray(4) { parts[it].toInt().toByte() }
        }
        if (text.length > 45) return null
        var s = text
        var v4: ByteArray? = null
        if ('.' in s) {
            val cut = s.lastIndexOf(':') + 1
            v4 = literalAddress(s.substring(cut))?.takeIf { it.size == 4 } ?: return null
            s = s.substring(0, cut) + "0:0"
        }
        fun groups(part: String): List<Int>? {
            if (part.isEmpty()) return emptyList()
            return part.split(':').map { g -> if (g.isEmpty() || g.length > 4 || g.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null else g.toInt(16) }
        }
        val dbl = s.indexOf("::")
        if (dbl != s.lastIndexOf("::")) return null
        val all: List<Int> = if (dbl >= 0) {
            val head = groups(s.substring(0, dbl)) ?: return null
            val tail = groups(s.substring(dbl + 2)) ?: return null
            if (head.size + tail.size > 7) return null
            head + List(8 - head.size - tail.size) { 0 } + tail
        } else (groups(s) ?: return null).also { if (it.size != 8) return null }
        val bytes = ByteArray(16)
        for ((i, g) in all.withIndex()) { bytes[2 * i] = (g shr 8).toByte(); bytes[2 * i + 1] = g.toByte() }
        if (v4 != null) v4.copyInto(bytes, 12)
        return if ((0..9).all { bytes[it].toInt() == 0 } && bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()) bytes.copyOfRange(12, 16) else bytes
    }

    private val numeric = Regex("""^[0-9.]+$""")
    private val numberLabel = Regex("""^(0x[0-9a-f]*|[0-9]+)$""")
    private val ipv6Chars = Regex("""^[0-9A-Fa-f:.]+$""")

    /** A line for a person, or null when the shape passes. */
    fun urlProblem(raw: String): String? {
        val text = AgentRules.trim(raw)
        if (text.toByteArray(Charsets.UTF_8).size > URL_MAX_BYTES) return "The address is too long."
        if (text.any { it < ' ' || it == '\u007F' }) return BAD_URL
        if (!text.startsWith("https://", ignoreCase = true)) return if (text.contains("://") || text.startsWith("http", ignoreCase = true)) "The address must use https://." else BAD_URL
        val rest = text.substring(8)
        val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }
        if (authority.isEmpty() || authority.any { it.isWhitespace() }) return BAD_URL
        if ('@' in authority) return "The address can't contain a username or password."
        val host: String
        if (authority.startsWith('[')) {
            val close = authority.indexOf(']')
            if (close < 0) return BAD_URL
            host = authority.substring(1, close)
            val tail = authority.substring(close + 1)
            if (tail.isNotEmpty() && !(tail.startsWith(":") && tail.drop(1).all { it in '0'..'9' })) return BAD_URL
        } else {
            val colon = authority.lastIndexOf(':')
            if (colon >= 0) {
                if (!authority.substring(colon + 1).all { it in '0'..'9' }) return BAD_URL
                host = authority.substring(0, colon)
            } else host = authority
            if (':' in host) return BAD_URL
        }
        val h = host.lowercase().trim('[', ']', '.')
        if (h.isEmpty() || '%' in h) return BAD_URL
        // A host whose every label is a number (one to four labels, each decimal, octal or `0x` hex) is an address in the spelling `inet_aton` reads, and is never a public one. A host with any label that
        // is not a number is a name: the server checks the address it resolves to, so `mcp.0x.org` and `0x0.st` pass.
        val labels = h.split('.')
        if (labels.size in 1..4 && labels.all { numberLabel.matches(it) } && labels.any { it.length >= 2 && (it[1] == 'x') }) return NOT_PUBLIC
        if (h in blockedHostnames || h.endsWith(".localhost") || h.endsWith(".internal")) return NOT_PUBLIC
        if (':' in h) {
            if (!ipv6Chars.matches(h)) return BAD_URL
            val ip = literalAddress(h) ?: return BAD_URL
            return if (isPublic(ip)) null else NOT_PUBLIC
        }
        if (numeric.matches(h)) {
            val m = ipv4.matchEntire(h) ?: return NOT_PUBLIC
            val parts = m.groupValues.drop(1)
            if (parts.any { (it.length > 1 && it.startsWith('0')) || it.toInt() > 255 }) return NOT_PUBLIC
            return if (isPublic(ByteArray(4) { parts[it].toInt().toByte() })) null else NOT_PUBLIC
        }
        return null
    }

    /** A website to read (`siteURL` knowledge/api.go 312): an address without a scheme gets `https://`, then the same shape and the same public-address check as a tool server's. */
    fun siteUrlProblem(raw: String): String? {
        val text = AgentRules.trim(raw)
        return urlProblem(if (text.contains("://")) text else "https://$text")
    }

    private fun isPublic(ip: ByteArray) = blocked.none { it.contains(ip) }

    /** A tool server's name: a workspace name of at most 60 characters (`validName`). */
    fun nameProblem(raw: String): String? {
        val text = DisplayName.normalize(raw)
        return DisplayName.problem("The name", raw) ?: if (text.codePointCount(0, text.length) > NAME_MAX) "Keep the name to $NAME_MAX characters." else null
    }

    private val tokenChars = Regex("""^[!#$%&'*+\-.^_`|~0-9A-Za-z]+$""")
    private val refusedHeaders = setOf(
        "connection", "keep-alive", "proxy-authenticate", "proxy-authorization", "proxy-connection", "te", "trailer", "trailers", "transfer-encoding", "upgrade", "host", "cookie",
        "accept", "user-agent", "mcp-session-id", "mcp-protocol-version", "last-event-id",
    )

    /** A header name: an HTTP token of at most 100 characters, not hop-by-hop, `Host`, `Cookie`, `Accept`, `Content-*` or one the transport sets itself (`validHeaderName`). */
    fun headerNameProblem(raw: String): String? {
        val name = AgentRules.trim(raw) // the server trims it first (`applyAuth`)
        val l = name.lowercase()
        return if (name.isEmpty() || name.length > HEADER_NAME_MAX || !tokenChars.matches(name) || l in refusedHeaders || l.startsWith("content-")) {
            "Use a valid header name. Hop-by-hop, Host, Cookie and Content headers aren't allowed."
        } else null
    }

    /** A token or a header value (`validSecretValue`): no surrounding white space, no control character but a tab, at most 4,096 characters. */
    fun secretProblem(label: String, value: String): String? {
        if (value != AgentRules.trim(value) || value.any { (it < ' ' && it != '\t') || it == '\u007F' }) return "$label has characters that aren't allowed in a header."
        return if (value.codePointCount(0, value.length) > TOKEN_MAX) "$label is too long." else null
    }
}
