package de.swovo.opendesk.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The team's internal wiki and Pages (contracts/wiki.md, contracts/pages.md). A page the person cannot see is a 404 and never appears here.
// Bodies are stored HTML: they only reach the sandboxed host or the strict markdown editor.

/** Which tree a page is in: the wiki's, or Pages' (a page that says none is the wiki's). */
@Serializable
enum class WikiArea(val wire: String, val title: String) {
    @SerialName("wiki") Wiki("wiki", "Wiki"),
    @SerialName("pages") Pages("pages", "Pages"),
}

/** A page in the tree, without its body. */
@Serializable
data class WikiNode(
    val id: String,
    @SerialName("parent_id") val parentId: String? = null,
    val title: String = "",
    val icon: String = "",
    val position: Int = 0,
    val version: Int = 1,
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("created_by_id") val createdById: String? = null,
    @SerialName("private") val isPrivate: Boolean = false,
    @SerialName("team_id") val teamId: String? = null,
    val template: Boolean = false,
    val journal: Boolean = false,
    @SerialName("daily_date") val dailyDate: String? = null,
    val verified: Boolean = false,
    /** `page`, `database` (its subpages are its rows) or `canvas`. */
    val kind: String = "page",
    val area: WikiArea = WikiArea.Wiki,
) {
    val displayTitle: String get() = WikiText.title(title)
    val isDatabase: Boolean get() = kind == "database"
    val isCanvas: Boolean get() = kind == "canvas"
}

@Serializable
data class WikiRef(val id: String, val title: String = "", val icon: String = "") {
    val displayTitle: String get() = WikiText.title(title)
}

@Serializable
data class WikiVerification(
    val by: UserRef? = null,
    val at: String = "",
    /** Null: verified until someone changes the page. */
    val until: String? = null,
    val expired: Boolean = false,
)

/** One page with its body, breadcrumbs and subpages. */
@Serializable
data class WikiPage(
    val id: String,
    @SerialName("parent_id") val parentId: String? = null,
    val title: String = "",
    val icon: String = "",
    @SerialName("body_html") val bodyHtml: String = "",
    val position: Int = 0,
    val version: Int = 1,
    @SerialName("created_by") val createdBy: UserRef? = null,
    @SerialName("updated_by") val updatedBy: UserRef? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    val breadcrumbs: List<WikiRef> = emptyList(),
    val children: List<WikiRef> = emptyList(),
    @SerialName("private") val isPrivate: Boolean = false,
    @SerialName("team_id") val teamId: String? = null,
    val template: Boolean = false,
    val journal: Boolean = false,
    @SerialName("daily_date") val dailyDate: String? = null,
    val kind: String = "page",
    /** The app keeps the page read-only until someone unlocks it. */
    val locked: Boolean = false,
    val verification: WikiVerification? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("deleted_by") val deletedBy: UserRef? = null,
    val database: WikiDatabase? = null,
    val area: WikiArea = WikiArea.Wiki,
    // Look and extras
    val cover: String = "",
    @SerialName("cover_y") val coverY: Int = 50,
    @SerialName("full_width") val fullWidth: Boolean = false,
    @SerialName("small_text") val smallText: Boolean = false,
    val font: String = "default",
    val aliases: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    /** A database row's values by property id. */
    val props: JsonObject = JsonObject(emptyMap()),
    val canvas: WikiCanvas? = null,
) {
    val node: WikiNode
        get() = WikiNode(
            id, parentId, title, icon, position, version, updatedAt, createdBy?.id, isPrivate, teamId, template, journal, dailyDate,
            verified = verification?.let { !it.expired } ?: false, kind = kind, area = area,
        )
    val displayTitle: String get() = WikiText.title(title)
    val isDatabase: Boolean get() = kind == "database"
    val isCanvas: Boolean get() = kind == "canvas"
    val inTrash: Boolean get() = deletedAt != null
}

// Databases

@Serializable
data class DbOption(val id: String, val name: String = "", val color: String = "gray")

