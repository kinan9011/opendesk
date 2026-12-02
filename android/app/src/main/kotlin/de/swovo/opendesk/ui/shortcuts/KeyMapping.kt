package de.swovo.opendesk.ui.shortcuts

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint

/** The web's name for a key, or null for one no shortcut uses. */
fun keyName(key: Key): String? = when (key) {
    Key.Enter, Key.NumPadEnter -> "enter"
    Key.Escape -> "escape"
    Key.DirectionDown -> "arrowdown"
    Key.DirectionUp -> "arrowup"
    Key.Slash -> "/"
    Key.RightBracket -> "]"
    Key.LeftBracket -> "["
    else -> LETTERS[key]
}

private val LETTERS: Map<Key, String> = mapOf(
    Key.A to "a", Key.B to "b", Key.C to "c", Key.D to "d", Key.E to "e", Key.F to "f", Key.G to "g", Key.H to "h", Key.I to "i", Key.J to "j",
    Key.K to "k", Key.L to "l", Key.M to "m", Key.N to "n", Key.O to "o", Key.P to "p", Key.Q to "q", Key.R to "r", Key.S to "s", Key.T to "t",
    Key.U to "u", Key.V to "v", Key.W to "w", Key.X to "x", Key.Y to "y", Key.Z to "z",
)

/** A key-down as a [KeyInput], or null for a key-up or a key no shortcut uses. */
fun KeyEvent.toInput(): KeyInput? {
    if (type != KeyEventType.KeyDown) return null
    // `#` and `!` are shifted symbols: named by the character the key produced, not by the key.
    val symbol = utf16CodePoint.takeIf { it == '#'.code || it == '!'.code }?.toChar()?.toString()
    val name = symbol ?: keyName(key) ?: return null
    return KeyInput(name, ctrl = isCtrlPressed, shift = if (symbol != null) false else isShiftPressed, alt = isAltPressed, meta = isMetaPressed)
}
