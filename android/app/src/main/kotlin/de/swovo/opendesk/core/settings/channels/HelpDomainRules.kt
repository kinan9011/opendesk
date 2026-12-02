package de.swovo.opendesk.core.settings.channels

import de.swovo.opendesk.core.settings.PlainText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** One DNS record a custom domain needs (`brands/domain.go` `HelpDomainRecord`): what to add at the DNS provider, and whether the server found it at its last check. */
data class DnsRecord(val type: String, val name: String, val value: String, val found: Boolean)

/** A brand's custom help center address as the brand record carries it (`help_center.domain`, `HelpDomain` in `brands/domain.go`). */
data class HelpDomainView(val hostname: String, val status: String, val problem: String, val records: List<DnsRecord>)

/**
 * The shape of a custom domain and the words for its state (`internal/helpdesk/helpdomains/hostname.go` 29-61, `brands/domain.go`). **The client mirrors the SHAPE only**: lowercase, a URL's host taken, no port, ASCII
 * (IDNA), at most 253 characters, labels of letters, digits and hyphens with a letter-led last label. The public-suffix rule (a subdomain of a registrable domain) and the instance's own hosts need the suffix list and
 * the instance's configuration and stay the server's: its `422 hostname_invalid` and `409 domain_taken` are mapped by code. **A state is the server's word**: "Active" is said only for `status == "active"`.
 */
object HelpDomainRules {
    const val MAX_TYPED = 300
    const val MAX_HOST = 253
    private val labels = Regex("^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]([a-z0-9-]{0,61}[a-z0-9])?$")

    /** A name with non-ASCII letters (the server maps it to its ASCII form, UTS46 non-transitional: a sharp s stays one): its labels are checked for shape only, never converted here. */
    private val unicodeLabels = Regex("^([\\p{L}\\p{N}]([\\p{L}\\p{N}-]{0,61}[\\p{L}\\p{N}])?\\.)+\\p{L}([\\p{L}\\p{N}-]{0,61}[\\p{L}\\p{N}])?$")

    /**
     * The hostname a typed address means (lowercase, a URL's host taken, one trailing dot cut), or null when it cannot be one. **It is never converted to another name**: `java.net.IDN` is IDNA2003
     * (a sharp s becomes "ss", another domain), the server's `idna.Lookup` is not, so a name with non-ASCII letters is checked for shape and sent as typed, and the server decides.
     */
    fun clean(raw: String): String? {
        var s = raw.trim().lowercase()
        if (s.isEmpty() || s.length > MAX_TYPED) return null
        if ("://" in s) {
            s = s.substringAfter("://").let { rest -> rest.indexOfAny(charArrayOf('/', '?', '#')).let { i -> if (i >= 0) rest.substring(0, i) else rest } }
            s = s.substringAfterLast('@')
        } else {
            s = s.indexOfAny(charArrayOf('/', '?', '#')).let { i -> if (i >= 0) s.substring(0, i) else s }
        }
        if (s.endsWith('.')) s = s.dropLast(1)
        if (s.isEmpty() || ':' in s || s.any { it.isWhitespace() || it.isISOControl() }) return null
        if (s.length > MAX_HOST) return null
        return s.takeIf { if (s.all { c -> c.code < 128 }) labels.matches(s) else unicodeLabels.matches(s) }
    }

    /** Why a typed address cannot be sent (the server's own lines), or null. */
    fun problem(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty()) return "Enter a hostname such as help.example.com."
        if (s.length > MAX_TYPED) return "Enter a hostname such as help.example.com."
        // Like Go's `url.Parse`: userinfo is taken off before a port is looked for.
        val hostPart = (if ("://" in s) s.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@') else s.substringBefore('/').substringBefore('?').substringBefore('#')).trimEnd('.')
        if (':' in hostPart) return "Enter the hostname without a port."
        return if (clean(raw) == null) "Enter a hostname such as help.example.com." else null
    }

    private fun str(o: JsonObject, key: String) = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

    /** The domain of a brand record, or null when it has none. Texts are bounded plain text; nothing here is ever fetched or opened. */
    fun view(brand: JsonObject): HelpDomainView? {
        val d = ((brand["help_center"] as? JsonObject)?.get("domain") as? JsonObject) ?: return null
        val host = str(d, "hostname").takeIf { it.isNotEmpty() && it.length <= MAX_HOST } ?: return null
        val records = (d["records"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(10).map { r ->
            DnsRecord(PlainText.clean(str(r, "type"), 10), PlainText.clean(str(r, "name"), 260), PlainText.clean(str(r, "value"), 300), (r["ok"] as? JsonPrimitive)?.booleanOrNull == true)
        }
        return HelpDomainView(host, str(d, "status"), str(d, "problem"), records)
    }

    fun active(d: HelpDomainView) = d.status == "active"

    fun problemLine(code: String): String? = when (code) {
        "txt_missing" -> "The verification record (TXT) was not found yet."
        "cname_missing" -> "The address record (CNAME) was not found yet."
        "domain_taken" -> "Another help center already uses this address."
        "certificate_pending" -> "The certificate is being issued. This can take a few minutes."
        "certificate_failed" -> "The certificate could not be issued. Check the records, then check again."
        "provider_error" -> "The certificate provider did not answer. It is tried again."
        else -> null
    }

    /** The status in the app's words. Only `status == "active"` says it works: the records' own marks and every other field are never read as "verified". */
    fun statusTitle(d: HelpDomainView): String = when (d.status) { "active" -> "Active"; "failed" -> "Not working"; else -> "Waiting for the DNS records" }

    fun statusLine(d: HelpDomainView): String = when (d.status) {
        "active" -> "Your help center is served at ${PlainText.clean(d.hostname, 80)}."
        else -> problemLine(d.problem) ?: if (d.status == "failed") "The address could not be set up. Check the records, then check again." else "Add the records below at your DNS provider, then check again."
    }
}
