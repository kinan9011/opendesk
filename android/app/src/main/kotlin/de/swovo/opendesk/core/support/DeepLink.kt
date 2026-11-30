package de.swovo.opendesk.core.support

import java.net.URI
import java.net.URLDecoder

/**
 * Where a link, a notification or a push takes the app. Paths follow the web routes
 * (`/inbox/<folder>/<ticket_id>`, `/views/<view>/<ticket_id>`, `/teams/<id>/<ticket_id>`); they
 * arrive as App Links on the instance's app origin, or as `opendesk://open?path=…`.
 */
sealed interface DeepLink {
    /** One ticket, with the list it was opened from (the path before the ticket id), if any. */
    data class Ticket(val id: String, val listPath: String?) : DeepLink
    /** A ticket list: `/inbox/<folder>`, `/views/<id>`, `/teams/<id>`, with the query of a mailbox filter. */
    data class Inbox(val path: String, val query: Map<String, String>) : DeepLink
    data object Notifications : DeepLink
    data class Contact(val id: String?) : DeepLink
    data class Company(val id: String?) : DeepLink
    data class Mail(val threadId: String?) : DeepLink
    data class Article(val id: String) : DeepLink
    data object Kb : DeepLink
    data class Changelog(val id: String?) : DeepLink
    data class Wiki(val id: String?, val place: String?) : DeepLink
    data class Pages(val id: String?, val place: String?) : DeepLink
    data object Reports : DeepLink
    /** A settings page by its catalog id (`me/profile`, `ws/members`), with the record it lists when the link names one. */
    data class Settings(val pageId: String, val recordId: String?) : DeepLink

    /** From a push or a link that names its server and workspace. */
    data class Target(val link: DeepLink, val server: String?, val workspaceId: String?)

    companion object {
        private val WIKI_PLACES = setOf("trash", "templates", "graph", "tags")

        /** Every id a link carries ends up in an API path: only the plain shape of an id (the push payload's) passes. */
        private val ID = Ids.REGEX
        private fun ok(vararg parts: String?) = parts.all { it == null || ID.matches(it) }

        /** An app path such as `/inbox/mine/<id>`, `/views/<view>/<id>`, `/contacts/<id>`, `/kb/articles/<id>`, `/wiki/<id>`, `/reports`. */
        fun parse(raw: String): DeepLink? {
            val path = raw.substringBefore('?')
            val query = parseQuery(raw.substringAfter('?', ""))
            val segments = path.split('/').map { decode(it) }.filter { it.isNotEmpty() }
            val head = segments.firstOrNull() ?: return null
            // Everything after the head names an id or a folder: any other shape (a dot segment, a slash, a space) is not a link.
            if (!ok(*segments.drop(1).toTypedArray())) return null
            if (query["mailbox"]?.let { ID.matches(it) } == false || query["space"]?.let { it.isNotEmpty() && !ID.matches(it) } == true) return null
            return when (head) {
                "inbox" -> {
                    val list = segments.take(2).joinToString("/", prefix = "/")
                    if (segments.size >= 3) Ticket(segments.last(), list) else Inbox(if (segments.size >= 2) list else "/inbox/mine", query)
                }
                "views", "teams" -> {
                    if (segments.size < 2) return null
                    val list = segments.take(2).joinToString("/", prefix = "/")
                    if (segments.size >= 3) Ticket(segments.last(), list) else Inbox(list, query)
                }
                "notifications" -> Notifications
                "contacts" -> Contact(segments.getOrNull(1))
                "companies" -> Company(segments.getOrNull(1))
                "mail" -> Mail(if (segments.size > 2) segments.last() else null)
                "kb" -> when {
                    segments.size >= 3 && segments[1] == "articles" -> Article(segments[2])
                    segments.size >= 2 && segments[1] == "changelog" -> Changelog(segments.getOrNull(2))
                    else -> Kb
                }
                "wiki", "pages" -> {
                    val second = segments.getOrNull(1)
                    val place = second?.takeIf { it in WIKI_PLACES } ?: query["space"]?.takeIf { it.isNotEmpty() && second == null }?.let { "space:$it" }
                    val id = second?.takeIf { it !in WIKI_PLACES }
                    if (head == "wiki") Wiki(id, place) else Pages(id, place)
                }
                "reports" -> Reports
                "settings" -> settings(segments)
                else -> null
            }
        }

        /**
         * A link the app may act on: `opendesk://open?path=&server=&workspace=` or an https link on
         * the app origin of one of [knownAppHosts] (the instances this phone has an account on or
         * is signing in to). Anything else (another scheme or host, user information, a port the
         * link was not issued with, the OAuth callback) is null.
         */
        fun parse(link: String, knownAppHosts: Set<String>): Target? {
            val uri = try {
                URI(link)
            } catch (_: Exception) {
                return null
            }
            if (uri.rawUserInfo != null) return null
            return when (uri.scheme?.lowercase()) {
                "opendesk" -> {
                    if (uri.host != "open" || uri.port != -1 || uri.rawFragment != null) return null
                    val query = parseQuery(uri.rawQuery)
                    val target = parse(query["path"] ?: return null) ?: return null
                    Target(target, query["server"], query["workspace"])
                }
                "https" -> {
                    val host = uri.host?.lowercase() ?: return null
                    if (host !in knownAppHosts || uri.rawFragment != null) return null
                    val target = parse(uri.rawPath.orEmpty() + (uri.rawQuery?.let { "?$it" } ?: "")) ?: return null
                    Target(target, null, null)
                }
                else -> null
            }
        }

        private val PERSONAL_SLUGS = setOf("profile", "security", "notifications", "saved-replies", "views", "shortcuts", "appearance")

        private fun settings(segments: List<String>): DeepLink? {
            val second = segments.getOrNull(1) ?: return Settings("me/account", null)
            if (segments.size == 2 && second in PERSONAL_SLUGS) return Settings("me/$second", null)
            val (page, id) = de.swovo.opendesk.core.settings.SettingsCatalog.parse(segments) ?: return null
            return Settings(page.id, id)
        }

        private fun decode(part: String) = try { URLDecoder.decode(part.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { part }

        private fun parseQuery(raw: String?): Map<String, String> {
            if (raw.isNullOrEmpty()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (pair in raw.split('&')) {
                val key = pair.substringBefore('=')
                if (key.isEmpty() || key in out) continue
                out[decode(key)] = decode(pair.substringAfter('=', ""))
            }
            return out
        }
    }
}
