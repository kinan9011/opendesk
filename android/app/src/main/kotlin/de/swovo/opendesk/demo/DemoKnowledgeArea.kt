package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.ChangelogCategory
import de.swovo.opendesk.core.model.ChangelogEntry
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbBrand
import de.swovo.opendesk.core.model.KbCollection
import de.swovo.opendesk.core.model.KbSlug
import de.swovo.opendesk.core.model.KbStatus
import java.util.concurrent.atomic.AtomicInteger

/**
 * The help center's articles and collections, the changelog and the brand the knowledge base links to. Shapes and rules follow
 * `internal/helpdesk/kb` (articles.go, collections.go, changelog_api.go): an agent may write; a title is required; a slug is
 * lowercase words and unique; `collection_id: ""` takes an article out of its collection; `q` answers the best matches without a cursor.
 */
internal class DemoKnowledgeArea(private val world: DemoWorld) : DemoBackend.Area {
    private val serial = AtomicInteger(100)
    private val me get() = world.me

    private val collections = mutableListOf(
        KbCollection("kbc-1", "Getting started", "getting-started", "First steps for new teams.", 0, 0),
        KbCollection("kbc-2", "Billing", "billing", "Invoices, plans and payments.", 1, 0),
        KbCollection("kbc-3", "Troubleshooting", "troubleshooting", "When something does not work.", 2, 0),
    )

    private fun article(n: Int, collection: String?, title: String, excerpt: String, status: KbStatus, daysAgo: Double, views: Int) = KbArticle(
        id = "kba-$n", collectionId = collection, title = title, slug = KbSlug.make(title), excerpt = excerpt,
        bodyHtml = "<p>$excerpt</p><p>This is sample text for the demo. Nothing here is real.</p>", status = status, author = me, views = views,
        publishedAt = if (status == KbStatus.Published) world.iso(daysAgo * 24) else null, updatedAt = world.iso(daysAgo * 24),
    )

    private val articles = mutableListOf(
        article(1, "kbc-1", "Invite your team", "Add colleagues from the members page.", KbStatus.Published, 40.0, 214),
        article(2, "kbc-1", "Connect your support mailbox", "Forward mail or connect an account.", KbStatus.Published, 38.0, 180),
        article(3, "kbc-1", "Your first reply", "Answer a ticket and keep it organized.", KbStatus.Published, 30.0, 97),
        article(4, "kbc-2", "Where to find your invoices", "Invoices are listed on the billing page.", KbStatus.Published, 22.0, 143),
        article(5, "kbc-2", "Change your plan", "Upgrade or downgrade at any time.", KbStatus.Published, 15.0, 61),
        article(6, "kbc-3", "A message did not arrive", "Check the spam folder and the address.", KbStatus.Published, 9.0, 88),
        article(7, "kbc-3", "Sign-in problems", "Use the forgot link on the sign-in page.", KbStatus.Published, 6.0, 120),
        article(8, "kbc-3", "Notifications are silent", "Check the notification settings on your phone.", KbStatus.Draft, 2.0, 0),
        article(9, null, "Keyboard shortcuts", "Work faster with a hardware keyboard.", KbStatus.Draft, 1.0, 0),
    )

    private val entries = mutableListOf(
        entry(1, "Dark mode on the help center", listOf("Improved"), KbStatus.Published, 20.0),
        entry(2, "Faster search", listOf("Improved", "Search"), KbStatus.Published, 12.0),
        entry(3, "Saved replies in chat", listOf("New"), KbStatus.Published, 7.0),
        entry(4, "Fix: attachments over 10 MB", listOf("Fixed"), KbStatus.Published, 3.0),
        entry(5, "Scheduled maintenance notes", listOf("Notice"), KbStatus.Draft, 1.0),
    )

    private fun entry(n: Int, title: String, categories: List<String>, status: KbStatus, daysAgo: Double) = ChangelogEntry(
        id = "chl-$n", title = title, slug = KbSlug.make(title), excerpt = "A short note about: $title.", bodyHtml = "<p>$title. Sample text for the demo.</p>", categories = categories, status = status,
        publishedAt = if (status == KbStatus.Published) world.iso(daysAgo * 24) else null, author = me, createdAt = world.iso(daysAgo * 24), updatedAt = world.iso(daysAgo * 24),
    )

    private fun counted(c: KbCollection) = c.copy(articleCount = articles.count { it.collectionId == c.id })
    private fun art(id: String) = articles.indexOfFirst { it.id == id }.also { if (it < 0) problem(404, "not_found", "That article does not exist.") }
    private fun ent(id: String) = entries.indexOfFirst { it.id == id }.also { if (it < 0) problem(404, "not_found", "That entry does not exist.") }
    private fun col(id: String) = collections.indexOfFirst { it.id == id }.also { if (it < 0) problem(404, "not_found", "That collection does not exist.") }

