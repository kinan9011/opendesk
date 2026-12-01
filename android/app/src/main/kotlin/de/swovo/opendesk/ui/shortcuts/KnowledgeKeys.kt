package de.swovo.opendesk.ui.shortcuts

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import de.swovo.opendesk.ui.shell.Section

/** The section a `g` chord or a go key opens, or null for any other action. */
fun goSection(action: ShortcutAction): Section? = when (action) {
    ShortcutAction.GoInbox, ShortcutAction.GoMine, ShortcutAction.GoTeam -> Section.Inbox
    ShortcutAction.GoMail -> Section.Mail
    ShortcutAction.GoContacts -> Section.Contacts
    ShortcutAction.GoKnowledgeBase -> Section.KnowledgeBase
    ShortcutAction.GoWiki -> Section.Wiki
    ShortcutAction.GoReports -> Section.Reports
    ShortcutAction.GoSettings -> Section.Settings
    else -> null
}

/**
 * The keyboard of the knowledge base, the wiki and reports: the web's `g` chords and its `page.*` keys, heard while no text field has the
 * focus. In a field only Escape acts, and only by leaving the field (never by closing what is open under it). [onAction] answers true when it
 * handled the action; the open page is the target of every page key, so nothing here keeps a cursor of its own. [onEscape] answers true when it closed
 * something (Escape outside a field).
 */
@Composable
fun KnowledgeKeyScope(onSection: (Section) -> Unit, onAction: (ShortcutAction) -> Boolean, modifier: Modifier = Modifier, onEscape: (() -> Boolean)? = null, content: @Composable () -> Unit) {
    val typing = rememberTypingTracker()
    val shortcuts = remember { Shortcuts() }
    val rootFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // The first text field would take the focus on its own, and then every key would be typing: the keyboard starts on the screen.
    LaunchedEffect(Unit) { withFrameNanos { }; withFrameNanos { }; runCatching { rootFocus.requestFocus() } }
    CompositionLocalProvider(LocalTypingTracker provides typing) {
        Box(
            modifier.fillMaxSize().onPreviewKeyEvent { event ->
                val input = event.toInput() ?: return@onPreviewKeyEvent false
                val context = if (typing.typing) ShortcutContext.Typing else ShortcutContext.Page
                // Escape is bound in no page context of the registry; a screen that has something to close on it says so here (never while a field has the focus).
                if (context == ShortcutContext.Page && input.key == "escape" && onEscape?.invoke() == true) return@onPreviewKeyEvent true
                val action = shortcuts.resolve(input, context) ?: return@onPreviewKeyEvent false
                if (context == ShortcutContext.Typing) {
                    if (action == ShortcutAction.Escape) { focusManager.clearFocus(); runCatching { rootFocus.requestFocus() }; true } else false
                } else {
                    goSection(action)?.let { onSection(it); return@onPreviewKeyEvent true }
                    onAction(action)
                }
            }.focusRequester(rootFocus).focusable(),
        ) { content() }
    }
}
