package de.swovo.opendesk.core.settings

/**
 * What the app asks before something that cannot be undone: a title, **what will be removed** (named, with counts where the app knows them),
 * the confirm button's words, and, for the heaviest ones, a text the person types to prove they mean it (the workspace's name).
 */
class ConfirmPlan(val title: String, val willRemove: List<String>, val confirmLabel: String, val typed: String? = null, val typedLabel: String = "Type it to confirm") {
    /** The typed text matches (trimmed, exactly); with nothing to type it is always true. */
    fun typedOk(input: String): Boolean = typed == null || input.trim() == typed
}
