package de.swovo.opendesk.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Spaces (contracts/spaces.md): named sidebars of sections and rows from any of the person's workspaces, and the overview that numbers them.
// An item names a thing by id; a kind this app does not know is kept as it is (the web may know it) and skipped on screen.

@Serializable
enum class SpaceColor {
    @SerialName("grey") Grey, @SerialName("blue") Blue, @SerialName("violet") Violet, @SerialName("teal") Teal,
    @SerialName("green") Green, @SerialName("amber") Amber, @SerialName("red") Red, @SerialName("pink") Pink,
}

object SpaceKinds {
    const val SECTION = "section"; const val TICKET_FOLDER = "ticket_folder"; const val TEAM = "team"; const val VIEW = "view"
    const val BOX = "box"; const val ACCOUNT = "account"; const val FOLDER = "folder"; const val PAGE = "page"; const val WIKI_PAGE = "wiki_page"
    const val MAILBOX = "mailbox"; const val WIKI_SPACE = "wiki_space"; const val EVERYWHERE = "everywhere"
    /** Kinds that show Collab mail: absent while Collab is unavailable. */
    val MAIL = setOf(BOX, ACCOUNT, FOLDER)
}

@Serializable
data class SpaceItem(
    @SerialName("workspace_id") val workspaceId: String = "",
    val kind: String,
    val id: String = "",
    val name: String? = null,
    val badge: String? = null,
    val icon: String? = null,
    val rows: List<String>? = null,
    val hidden: List<String>? = null,
)

@Serializable
data class SpaceSection(
    val id: String,
    val title: String = "",
    val collapsed: Boolean = false,
    val icon: String? = null,
    val items: List<SpaceItem> = emptyList(),
)

@Serializable
data class Space(
    val id: String,
    val name: String = "",
    val icon: String = "",
    val color: SpaceColor = SpaceColor.Grey,
    val marks: Boolean = true,
    val sections: List<SpaceSection> = emptyList(),
) {
    val itemCount: Int get() = sections.sumOf { it.items.size }
}

@Serializable
data class SpacesList(val spaces: List<Space> = emptyList(), val saved: Boolean = false)

@Serializable
data class SpacesBody(val spaces: List<Space>)

@Serializable
data class StarterSpace(val space: Space? = null)

@Serializable
data class WorkspaceOverview(
    val id: String,
    val name: String = "",
    val slug: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val role: Role? = null,
    val suspended: Boolean = false,
    @SerialName("unread_notifications") val unreadNotifications: Int = 0,
    @SerialName("ticket_counts") val ticketCounts: TicketCounts? = null,
    @SerialName("mail_counts") val mailCounts: MailCounts? = null,
)

@Serializable
data class OverviewList(val workspaces: List<WorkspaceOverview> = emptyList())

@Serializable
data class WorkspacePrefs(val order: List<String> = emptyList(), val hidden: List<String> = emptyList())

enum class EverywhereList(val wire: String) { Mine("mine"), Mail("mail") }

/** The limits of contracts/spaces.md, checked before a save so a person is told instead of getting a `422` (the server stays the authority). */
object SpaceRules {
    const val MAX_SPACES = 20
    const val MAX_SECTIONS = 20
    const val MAX_ITEMS_PER_SECTION = 60
    const val MAX_ITEMS = 300
    const val MAX_NAME = 40
    const val MAX_ROW_NAME = 64

    fun problem(spaces: List<Space>): String? = when {
        spaces.size > MAX_SPACES -> "too_many_spaces"
        spaces.any { it.name.isBlank() || it.name.length > MAX_NAME } -> "bad_name"
        spaces.any { it.sections.size > MAX_SECTIONS } -> "too_many_sections"
        spaces.any { s -> s.sections.any { it.items.size > MAX_ITEMS_PER_SECTION } } -> "too_many_items"
        spaces.any { it.itemCount > MAX_ITEMS } -> "too_many_items"
        spaces.map { it.id }.toSet().size != spaces.size -> "duplicate_space"
        else -> null
    }
}
