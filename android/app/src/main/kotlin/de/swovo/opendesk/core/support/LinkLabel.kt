package de.swovo.opendesk.core.support

import de.swovo.opendesk.ui.ticket.email.LinkAction

/** A link whose own text reads as the address of another site is shown with its real host before it opens. */
object LinkLabel {
    private val reads = Regex("""^(?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,}(?:[/:?#].*)?$""")

    fun realHostIfMisleading(label: String, action: LinkAction): String? {
        val url = (action as? LinkAction.Tab)?.url ?: return null
        val trimmed = label.trim()
        // A scheme in the label is only a scheme: what follows it is the site the text claims.
        val text = if ("://" in trimmed) { if (trimmed.substringBefore("://").lowercase() !in setOf("http", "https")) return null; trimmed.substringAfter("://") } else trimmed
        if (!reads.matches(text)) return null
        val shown = text.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':').lowercase().removePrefix("www.")
        return if (shown == url.host.lowercase().removePrefix("www.")) null else url.host
    }

    /** A tap: asks first (with the real host) when the label misleads, opens at once otherwise. */
    fun tap(label: String, action: LinkAction, ask: (LinkAction, String) -> Unit, open: (LinkAction) -> Unit) {
        val host = realHostIfMisleading(label, action)
        if (host != null) ask(action, host) else open(action)
    }
}
