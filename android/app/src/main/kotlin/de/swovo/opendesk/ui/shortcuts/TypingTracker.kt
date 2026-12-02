package de.swovo.opendesk.ui.shortcuts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged

/** How many text fields hold the focus right now: while one does, the keyboard types instead of acting. */
class TypingTracker {
    var focused by mutableIntStateOf(0)
        private set
    val typing: Boolean get() = focused > 0
    internal fun change(delta: Int) { focused = (focused + delta).coerceAtLeast(0) }
}

val LocalTypingTracker = compositionLocalOf<TypingTracker?> { null }

@Composable
fun rememberTypingTracker(): TypingTracker = remember { TypingTracker() }

/** Marks a text field: its focus counts as typing for [Shortcuts]. */
@Composable
fun Modifier.trackTyping(): Modifier {
    val tracker = LocalTypingTracker.current ?: return this
    var had by remember { mutableIntStateOf(0) }
    return this.onFocusChanged { state ->
        val now = if (state.isFocused) 1 else 0
        if (now != had) { tracker.change(now - had); had = now }
    }
}