    private fun <T> page(items: List<T>, call: DemoBackend.Call, serializer: kotlinx.serialization.KSerializer<T>): DemoBackend.Reply {
        val offset = call.query["cursor"]?.toIntOrNull() ?: 0
        val limit = (call.query["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 100)
        val slice = items.drop(offset).take(limit)
        return many(serializer, slice, if (offset + slice.size < items.size) (offset + slice.size).toString() else null)
    }

    private fun slugFor(f: kotlinx.serialization.json.JsonObject, title: String, except: String?): String {
        val slug = f.text("slug")?.takeIf { it.isNotEmpty() } ?: KbSlug.make(title)
        if (!KbSlug.ok(slug)) problem(422, "validation_failed", "A slug is lowercase words joined by dashes.")
        if (articles.any { it.slug == slug && it.id != except }) problem(409, "slug_taken", "Another article has this address.")
        return slug
    }

    /** A help center article made from a wiki page (`POST /v1/kb/articles/from-wiki`): a draft, as the server makes it. */
    @Synchronized fun fromWiki(title: String, html: String): KbArticle {
        val now = world.nowIso()
        val made = KbArticle("kba-${serial.incrementAndGet()}", null, title, KbSlug.make(title).let { s -> if (articles.any { it.slug == s }) s + "-" + serial.get() else s }, "", html, KbStatus.Draft, me, 0, null, now)
        articles += made
        return made
    }

    @Synchronized
    override fun handle(call: DemoBackend.Call): DemoBackend.Reply? {
        if (call.match("GET", "brands") != null) return many(KbBrand.serializer(), listOf(KbBrand("brand-main", true, KbBrand.HelpCenter(true, "https://help.cedar.example"))))
        // Collections.
        if (call.match("GET", "kb/collections") != null) return page(collections.map(::counted), call, KbCollection.serializer())
        if (call.match("POST", "kb/collections") != null) {
            val name = call.fields.text("name")?.trim().orEmpty()
            if (name.isEmpty()) problem(422, "validation_failed", "A collection needs a name.")
            val created = KbCollection("kbc-${serial.incrementAndGet()}", name, KbSlug.make(name), call.fields.text("description").orEmpty().trim(), collections.size, 0)
            collections += created
            return one(KbCollection.serializer(), created, 201)
        }
        call.match("PATCH", "kb/collections/*")?.let { id ->
            val i = col(id[0]); var c = collections[i]
            if ("name" in call.fields) { val n = call.fields.text("name").orEmpty().trim(); if (n.isEmpty()) problem(422, "validation_failed", "A collection needs a name."); c = c.copy(name = n) }
            if ("description" in call.fields) c = c.copy(description = call.fields.text("description").orEmpty().trim())
            collections[i] = c
            return one(KbCollection.serializer(), counted(c))
        }
        call.match("DELETE", "kb/collections/*")?.let { id ->
            val i = col(id[0]); val gone = collections.removeAt(i)
            for (k in articles.indices) if (articles[k].collectionId == gone.id) articles[k] = articles[k].copy(collectionId = null)
            return noContent
        }
        // Articles.
        if (call.match("GET", "kb/articles") != null) {
            val q = call.query["q"].orEmpty().trim()
            var rows = articles.filter { a ->
                (call.query["collection_id"] == null || (if (call.query["collection_id"] == "none") a.collectionId == null else a.collectionId == call.query["collection_id"])) &&
                    (call.query["status"] == null || a.status.name.lowercase() == call.query["status"]) &&
                    (q.isEmpty() || a.title.contains(q, true) || a.excerpt.contains(q, true))
            }
            rows = rows.sortedByDescending { it.updatedAt }
            return if (q.isNotEmpty()) many(KbArticle.serializer(), rows.take(50)) else page(rows, call, KbArticle.serializer())
        }
        if (call.match("POST", "kb/articles") != null) {
            val f = call.fields
            val title = f.text("title")?.trim().orEmpty()
            if (title.isEmpty()) problem(422, "validation_failed", "An article needs a title.")
            val collection = f.text("collection_id")?.takeIf { it.isNotEmpty() }?.also { col(it) }
            val status = if (f.text("status") == "published") KbStatus.Published else KbStatus.Draft
            val now = world.nowIso()
            val created = KbArticle(
                id = "kba-${serial.incrementAndGet()}", collectionId = collection, title = title, slug = slugFor(f, title, null), excerpt = f.text("excerpt").orEmpty().trim(),
                bodyHtml = f.text("body_html").orEmpty(), status = status, author = me, views = 0, publishedAt = if (status == KbStatus.Published) now else null, updatedAt = now,
            )
            articles += created
            return one(KbArticle.serializer(), created, 201)
        }
        call.match("GET", "kb/articles/*")?.let { id -> return one(KbArticle.serializer(), articles[art(id[0])]) }
        call.match("PATCH", "kb/articles/*")?.let { id ->
            val i = art(id[0]); val f = call.fields; var a = articles[i]
            if ("title" in f) { val t = f.text("title").orEmpty().trim(); if (t.isEmpty()) problem(422, "validation_failed", "An article needs a title."); a = a.copy(title = t) }
            if ("slug" in f) a = a.copy(slug = slugFor(f, a.title, a.id))
            if ("excerpt" in f) a = a.copy(excerpt = f.text("excerpt").orEmpty().trim())
            if ("body_html" in f) a = a.copy(bodyHtml = f.text("body_html").orEmpty())
            if ("collection_id" in f) a = a.copy(collectionId = f.text("collection_id")?.takeIf { it.isNotEmpty() }?.also { col(it) })
            f.text("status")?.let { s ->
                val next = if (s == "published") KbStatus.Published else KbStatus.Draft
                a = a.copy(status = next, publishedAt = if (next == KbStatus.Published) (a.publishedAt ?: world.nowIso()) else a.publishedAt)
            }
            articles[i] = a.copy(updatedAt = world.nowIso())
            return one(KbArticle.serializer(), articles[i])
        }
        call.match("DELETE", "kb/articles/*")?.let { id -> articles.removeAt(art(id[0])); return noContent }
        // Changelog.
        if (call.match("GET", "changelog/categories") != null) {
            val names = entries.flatMap { it.categories }.groupingBy { it.lowercase() }.eachCount()
            val shown = entries.flatMap { it.categories }.distinctBy { it.lowercase() }.map { ChangelogCategory(it, names[it.lowercase()] ?: 0) }
            return many(ChangelogCategory.serializer(), shown)
        }
        if (call.match("GET", "changelog/entries") != null) {
            val q = call.query["q"].orEmpty().trim()
            val rows = entries.filter { q.isEmpty() || it.title.contains(q, true) || it.excerpt.contains(q, true) }.sortedByDescending { it.sortDate }
            return if (q.isNotEmpty()) many(ChangelogEntry.serializer(), rows.take(50)) else page(rows, call, ChangelogEntry.serializer())
        }
        if (call.match("POST", "changelog/entries") != null) {
            val f = call.fields
            val title = f.text("title")?.trim().orEmpty()
            if (title.isEmpty()) problem(422, "validation_failed", "An entry needs a title.")
            val status = if (f.text("status") == "published") KbStatus.Published else KbStatus.Draft
            val now = world.nowIso()
            val created = ChangelogEntry(
                id = "chl-${serial.incrementAndGet()}", title = title, slug = f.text("slug")?.takeIf { it.isNotEmpty() } ?: KbSlug.make(title), excerpt = f.text("excerpt").orEmpty(), bodyHtml = f.text("body_html").orEmpty(),
                categories = f.texts("categories").orEmpty(), status = status, publishedAt = f.text("published_at") ?: if (status == KbStatus.Published) now else null, author = me, createdAt = now, updatedAt = now,
            )
            entries += created
            return one(ChangelogEntry.serializer(), created, 201)
        }
        call.match("GET", "changelog/entries/*")?.let { id -> return one(ChangelogEntry.serializer(), entries[ent(id[0])]) }
        call.match("PATCH", "changelog/entries/*")?.let { id ->
            val i = ent(id[0]); val f = call.fields; var e = entries[i]
            if ("title" in f) { val t = f.text("title").orEmpty().trim(); if (t.isEmpty()) problem(422, "validation_failed", "An entry needs a title."); e = e.copy(title = t) }
            if ("body_html" in f) e = e.copy(bodyHtml = f.text("body_html").orEmpty())
            if ("excerpt" in f) e = e.copy(excerpt = f.text("excerpt").orEmpty())
            if ("slug" in f) e = e.copy(slug = f.text("slug").orEmpty())
            f.texts("categories")?.let { e = e.copy(categories = it) }
            if ("published_at" in f) e = e.copy(publishedAt = f.text("published_at"))
            f.text("status")?.let { s -> val next = if (s == "published") KbStatus.Published else KbStatus.Draft; e = e.copy(status = next, publishedAt = if (next == KbStatus.Published) (e.publishedAt ?: world.nowIso()) else e.publishedAt) }
            entries[i] = e.copy(updatedAt = world.nowIso())
            return one(ChangelogEntry.serializer(), entries[i])
        }
        call.match("DELETE", "changelog/entries/*")?.let { id -> entries.removeAt(ent(id[0])); return noContent }
        return null
    }
}
