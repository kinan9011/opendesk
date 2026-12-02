package de.swovo.opendesk.core.support

/** A place of the wiki a link can name (`/wiki/trash`, `/wiki/templates`, `/pages?space=<team>`); anything the app has no screen for is [None]. */
sealed interface WikiPlace {
    data object Trash : WikiPlace
    data object Templates : WikiPlace
    data class Team(val id: String) : WikiPlace
    data object None : WikiPlace

    companion object {
        fun parse(place: String?): WikiPlace = when {
            place == "trash" -> Trash
            place == "templates" -> Templates
            place != null && place.startsWith("space:") -> place.removePrefix("space:").takeIf(Ids::ok)?.let(::Team) ?: None
            else -> None
        }
    }
}