@Serializable
data class DbProperty(
    val id: String,
    val name: String = "",
    val type: String = "text",
    val options: List<DbOption> = emptyList(),
    @SerialName("number_format") val numberFormat: String? = null,
    @SerialName("date_time") val dateTime: Boolean = false,
) {
    fun option(id: String?): DbOption? = id?.let { wanted -> options.firstOrNull { it.id == wanted } }

    /** Types the row sheet can edit; the rest (relation, rollup, formula, files, ticket, computed) are read-only. */
    val editable: Boolean get() = type in EDITABLE
    companion object { val EDITABLE = setOf("text", "number", "select", "multi_select", "status", "date", "checkbox", "url", "email", "phone", "person") }
}

@Serializable
data class DbView(val id: String, val name: String = "", val type: String = "table", val settings: JsonObject = JsonObject(emptyMap()))

@Serializable
data class WikiDatabase(val properties: List<DbProperty> = emptyList(), val views: List<DbView> = emptyList()) {
    fun property(id: String?): DbProperty? = id?.let { wanted -> properties.firstOrNull { it.id == wanted } }
}

@Serializable
data class DbRow(
    val id: String,
    @SerialName("parent_id") val parentId: String? = null,
    val title: String = "",
    val icon: String = "",
    val props: JsonObject = JsonObject(emptyMap()),
    val excerpt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("created_by") val createdBy: UserRef? = null,
    @SerialName("updated_by") val updatedBy: UserRef? = null,
    val cover: String = "",
) {
    val displayTitle: String get() = WikiText.title(title)
}

@Serializable
data class DbRows(val data: List<DbRow> = emptyList(), val templates: List<WikiNode> = emptyList())

// Trash, comments, history, search

@Serializable
data class WikiTrashedPage(
    val id: String,
    @SerialName("parent_id") val parentId: String? = null,
    val title: String = "",
    val icon: String = "",
    @SerialName("deleted_at") val deletedAt: String = "",
    @SerialName("deleted_by") val deletedBy: UserRef? = null,
    @SerialName("purge_at") val purgeAt: String = "",
    val subpages: Int = 0,
    val path: List<WikiRef> = emptyList(),
    @SerialName("created_by_id") val createdById: String? = null,
    val area: WikiArea = WikiArea.Wiki,
) {
    val displayTitle: String get() = WikiText.title(title)
}

@Serializable
data class WikiReaction(val emoji: String = "", val users: List<String> = emptyList())

@Serializable
data class WikiComment(
    val id: String,
    @SerialName("thread_id") val threadId: String = "",
    val author: UserRef? = null,
    @SerialName("body_html") val bodyHtml: String = "",
    val mentions: List<String> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("edited_at") val editedAt: String? = null,
    val reactions: List<WikiReaction> = emptyList(),
)

@Serializable
data class WikiThread(
    val id: String,
    @SerialName("page_id") val pageId: String = "",
    val quote: String = "",
    val inline: Boolean = false,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("resolved_at") val resolvedAt: String? = null,
    @SerialName("resolved_by") val resolvedBy: UserRef? = null,
    val comments: List<WikiComment> = emptyList(),
) {
    val resolved: Boolean get() = resolvedAt != null
}

@Serializable
data class WikiComments(val data: List<WikiThread> = emptyList(), val following: Boolean = false)

@Serializable
data class WikiFollowing(val following: Boolean = false)

