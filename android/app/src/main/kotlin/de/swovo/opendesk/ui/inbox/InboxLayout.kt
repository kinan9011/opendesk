package de.swovo.opendesk.ui.inbox

import androidx.window.core.layout.WindowSizeClass

/** How the inbox lays out its panes, from the window's width class (the shell's breakpoints). */
enum class InboxLayout {
    /** A phone: the list, then the ticket in its place; Back returns to the list. */
    Compact,
    /** A small tablet or an unfolded phone: the list beside the ticket; details are a page. */
    Medium,
    /** A large tablet: the list beside the ticket, and the ticket's details beside the thread when it has room. */
    Expanded,
}

fun inboxLayoutFor(size: WindowSizeClass): InboxLayout = when {
    size.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> InboxLayout.Expanded
    size.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> InboxLayout.Medium
    else -> InboxLayout.Compact
}

/** The ticket's own container needs this much width (dp) before its details sit beside the thread. */
const val SUPPORTING_PANE_MIN_DP = 640f

/** The details pane's width and the list pane's width, in dp, per layout. */
fun listPaneDp(layout: InboxLayout): Float = if (layout == InboxLayout.Expanded) 360f else 320f
const val DETAILS_PANE_DP = 320f

/** Whether the details show beside the thread: only on an expanded window whose ticket container is wide enough, and not switched off. */
fun supportingPaneVisible(layout: InboxLayout, containerWidthDp: Float, switchedOff: Boolean): Boolean =
    layout == InboxLayout.Expanded && containerWidthDp >= SUPPORTING_PANE_MIN_DP && !switchedOff
