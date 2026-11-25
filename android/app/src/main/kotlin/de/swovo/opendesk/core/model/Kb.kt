package de.swovo.opendesk.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import java.text.Normalizer
import java.time.Instant

// Knowledge base and changelog (contracts/api.md `KbCollection`, `KbArticle`, `ChangelogEntry`). Bodies are stored HTML: they only ever
// reach the sandboxed host (`ui/richhtml`), never a text field, a log or saved state.

@Serializable
enum class KbStatus(val title: String) {
    @SerialName("draft") Draft("Draft"),
    @SerialName("published") Published("Published"),
}

@Serializable
data class KbCollection(
    val id: String,
    val name: String = "",
    val slug: String = "",
    val description: String = "",
    val position: Int = 0,
    @SerialName("article_count") val articleCount: Int = 0,
    @SerialName("brand_id") val brandId: String? = null,
)

@Serializable
data class KbArticle(
    val id: String,
    @SerialName("collection_id") val collectionId: String? = null,
    val title: String = "",
    val slug: String = "",
    val excerpt: String = "",
    @SerialName("body_html") val bodyHtml: String = "",
    val status: KbStatus = KbStatus.Draft,
    val author: UserRef? = null,
    val views: Int = 0,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("brand_id") val brandId: String? = null,
) {
    val displayTitle: String get() = title.ifBlank { "Untitled" }
}

/** Body of `POST /v1/kb/articles` and `PATCH /v1/kb/articles/{id}`; an update with no collection sends `""` (takes the article out of its collection). */
data class KbArticleInput(
    val title: String,
    val slug: String?,
    val excerpt: String,
    val collectionId: String?,
    /** Null leaves `body_html` out of the request: an update carries a body only when the person changed it. */
    val bodyHtml: String?,
    val status: KbStatus,
    val isUpdate: Boolean,
) {
    fun json(): JsonObject = jsonBody(
        "title" to title.trim(),
        "slug" to slug?.takeIf { it.isNotEmpty() },
        "excerpt" to excerpt.trim(),
        "collection_id" to (if (isUpdate) (collectionId ?: "") else collectionId?.let(::JsonPrimitive) ?: JsonNull),
        "body_html" to bodyHtml,
        "status" to status.name.lowercase(),
    )
}

/** `POST /v1/kb/articles/ai/draft`: a draft handed to the form, never saved by the server. */
@Serializable
data class KbArticleDraft(
    val title: String = "",
    @SerialName("body_html") val bodyHtml: String = "",
    val excerpt: String = "",
)

/** The part of a brand the knowledge base links to: its help centre. */
@Serializable
data class KbBrand(
    val id: String,
    @SerialName("is_default") val isDefault: Boolean = false,
    @SerialName("help_center") val helpCenter: HelpCenter? = null,
) {
    @Serializable
    data class HelpCenter(val enabled: Boolean = false, val url: String = "")
}

enum class KbStatusFilter(val wire: String?, val title: String) { All(null, "All"), Published("published", "Published"), Draft("draft", "Drafts") }

enum class KbMode { Articles, Changelog }

object KbSlug {
    /** The web's `slugify`: lowercase ASCII words joined by dashes, at most 80 characters. */
    fun make(text: String): String {
        val folded = Normalizer.normalize(text, Normalizer.Form.NFD).lowercase()
        val out = StringBuilder()
        var dash = false
        for (c in folded) {
            if (c in 'a'..'z' || c in '0'..'9') {
                if (dash && out.isNotEmpty()) out.append('-')
                dash = false
                out.append(c)
            } else if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) dash = true
        }
        return out.take(80).toString().trim('-')
    }

    /** What may be sent as a slug: lowercase words joined by single dashes, at most 80 characters. */
    val REGEX = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")

    fun ok(slug: String?): Boolean = slug != null && slug.length <= 80 && REGEX.matches(slug)
}

// Changelog

enum class ChangelogState(val title: String) { Draft("Draft"), Published("Published"), Scheduled("Scheduled") }

