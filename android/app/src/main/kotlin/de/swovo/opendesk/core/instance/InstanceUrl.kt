package de.swovo.opendesk.core.instance

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

enum class InstanceUrlError { Empty, Invalid, Insecure, Userinfo, PrivateHost }

sealed interface InstanceUrlResult {
    data class Ok(val origin: HttpUrl) : InstanceUrlResult
    data class Rejected(val reason: InstanceUrlError) : InstanceUrlResult
}

/**
 * Turns what someone typed, and what a server's config says, into an address the app may talk
 * to: https only, no user information, no private, loopback or link-local host. A debug build
 * (`allowDevHosts`) may also use plain http to `localhost` and the emulator's host alias.
 */
object InstanceUrl {
    private val CLOUD_ALIASES = setOf("opendesk.sh", "www.opendesk.sh", "app.opendesk.sh")
    private val DEV_HOSTS = setOf("localhost", "10.0.2.2")
    private val NUMERIC_LABEL = Regex("^(0x[0-9a-f]*|[0-9]+)$", RegexOption.IGNORE_CASE)

    fun isDevHost(host: String): Boolean = host in DEV_HOSTS

    /** `opendesk.sh`, `help.acme.com`, `https://desk.acme.com/inbox` become an origin. */
    fun normalize(raw: String, allowDevHosts: Boolean = false): InstanceUrlResult {
        val text = raw.trim()
        if (text.isEmpty()) return reject(InstanceUrlError.Empty)
        val lowered = text.lowercase()
        val hasScheme = lowered.contains("://")
        if (hasScheme && !lowered.startsWith("https://") && !lowered.startsWith("http://")) return reject(InstanceUrlError.Invalid)
        val withScheme = if (hasScheme) text else "https://$text"
        // The authority is what sits between the scheme and the first path, query or fragment mark.
        val authority = withScheme.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.contains('@')) return reject(InstanceUrlError.Userinfo)
        val url = withScheme.toHttpUrlOrNull() ?: return reject(InstanceUrlError.Invalid)
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return reject(InstanceUrlError.Userinfo)
        val host = url.host.trimEnd('.').lowercase()
        if (host.isEmpty()) return reject(InstanceUrlError.Invalid)
        if (host in CLOUD_ALIASES) return InstanceUrlResult.Ok(Instance.CLOUD_APP_ORIGIN)

        val dev = allowDevHosts && isDevHost(host)
        if (!url.isHttps && !dev) return reject(InstanceUrlError.Insecure)
        if (!dev) {
            if (!host.contains('.') && !host.contains(':') && classify(host) == HostKind.Public) return reject(InstanceUrlError.Invalid)
            when (classify(host)) {
                HostKind.Malformed -> return reject(InstanceUrlError.Invalid)
                HostKind.NonPublic -> return reject(InstanceUrlError.PrivateHost)
                HostKind.Public -> Unit
            }
        }
        val origin = url.newBuilder().host(host).encodedPath("/").query(null).fragment(null).build()
        return InstanceUrlResult.Ok(origin)
    }

    /** The API address a server's `config.json` names, checked as strictly as a typed one; a relative value resolves on [origin]. */
    fun validatedApi(value: String, origin: HttpUrl, allowDevHosts: Boolean): HttpUrl? {
        val resolved = origin.resolve(value.trim()) ?: return null
        if (normalize(resolved.toString(), allowDevHosts) !is InstanceUrlResult.Ok) return null
        return resolved.newBuilder().query(null).fragment(null).build()
    }

    /** `wss://…` (or a path on the origin); `ws://` only for a debug build's dev hosts. */
    fun validatedGateway(value: String, origin: HttpUrl, allowDevHosts: Boolean): String? {
        val text = value.trim()
        if (text.isEmpty()) return null
        val httpForm = when {
            text.startsWith("wss://", ignoreCase = true) -> "https://" + text.substring(6)
            text.startsWith("ws://", ignoreCase = true) -> "http://" + text.substring(5)
            text.contains("://") -> return null
            else -> origin.resolve(text)?.toString() ?: return null
        }
        if (normalize(httpForm, allowDevHosts) !is InstanceUrlResult.Ok) return null
        val url = httpForm.toHttpUrlOrNull() ?: return null
        return (if (url.isHttps) "wss" else "ws") + "://" + url.toString().substringAfter("://")
    }

    /** `wss://` always; `ws://` only for a debug build. The address itself is checked when it is read from a config. */
    fun isSecureGateway(gateway: String, allowDevHosts: Boolean): Boolean {
        val lowered = gateway.lowercase()
        return lowered.startsWith("wss://") || (allowDevHosts && lowered.startsWith("ws://"))
    }

    private enum class HostKind { Public, NonPublic, Malformed }

    /** Loopback, private, link-local, unspecified, `.local` and `.localhost` hosts, in every notation a URL parser accepts. */
    fun isNonPublicHost(host: String): Boolean = classify(host.trimEnd('.').lowercase()) != HostKind.Public

    private fun classify(host: String): HostKind {
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return HostKind.NonPublic
        if (host.contains(':')) return classifyAddress(host)
        val labels = host.split('.')
        if (NUMERIC_LABEL.matches(labels.last())) {
            val bytes = legacyIpv4(labels) ?: return HostKind.Malformed
            return classifyAddress(bytes.joinToString(".") { (it.toInt() and 0xff).toString() })
        }
        return HostKind.Public
    }

    /** WHATWG's IPv4 parser: up to four parts in decimal, octal (`0` prefix) or hex (`0x`), the last filling the rest. */
    private fun legacyIpv4(labels: List<String>): ByteArray? {
        if (labels.size > 4 || labels.any { it.isEmpty() }) return null
        val numbers = labels.map { part ->
            val (digits, radix) = when {
                part.startsWith("0x", true) -> part.substring(2).ifEmpty { "0" } to 16
                part.length > 1 && part.startsWith("0") -> part.substring(1) to 8
                else -> part to 10
            }
            digits.toLongOrNull(radix) ?: return null
        }
        if (numbers.dropLast(1).any { it > 255 }) return null
        val last = numbers.last()
        if (last >= 1L shl (8 * (5 - numbers.size))) return null
        var value = last
        numbers.dropLast(1).forEachIndexed { i, n -> value += n shl (8 * (3 - i)) }
        return byteArrayOf((value shr 24).toByte(), (value shr 16).toByte(), (value shr 8).toByte(), value.toByte())
    }

    private fun classifyAddress(literal: String): HostKind {
        // Only ever a numeric literal here, so nothing is looked up.
        val address = try {
            InetAddress.getByName(literal.trim('[', ']'))
        } catch (_: Exception) {
            return HostKind.Malformed
        }
        return when (address) {
            is Inet4Address -> if (privateV4(address.address)) HostKind.NonPublic else HostKind.Public
            is Inet6Address -> {
                val b = address.address
                val ula = (b[0].toInt() and 0xfe) == 0xfc
                if (address.isLoopbackAddress || address.isAnyLocalAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress || ula) HostKind.NonPublic else HostKind.Public
            }
            else -> HostKind.Malformed
        }
    }

    private fun privateV4(b: ByteArray): Boolean {
        val a = b[0].toInt() and 0xff
        val c = b[1].toInt() and 0xff
        return a == 0 || a == 10 || a == 127 || (a == 169 && c == 254) || (a == 172 && c in 16..31) ||
            (a == 192 && c == 168) || (a == 100 && c in 64..127) || a >= 224
    }

    private fun reject(reason: InstanceUrlError) = InstanceUrlResult.Rejected(reason)
}
