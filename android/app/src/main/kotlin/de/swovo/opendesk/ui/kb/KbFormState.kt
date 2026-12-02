package de.swovo.opendesk.ui.kb

import de.swovo.opendesk.core.model.ChangelogCategories
import de.swovo.opendesk.core.model.ChangelogEntry
import de.swovo.opendesk.core.model.ChangelogEntryInput
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbArticleDraft
import de.swovo.opendesk.core.model.KbArticleInput
import de.swovo.opendesk.core.model.KbSlug
import de.swovo.opendesk.core.model.KbStatus
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.core.support.KbMarkdown
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Why a form cannot be saved yet; each is fixed text keyed to a field. */
enum class FormProblem(val message: String) {
    NoTitle("Give it a title."), BadSlug("The address may use lowercase letters, numbers and single dashes."), BadDate("Dates look like 2026-03-31 and times like 14:30."), BadCollection("Pick a collection from the list.")
}

/**
 * The article form's values. The body is edited as markdown only when the stored one round-trips through it exactly ([baseMarkdown] is non-null),
 * and then only a changed text sends a body; otherwise the stored HTML is sent back untouched. Nothing here is ever put in a Bundle or log: it is
 * held by the screen and sealed in the draft store as JSON ([draftJson]).
 */
data class KbArticleForm(
    val title: String = "",
    val slug: String = "",
    val slugEdited: Boolean = false,
    val excerpt: String = "",
    val collectionId: String? = null,
    val status: KbStatus = KbStatus.Draft,
    val markdown: String = "",
    /** The stored body as markdown, or null when it cannot be edited as text (it is then sent back as it was). */
    val baseMarkdown: String? = "",
    val originalHtml: String = "",
) {
    val bodyEditable: Boolean get() = baseMarkdown != null

    fun withTitle(value: String): KbArticleForm = copy(title = value, slug = if (slugEdited) slug else KbSlug.make(value))
    fun withSlug(value: String): KbArticleForm = copy(slug = value, slugEdited = true)

    fun problems(knownCollections: Set<String>): List<FormProblem> = buildList {
        if (title.isBlank()) add(FormProblem.NoTitle)
        if (slug.isNotEmpty() && !KbSlug.ok(slug)) add(FormProblem.BadSlug)
        if (collectionId != null && collectionId !in knownCollections) add(FormProblem.BadCollection)
    }

    /** The request body: the slug only when the person set one, the body only as markdown that changed (else the stored HTML as it was). */
    fun toInput(isUpdate: Boolean): KbArticleInput = KbArticleInput(
        title = title, slug = slug.takeIf { slugEdited || !isUpdate }?.takeIf { it.isNotEmpty() }, excerpt = excerpt, collectionId = collectionId?.takeIf(Ids::ok),
        // An update sends a body only when the markdown text changed; a body the editor cannot carry is never sent (a stale copy would undo a teammate's edit).
        bodyHtml = if (bodyEditable && (!isUpdate || markdown != baseMarkdown)) KbMarkdown.toHtml(markdown) else null,
        status = status, isUpdate = isUpdate,
    )

    fun withDraft(d: KbArticleDraft): KbArticleForm = copy(title = d.title.ifBlank { title }, slug = if (slugEdited) slug else KbSlug.make(d.title.ifBlank { title }), excerpt = d.excerpt.ifBlank { excerpt }, markdown = KbMarkdown.toMarkdown(d.bodyHtml) ?: markdown)

    @Serializable private class Blob(@SerialName("t") val title: String, @SerialName("s") val slug: String, @SerialName("se") val slugEdited: Boolean, @SerialName("e") val excerpt: String, @SerialName("c") val collection: String?, @SerialName("st") val published: Boolean, @SerialName("b") val body: String?)

    fun draftJson(): String = ApiJson.encodeToString(Blob.serializer(), Blob(title, slug, slugEdited, excerpt, collectionId, status == KbStatus.Published, if (bodyEditable) markdown else null))

    /** What was sealed, applied over this form; a body is only taken when this form's body is editable too. */
    fun withSealed(json: String): KbArticleForm {
        val b = runCatching { ApiJson.decodeFromString(Blob.serializer(), json) }.getOrNull() ?: return this
        return copy(title = b.title.take(300), slug = b.slug.take(80), slugEdited = b.slugEdited, excerpt = b.excerpt.take(1000), collectionId = b.collection?.takeIf(Ids::ok), status = if (b.published) KbStatus.Published else KbStatus.Draft, markdown = if (bodyEditable && b.body != null) b.body else markdown)
    }

    companion object {
        fun of(a: KbArticle): KbArticleForm {
            val md = KbMarkdown.toMarkdown(a.bodyHtml)
            return KbArticleForm(a.title, a.slug, false, a.excerpt, a.collectionId, a.status, md ?: "", md, a.bodyHtml)
        }
    }
}

