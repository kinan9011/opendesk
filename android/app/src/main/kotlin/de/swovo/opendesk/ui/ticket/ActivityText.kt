package de.swovo.opendesk.ui.ticket

import de.swovo.opendesk.core.model.Activity
import de.swovo.opendesk.core.model.get
import de.swovo.opendesk.core.model.string

/** One plain line for an entry in the ticket's history: who did what, from the activity's own type and data. */
fun activityText(a: Activity): String {
    val who = when {
        a.actor.type == "ai" -> "Ollie"
        a.actor.type == "system" -> "opendesk"
        else -> a.actor.user?.displayName ?: "Someone"
    }
    fun v(key: String) = a.data[key].string?.replace('_', ' ')
    return when (a.type) {
        "status_changed" -> "$who changed the status${v("from")?.let { " from $it" } ?: ""}${v("to")?.let { " to $it" } ?: ""}"
        "priority_changed" -> "$who changed the priority${v("to")?.let { " to $it" } ?: ""}"
        "severity_changed" -> "$who changed the severity${v("to")?.let { " to $it" } ?: ""}"
        "assigned", "assignee_changed" -> "$who changed the assignee"
        "team_changed" -> "$who changed the team"
        "tag_added" -> "$who added a label"
        "tag_removed" -> "$who removed a label"
        "merged" -> "$who merged tickets"
        "snoozed" -> "$who snoozed the ticket"
        "note_sent_as_reply" -> "$who sent a note as a reply"
        else -> "$who · ${a.type.replace('_', ' ')}"
    }
}
