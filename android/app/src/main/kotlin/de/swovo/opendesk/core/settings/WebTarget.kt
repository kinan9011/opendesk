package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.ui.ticket.email.LinkPolicy

/**
 * A page of the instance's own web app, for what stays there (email design, import, provider setup, rich signatures, payments). The address is
 * built from the instance's app origin and a catalog path, never from text an answer carried, and is judged by [LinkPolicy] like every link.
 */
object WebTarget {
    private val SEGMENT = Regex("^[a-z0-9_-]{1,40}$")

    fun settings(instance: Instance, page: SettingsPage, id: String? = null): LinkAction = path(instance, "settings/${page.path}", id)

    /** A path of constants (`settings/profile`); anything else is refused. */
    fun path(instance: Instance, path: String, id: String? = null): LinkAction {
        val segments = path.split('/')
        if (segments.isEmpty() || segments.size > 4 || segments.any { !SEGMENT.matches(it) }) return LinkAction.Refuse
        if (id != null && !Ids.ok(id)) return LinkAction.Refuse
        val base = instance.appOrigin.toString().trimEnd('/')
        return LinkPolicy.decide(base + "/" + segments.joinToString("/") + (id?.let { "/$it" } ?: ""))
    }
}
