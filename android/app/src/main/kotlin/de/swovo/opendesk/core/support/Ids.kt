package de.swovo.opendesk.core.support

/** The one shape of an id that may reach an API path, a header or an intent (`DeepLink`, the push payload, drafts). */
object Ids {
    val REGEX = Regex("^[A-Za-z0-9_-]{1,64}$")

    fun ok(id: String?): Boolean = id != null && REGEX.matches(id)

    /** The id itself, or a refusal before anything is sent. The message is fixed text: the id is never echoed. */
    fun require(id: String): String {
        require(REGEX.matches(id)) { "not a valid id" }
        return id
    }
}
