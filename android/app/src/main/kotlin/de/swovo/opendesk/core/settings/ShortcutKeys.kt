package de.swovo.opendesk.core.settings

/** The web's binding syntax (contracts/api.md "Keyboard shortcuts"): one or two steps split by a space; a step is its modifiers in the order `mod`, `alt`, `shift`, then `+` and one key; a step with `mod` ends the binding. */
object ShortcutKeys {
    const val MAX_SHORTCUTS = 300
    const val MAX_BYTES = 8 * 1024
    private val MODIFIERS = listOf("mod", "alt", "shift")
    private val NAMED = setOf("enter", "escape", "space", "tab", "backspace", "delete", "arrowup", "arrowdown", "arrowleft", "arrowright", "home", "end", "pageup", "pagedown") + (1..12).map { "f$it" }

    private fun step(raw: String): Pair<List<String>, String>? {
        if (raw.isEmpty() || raw.length > 40) return null
        var rest = raw
        val mods = mutableListOf<String>()
        for (m in MODIFIERS) if (rest.startsWith("$m+") && rest.length > m.length + 1) { mods += m; rest = rest.substring(m.length + 1) }
        return mods to rest
    }

    private fun keyOk(key: String, shift: Boolean): Boolean {
        if (key in NAMED) return true
        if (key.codePointCount(0, key.length) != 1) return false
        val c = key.codePointAt(0)
        if (Character.isISOControl(c) || Character.isWhitespace(c) || Character.isUpperCase(c)) return false
        // `shift` goes with a letter, a digit, `;` or a named key; a symbol carries its own.
        return !shift || Character.isLetterOrDigit(c) || key == ";"
    }

    fun valid(binding: String): Boolean {
        val steps = binding.split(' ')
        if (steps.size !in 1..2 || binding.length > 80) return false
        steps.forEachIndexed { i, raw ->
            val (mods, key) = step(raw) ?: return false
            if (!keyOk(key, "shift" in mods)) return false
            if ("mod" in mods && i != steps.lastIndex) return false
        }
        return true
    }
}
