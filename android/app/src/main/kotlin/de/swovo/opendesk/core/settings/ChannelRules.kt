package de.swovo.opendesk.core.settings

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.Normalizer

/**
 * The server's rule for a name a person chooses (`internal/displayname`, kind Workspace: at most 64 characters, a letter or a number, no markup, no link):
 * normalised first (NFC, spaces collapsed), then checked in the server's order (empty, too long, characters, link, letter), so a name the server would
 * refuse never leaves the app. Lengths count code points, as Go's `utf8.RuneCountInString` does.
 */
object DisplayName {
    const val MAX = 64
    private const val MAX_COMBINING_RUN = 3
    private val scheme = Regex("""(?i)(?:^|[^\p{L}\p{N}])(?:https?|ftps?|mailto|tel|sms|callto|skype|javascript|data|file|news|irc|xmpp|ssh|git|ws|wss):\S""")
    private val domain = Regex("""[\p{L}\p{N}-]\.(?:[\p{L}]{2,}|xn--)""")
    private val ipv4 = Regex("""\d{1,3}(?:\.\d{1,3}){3}""")

    /** The stored form of a name: trimmed, NFC, every run of spaces one ASCII space. */
    fun normalize(raw: String): String {
        val s = Normalizer.normalize(raw.trim { it.isWhitespace() || it == ' ' }, Normalizer.Form.NFC)
        val out = StringBuilder(s.length)
        var space = false
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.getType(cp) == Character.SPACE_SEPARATOR.toInt() || cp == ' '.code) { space = true; continue }
            if (space && out.isNotEmpty()) out.append(' ')
            space = false
            out.appendCodePoint(cp)
        }
        return out.toString()
    }

    /** A line for a person (the server's own words, with [label]), or null when the name passes. An empty name passes when [optional]. */
    fun problem(label: String, raw: String, optional: Boolean = false): String? {
        val s = normalize(raw)
        if (s.isEmpty()) return if (optional) null else "$label is required."
        if (s.codePointCount(0, s.length) > MAX) return "$label must be $MAX characters or less."
        if (!clean(s)) return "$label contains characters that are not allowed."
        if (looksLikeLink(s)) return "$label cannot contain a link, web address or email address."
        if (!hasLetterOrNumber(s)) return "$label must contain a letter or a number."
        return null
    }

    private fun clean(s: String): Boolean {
        var combining = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp)
            if (cp == 0xFFFD || type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt() || type == Character.PRIVATE_USE.toInt() ||
                type == Character.SURROGATE.toInt() || type == Character.LINE_SEPARATOR.toInt() || type == Character.PARAGRAPH_SEPARATOR.toInt() ||
                cp == '<'.code || cp == '>'.code || cp == '`'.code || cp == '\\'.code
            ) return false
            if (type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt()) { if (++combining > MAX_COMBINING_RUN) return false } else combining = 0
        }
        return true
    }

    private fun looksLikeLink(s: String): Boolean {
        val f = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase().replace('。', '.').replace('｡', '.')
        return "@" in f || "//" in f || "www." in f || scheme.containsMatchIn(f) || domain.containsMatchIn(f) || ipv4.containsMatchIn(f)
    }

    private fun hasLetterOrNumber(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.isLetter(cp) || Character.isDigit(cp)) return true
        }
        return false
    }
}

/** The rule for a From-name format (`internal/fromname.Clean`): at most 80 characters, no `<` or `>`, no control character, only the variables of its kind. Empty is the reset. */
object FromName {
    const val MAX = 80
    val HELPDESK = listOf("agent", "agent_first", "team", "brand", "mailbox")
    val COLLAB = listOf("agent", "agent_first", "mailbox", "workspace")
    private val variable = Regex("""\{([a-z_]+)\}""")

    fun problem(field: String, raw: String, vars: List<String>): String? {
        val s = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (s.isEmpty()) return null
        if (s.codePointCount(0, s.length) > MAX) return "$field must be $MAX characters or less"
        if ('<' in s || '>' in s || s.any { Character.isISOControl(it) }) return "$field cannot contain < or > characters"
        val rest = variable.replace(s) { if (it.groupValues[1] in vars) "" else it.value }
        if ('{' in rest || '}' in rest) return "$field takes only the variables ${list(vars)}"
        return null
    }

    private fun list(vars: List<String>): String {
        val named = vars.map { "{$it}" }
        return if (named.size < 2) named.joinToString("") else named.dropLast(1).joinToString(", ") + " and " + named.last()
    }
}

/** One credential a provider asks for, as the server describes it (a phone provider or a support channel): never named in the app. */
data class CredentialSpec(val name: String, val label: String, val secret: Boolean, val generated: Boolean = false, val discovered: Boolean = false)

/**
 * The typed credentials of a connection. The values live in the screen's memory only; [consume] hands them over as the request's `credentials` object and
 * blanks the form first, so nothing typed outlives the call (a refusal is a new typing). The checks are the server's:
 * [Mode.EveryField] is a phone provider (`phone.cleanCredentials`: every field, trimmed, at most 500 BYTES), [Mode.Rotate] a support channel
 * (`supportchannels.cleanCredentials` after `keepSetup`: every field but the ones opendesk generated or the admin picked, which the server keeps). A line never repeats a value.
 */
class CredentialForm(val specs: List<CredentialSpec>, private val mode: Mode) {
    enum class Mode { EveryField, Rotate }

    private fun needed(spec: CredentialSpec) = mode == Mode.EveryField || !(spec.generated || spec.discovered)

    fun problem(values: Map<String, String>): String? {
        for (spec in specs) {
            val v = values[spec.name].orEmpty().trim()
            if (v.isEmpty()) { if (needed(spec)) return "Fill in ${spec.label}." else continue }
            if (mode == Mode.EveryField && v.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return "${spec.label} is too long."
        }
        return null
    }

    /** The `credentials` body of the described fields that were filled, trimmed; [values] are blanked. */
    fun consume(values: MutableMap<String, String>): JsonObject {
        val body = LinkedHashMap<String, JsonPrimitive>()
        for (spec in specs) {
            val v = values[spec.name].orEmpty().trim()
            if (v.isNotEmpty()) body[spec.name] = JsonPrimitive(v)
        }
        for (key in values.keys.toList()) values[key] = ""
        return JsonObject(body)
    }

    companion object { const val MAX_BYTES = 500 }
}

/** A hex SHA-256: what a credential-bearing request is keyed by, so a retry key never holds the credential itself. */
object Digest {
    fun sha256(text: String): String = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
