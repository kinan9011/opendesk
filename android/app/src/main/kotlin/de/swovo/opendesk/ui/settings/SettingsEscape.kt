package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import de.swovo.opendesk.ui.shell.Section
import de.swovo.opendesk.ui.shortcuts.KnowledgeKeyScope

/**
 * What Escape closes in the settings: the record a page has open (the innermost first), then, on a phone, the page. A page registers a record while it
 * is open and takes it back when it is not, so the key always acts on what is open now and never on a record that was closed another way.
 */
class SettingsEscape {
    private val records = ArrayList<() -> Unit>()
    @Volatile var closePage: (() -> Unit)? = null

    @Synchronized fun push(close: () -> Unit) { records += close }
    @Synchronized fun pop(close: () -> Unit) { records.removeAll { it === close } }

    /** How many records are registered (for tests). */
    @Synchronized internal fun registered(): Int = records.size

    /** True when something was closed. */
    fun handle(): Boolean {
        val record = synchronized(this) { records.lastOrNull() }
        if (record != null) { record(); return true }
        val page = closePage ?: return false
        page(); return true
    }
}

val LocalSettingsEscape = compositionLocalOf<SettingsEscape?> { null }

/** A page with a record open (a member, a team, a form) says so: Escape closes it. [close] is read when the key is pressed, so it acts on the current state. */
@Composable
fun EscapeCloses(active: Boolean, close: () -> Unit) {
    val escape = LocalSettingsEscape.current ?: return
    val current by rememberUpdatedState(close)
    DisposableEffect(active, escape) {
        if (!active) return@DisposableEffect onDispose { }
        val handler: () -> Unit = { current() }
        escape.push(handler)
        onDispose { escape.pop(handler) }
    }
}

/**
 * The settings' keyboard: the web's go chords (the knowledge screens' scope) and Escape, which closes what [escape] holds. It is heard only while no text
 * field has the focus: in a field the scope only leaves the field and never closes what is open under it.
 */
@Composable
fun SettingsKeyScope(escape: SettingsEscape, onSection: (Section) -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    KnowledgeKeyScope(onSection, { false }, modifier, onEscape = { escape.handle() }) {
        CompositionLocalProvider(LocalSettingsEscape provides escape) { content() }
    }
}
