package de.swovo.opendesk.ui.ticket.email

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLDecoder

sealed interface LinkAction {
    /** An https page, opened in a Custom Tab. */
    data class Tab(val url: HttpUrl) : LinkAction
    /** A mail address, handed to the system mail composer as `mailto:<address>` and nothing more. */
    data class Mail(val address: String) : LinkAction
    /** A phone number, handed to the dialer. */
    data class Dial(val number: String) : LinkAction
    data object Refuse : LinkAction
}

/**
 * What a tapped link may do. Nothing loads inside the message view; of every scheme only https,
 * mailto and tel go on, rebuilt from what was validated, so no extra, query or fragment of the
 * original reaches an intent. `http`, `javascript`, `intent`, `file`, `content`, `data`, `blob`,
 * `market`, `android-app`, `sms` and anything unparsable are refused.
 */
object LinkPolicy {
    /** A plain address only: nothing that a mail app reads as a header, a parameter, a fragment or an encoding. */
    private val address = Regex("""^[A-Za-z0-9._+\-]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9.\-]{0,251}[A-Za-z0-9])?\.[A-Za-z]{2,63}$""")

    fun decide(raw: String): LinkAction {
        val link = raw.trim()
        if (link.isEmpty() || link.any { it.isISOControl() }) return LinkAction.Refuse
        return when (link.substringBefore(':', "").lowercase()) {
            "https" -> {
                val url = link.toHttpUrlOrNull() ?: return LinkAction.Refuse
                if (url.username.isNotEmpty() || url.password.isNotEmpty() || !url.isHttps) LinkAction.Refuse else LinkAction.Tab(url)
            }
            "mailto" -> {
                val encoded = link.substring(link.indexOf(':') + 1).substringBefore('?')
                val who = decode(encoded)
                // Judged after decoding, and a second layer of encoding (a `%` left over) is refused, so `%3F` or `%253F` never becomes a `?`.
                if ('%' !in who && address.matches(who) && who.length <= 254) LinkAction.Mail(who) else LinkAction.Refuse
            }
            "tel" -> {
                val number = decode(link.substring(link.indexOf(':') + 1).substringBefore(';')).filter { it.isDigit() || it == '+' }
                if (number.count { it.isDigit() } in 3..20 && (number.indexOf('+') <= 0)) LinkAction.Dial(number) else LinkAction.Refuse
            }
            else -> LinkAction.Refuse
        }
    }

    private fun decode(part: String) = try { URLDecoder.decode(part.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { part }
}