@Serializable
data class WikiRevision(
    val id: String,
    val title: String = "",
    val icon: String = "",
    @SerialName("body_html") val bodyHtml: String? = null,
    val author: UserRef? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class WikiSearchHit(
    val id: String,
    @SerialName("parent_id") val parentId: String? = null,
    val title: String = "",
    val icon: String = "",
    /** Plain text around the match, no markup (the contract says so; it is still shown as text only). */
    val snippet: String = "",
    val path: List<WikiRef> = emptyList(),
    @SerialName("updated_at") val updatedAt: String = "",
    val area: WikiArea = WikiArea.Wiki,
) {
    val displayTitle: String get() = WikiText.title(title)
}

/** `POST /v1/kb/articles/from-wiki` answer. */
@Serializable
data class KbFromWiki(val article: KbArticle, @SerialName("left_out") val leftOut: Int = 0)

// Canvas (read only in the app)

@Serializable
data class WikiCanvas(val nodes: List<WikiCanvasNode> = emptyList(), val edges: List<WikiCanvasEdge> = emptyList())

@Serializable
data class WikiCanvasNode(
    val id: String,
    val type: String = "text",
    val x: Double = 0.0,
    val y: Double = 0.0,
    val width: Double = 200.0,
    val height: Double = 100.0,
    val color: String? = null,
    val html: String? = null,
    @SerialName("page_id") val pageId: String? = null,
    val url: String? = null,
    val title: String? = null,
    val description: String? = null,
    val src: String? = null,
    val name: String? = null,
    val label: String? = null,
)

@Serializable
data class WikiCanvasEdge(
    val id: String,
    val fromNode: String = "",
    val toNode: String = "",
    val fromSide: String? = null,
    val toSide: String? = null,
    val fromEnd: String = "none",
    val toEnd: String = "arrow",
    val color: String? = null,
    val label: String? = null,
)

// Requests

/** Body of `POST /v1/wiki/pages`. */
data class WikiPageCreate(
    val title: String,
    val icon: String? = null,
    val parentId: String? = null,
    val bodyHtml: String? = null,
    val kind: String? = null,
    val space: String? = null,
    val teamId: String? = null,
    val area: WikiArea? = null,
    val props: JsonObject? = null,
    val template: Boolean? = null,
) {
    fun json(): JsonObject = jsonBody(
        "title" to WikiText.fold(title), "icon" to icon?.takeIf { it.isNotEmpty() },
        "parent_id" to parentId, "body_html" to bodyHtml, "kind" to kind,
        "space" to (if (parentId == null) space else null), "team_id" to (if (parentId == null) teamId else null),
        "area" to (if (parentId == null) area?.wire else null), "props" to props, "template" to template,
    )
}

/** Body of `PATCH /v1/wiki/pages/{id}`: only what changed, with the version it edited. */
data class WikiPagePatch(
    val version: Int,
    val title: String? = null,
    val icon: String? = null,
    val bodyHtml: String? = null,
) {
    val isEmpty: Boolean get() = title == null && icon == null && bodyHtml == null
    fun json(): JsonObject = jsonBody("version" to version, "title" to title?.let { WikiText.fold(it) }, "icon" to icon, "body_html" to bodyHtml)
}

data class WikiMove(val parentId: String?, val position: Int, val area: WikiArea? = null) {
    fun json(): JsonObject = jsonBody("parent_id" to (parentId ?: JsonNull), "position" to position, "area" to area?.wire)
}

/** Body of `POST /v1/wiki/pages/{id}/duplicate`: Duplicate, Save as template and Use a template are all this. */
data class WikiDuplicate(
    val parentId: String? = null,
    val space: String? = null,
    val teamId: String? = null,
    val area: WikiArea? = null,
    val template: Boolean = false,
    val title: String? = null,
) {
    fun json(): JsonObject = jsonBody(
        "parent_id" to parentId, "space" to (if (parentId == null) space else null), "team_id" to (if (parentId == null) teamId else null),
        "area" to (if (parentId == null) area?.wire else null), "template" to template, "title" to title?.let { WikiText.fold(it) },
    )
}

object WikiText {
    const val MAX_TITLE = 200
    const val MAX_DEPTH = 10
    const val UNTITLED = "Untitled"

    /** Whitespace folded and cut to the title limit (the server folds too; this keeps a typed title honest). */
    fun fold(title: String): String = title.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(MAX_TITLE)

    fun title(title: String): String = title.trim().ifEmpty { UNTITLED }
}

/** Where top-level pages live (contracts/wiki.md "Private pages and teamspaces"). */
sealed interface WikiSection {
    data object Workspace : WikiSection
    data object Personal : WikiSection
    data class Team(val id: String) : WikiSection
}

/** A JSON value from a stored property as plain text (a property chip). */
fun JsonElement?.propText(): String? = when (this) {
    null, JsonNull -> null
    is JsonPrimitive -> contentOrNullSafe()
    else -> null
}

private fun JsonPrimitive.contentOrNullSafe(): String? = content.takeIf { it.isNotEmpty() }