/** The changelog entry form: as the article's, with categories (at most five) and the date it carries. */
data class ChangelogForm(
    val title: String = "",
    val slug: String = "",
    val slugEdited: Boolean = false,
    val categories: List<String> = emptyList(),
    val status: KbStatus = KbStatus.Draft,
    val date: String = "",
    val time: String = "",
    val dateEdited: Boolean = false,
    val markdown: String = "",
    val baseMarkdown: String? = "",
    val originalHtml: String = "",
    val excerpt: String = "",
    val excerptEdited: Boolean = false,
    val zone: ZoneId = ZoneId.systemDefault(),
) {
    val bodyEditable: Boolean get() = baseMarkdown != null
    fun withTitle(value: String) = copy(title = value, slug = if (slugEdited) slug else KbSlug.make(value))
    fun withSlug(value: String) = copy(slug = value, slugEdited = true)
    fun withDate(value: String) = copy(date = value, dateEdited = true)
    fun withTime(value: String) = copy(time = value, dateEdited = true)

    /** A category added with the web's rules (five, 32 characters, no repeats); the problem is fixed text. */
    fun addCategory(name: String): Pair<ChangelogForm, ChangelogCategories.Problem?> {
        val (list, problem) = ChangelogCategories.add(name, categories)
        return if (list != null) copy(categories = list) to null else this to problem
    }

    fun removeCategory(name: String) = copy(categories = categories.filterNot { it.equals(name, true) })

    /** The date as the API wants it (RFC 3339 UTC), or null when none is set; invalid text is a problem, not a guess. */
    fun publishedAt(): String? {
        if (date.isBlank()) return null
        val d = runCatching { LocalDate.parse(date.trim()) }.getOrNull() ?: return null
        val t = if (time.isBlank()) LocalTime.of(9, 0) else runCatching { LocalTime.parse(time.trim()) }.getOrNull() ?: return null
        return LocalDateTime.of(d, t).atZone(zone).toInstant().toString()
    }

    fun problems(): List<FormProblem> = buildList {
        if (title.isBlank()) add(FormProblem.NoTitle)
        if (slug.isNotEmpty() && !KbSlug.ok(slug)) add(FormProblem.BadSlug)
        if ((date.isNotBlank() || time.isNotBlank()) && publishedAt() == null) add(FormProblem.BadDate)
    }

    /** The excerpt and the date are sent only when they were changed; a published entry with no date is dated when it goes out. */
    fun toInput(isUpdate: Boolean): ChangelogEntryInput = ChangelogEntryInput(
        title = title, slug = slug.takeIf { slugEdited || !isUpdate }?.takeIf { it.isNotEmpty() }, categories = categories, status = status,
        bodyHtml = if (bodyEditable && (!isUpdate || markdown != baseMarkdown)) KbMarkdown.toHtml(markdown) else null,
        excerpt = excerpt.takeIf { excerptEdited }, publishedAt = publishedAt(), datePatched = dateEdited,
    )

    @Serializable private class Blob(@SerialName("t") val title: String, @SerialName("s") val slug: String, @SerialName("se") val slugEdited: Boolean, @SerialName("c") val categories: List<String>, @SerialName("p") val published: Boolean, @SerialName("d") val date: String, @SerialName("tm") val time: String, @SerialName("b") val body: String?)

    fun draftJson(): String = ApiJson.encodeToString(Blob.serializer(), Blob(title, slug, slugEdited, categories, status == KbStatus.Published, date, time, if (bodyEditable) markdown else null))

    fun withSealed(json: String): ChangelogForm {
        val b = runCatching { ApiJson.decodeFromString(Blob.serializer(), json) }.getOrNull() ?: return this
        return copy(title = b.title.take(300), slug = b.slug.take(80), slugEdited = b.slugEdited, categories = b.categories.take(ChangelogCategories.MAX).map { it.take(ChangelogCategories.MAX_LENGTH) }, status = if (b.published) KbStatus.Published else KbStatus.Draft, date = b.date.take(10), time = b.time.take(5), dateEdited = b.date.isNotBlank(), markdown = if (bodyEditable && b.body != null) b.body else markdown)
    }

    companion object {
        fun of(e: ChangelogEntry, zone: ZoneId = ZoneId.systemDefault()): ChangelogForm {
            val md = KbMarkdown.toMarkdown(e.bodyHtml)
            val at = e.publishedAt?.let { runCatching { java.time.Instant.parse(it).atZone(zone) }.getOrNull() }
            return ChangelogForm(e.title, e.slug, false, e.categories, e.status, at?.toLocalDate()?.toString().orEmpty(), at?.toLocalTime()?.withSecond(0)?.withNano(0)?.toString().orEmpty(), false, md ?: "", md, e.bodyHtml, e.excerpt, false, zone)
        }
    }
}
