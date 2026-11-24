package de.swovo.opendesk.core.session

/** What a person types for a two-factor prompt: six digits lose their spaces, a recovery code keeps its dashes and loses its case. */
fun cleanCode(code: String): String {
    val trimmed = code.trim()
    val compact = trimmed.filterNot { it.isWhitespace() }
    val digits = trimmed.filter { it.isDigit() }
    return if (digits.length == compact.length) digits else trimmed.lowercase()
}
