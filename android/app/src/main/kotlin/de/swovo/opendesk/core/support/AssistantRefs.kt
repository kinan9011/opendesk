package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.AssistantRef
import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.ui.ticket.email.LinkPolicy

/** Where a reference in Ollie's answer goes. The label is only ever shown; an id is used only when it is a plain id. */
sealed interface RefTarget {
    data class Ticket(val id: String) : RefTarget
    data class Contact(val id: String) : RefTarget
    data class View(val id: String) : RefTarget
    /** A knowledge base article, by a plain id. */
    data class Article(val id: String) : RefTarget
    /** A wiki page, by a plain id (its area is found when it opens). */
    data class WikiPage(val id: String) : RefTarget
    /** An external link: judged by the link policy like every link the model writes. */
    data class Web(val action: LinkAction) : RefTarget
    data object None : RefTarget

    companion object {
        fun of(ref: AssistantRef): RefTarget = when (ref.kind) {
            "ticket" -> if (Ids.ok(ref.id)) Ticket(ref.id) else None
            "contact" -> if (Ids.ok(ref.id)) Contact(ref.id) else None
            "view" -> if (Ids.ok(ref.id)) View(ref.id) else None
            "article" -> if (Ids.ok(ref.id)) Article(ref.id) else None
            "wiki_page", "page", "wiki" -> if (Ids.ok(ref.id)) WikiPage(ref.id) else None
            "external" -> LinkPolicy.decide(ref.id).let { if (it == LinkAction.Refuse) None else Web(it) }
            else -> None
        }
    }
}
