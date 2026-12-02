package de.swovo.opendesk.core.support

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A link in a stored body that stays in the app: an https link on the instance's own API or app origin whose path is one of the app's routes
 * for a page, an article, an entry, a contact or a company. The path is read by [DeepLink.parse] (every id has the plain id shape, dot
 * segments and anything else are not a link); the query and fragment of the original are never used. Everything else goes to the link policy.
 */
object InAppLinks {
    fun decide(raw: String, apiOrigin: HttpUrl, appOrigin: HttpUrl?): DeepLink? {
        val url = raw.trim().toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        if (!sameOrigin(url, apiOrigin) && (appOrigin == null || !sameOrigin(url, appOrigin))) return null
        val link = DeepLink.parse(url.encodedPath) ?: return null
        return when (link) {
            is DeepLink.Wiki, is DeepLink.Pages, is DeepLink.Article, is DeepLink.Changelog, DeepLink.Kb, DeepLink.Reports, is DeepLink.Contact, is DeepLink.Company -> link
            else -> null
        }
    }

    private fun sameOrigin(a: HttpUrl, b: HttpUrl) = a.scheme == b.scheme && a.host == b.host && a.port == b.port
}
