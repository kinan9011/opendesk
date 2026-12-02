package de.swovo.opendesk.ui.demo

import de.swovo.opendesk.ui.shell.Section

/** Where the demo is offered: the first-run sign-in of a phone with no account, never over a signed-in app, an add-account sign-in or inside a demo. */
object DemoEntry {
    fun offered(accountCount: Int, adding: Boolean, inDemo: Boolean): Boolean = accountCount == 0 && !adding && !inDemo
}

/** The signed-out screen of the window: the sign-in, with the way into the demo only where [DemoEntry.offered] says so (the rule is applied here, once, for the activity and for its test). */
@androidx.compose.runtime.Composable
fun SignedOutContent(accounts: Int, inDemo: Boolean, enter: () -> Unit, signIn: @androidx.compose.runtime.Composable (onTryDemo: (() -> Unit)?) -> Unit) =
    signIn(if (DemoEntry.offered(accounts, adding = false, inDemo = inDemo)) enter else null)

/**
 * What the demo shows. A section is listed in [complete] only when its real screen runs over the demo's strict backend with
 * no unserved route, no error and no endless spinner (`DemoCoverageTest`); every other section is hidden in the demo, so no
 * entry leads to a dead screen. A step of the demo adds its sections here when its walk test is green.
 */
object DemoSections {
    val complete: Set<Section> = setOf(Section.Inbox, Section.Notifications, Section.Contacts, Section.KnowledgeBase, Section.Wiki, Section.Reports, Section.Settings)
    /** More is the phone's own tab (it lists whichever of the others a window shows), so it is neither complete nor hidden. */
    val hidden: Set<Section> = Section.entries.filter { !it.phoneOnly }.toSet() - complete
}