@Serializable
data class ChangelogEntry(
    val id: String,
    val title: String = "",
    val slug: String = "",
    val excerpt: String = "",
    @SerialName("body_html") val bodyHtml: String = "",
    val categories: List<String> = emptyList(),
    val status: KbStatus = KbStatus.Draft,
    /** The date it carries; a published entry dated later is scheduled. */
    @SerialName("published_at") val publishedAt: String? = null,
    val author: UserRef? = null,
    @SerialName("brand_id") val brandId: String? = null,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
) {
    val displayTitle: String get() = title.ifBlank { "Untitled" }

    fun state(nowMs: Long): ChangelogState {
        if (status != KbStatus.Published) return ChangelogState.Draft
        val at = publishedAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
        return if (at != null && at > nowMs) ChangelogState.Scheduled else ChangelogState.Published
    }

    /** The date the list sorts by: the one it carries, else the last edit (drafts). */
    val sortDate: String get() = publishedAt ?: updatedAt
}

enum class ChangelogFilter(val title: String) {
    All("All"), Published("Published"), Scheduled("Scheduled"), Draft("Drafts");

    fun matches(entry: ChangelogEntry, nowMs: Long): Boolean = when (this) {
        All -> true
        Published -> entry.state(nowMs) == ChangelogState.Published
        Scheduled -> entry.state(nowMs) == ChangelogState.Scheduled
        Draft -> entry.status == KbStatus.Draft
    }
}

@Serializable
data class ChangelogCategory(val name: String = "", val count: Int = 0)

/**
 * Body of `POST /v1/changelog/entries` and its PATCH. The excerpt and the date are sent only when they were changed;
 * [datePatched] with a null date dates the entry when it is next published.
 */
data class ChangelogEntryInput(
    val title: String,
    val slug: String?,
    /** Null leaves `body_html` out of an update that did not change the body. */
    val bodyHtml: String?,
    val categories: List<String>,
    val status: KbStatus,
    val excerpt: String? = null,
    val publishedAt: String? = null,
    val datePatched: Boolean = false,
) {
    fun json(): JsonObject {
        val base = linkedMapOf<String, JsonElement>(
            "title" to JsonPrimitive(title.trim()),
            "categories" to buildJsonArray { categories.forEach { add(JsonPrimitive(it)) } },
            "status" to JsonPrimitive(status.name.lowercase()),
        )
        bodyHtml?.let { base["body_html"] = JsonPrimitive(it) }
        slug?.takeIf { it.isNotEmpty() }?.let { base["slug"] = JsonPrimitive(it) }
        excerpt?.let { base["excerpt"] = JsonPrimitive(it) }
        if (datePatched) base["published_at"] = publishedAt?.let { JsonPrimitive(it) } ?: JsonNull
        return JsonObject(base)
    }
}

/** Changelog categories as the app applies them (web `components/kb/changelog.ts`): at most five, 32 characters each, compared without case. */
object ChangelogCategories {
    const val MAX = 5
    const val MAX_LENGTH = 32

    enum class Problem(val message: String) {
        Empty("Type a name."), TooLong("Keep it to 32 characters."), Duplicate("That category is already here."), Full("Up to 5 categories.")
    }

    /** A typed name with its whitespace collapsed; null when nothing is left. */
    fun clean(name: String): String? = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { null }

    /** The list with the name added, or why it cannot be. */
    fun add(name: String, to: List<String>): Pair<List<String>?, Problem?> {
        val value = clean(name) ?: return null to Problem.Empty
        if (value.length > MAX_LENGTH) return null to Problem.TooLong
        if (to.any { it.equals(value, ignoreCase = true) }) return null to Problem.Duplicate
        if (to.size >= MAX) return null to Problem.Full
        return (to + value) to null
    }

    /** A stable tone index for a name (web `toneFor`), so a category looks the same everywhere. */
    fun toneIndex(name: String, tones: Int): Int {
        var hash = 0
        for (unit in name.ifEmpty { "?" }) hash = hash * 31 + unit.code
        val positive = if (hash == Int.MIN_VALUE) Int.MAX_VALUE.toLong() + 1 else Math.abs(hash).toLong()
        return (positive % tones).toInt()
    }
}
