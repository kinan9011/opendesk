package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbFromWiki
import de.swovo.opendesk.core.model.KbStatus
import de.swovo.opendesk.core.model.WikiArea
import de.swovo.opendesk.core.model.WikiComment
import de.swovo.opendesk.core.model.WikiComments
import de.swovo.opendesk.core.model.WikiFollowing
import de.swovo.opendesk.core.model.WikiNode
import de.swovo.opendesk.core.model.WikiPage
import de.swovo.opendesk.core.model.WikiRef
import de.swovo.opendesk.core.model.WikiRevision
import de.swovo.opendesk.core.model.WikiSearchHit
import de.swovo.opendesk.core.model.WikiThread
import de.swovo.opendesk.core.model.WikiTrashedPage
import de.swovo.opendesk.core.model.WikiVerification
import de.swovo.opendesk.core.net.ApiJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger

/**
 * The team wiki and Pages: trees, pages with their versions, favorites, the trash, search, comments and following, in the shapes of
 * `internal/helpdesk/wiki` (pages.go, trash.go, comments.go, personal.go). An agent may write. A page is edited with the `version` the
 * edit started from; another version is `409 page_changed` and changes nothing; a page in the trash is `422 page_in_trash`.
 */
internal class DemoWikiArea(private val world: DemoWorld, private val backend: DemoBackend, private val publishToHelpCenter: (String, String) -> KbArticle) : DemoBackend.Area {
    private val serial = AtomicInteger(100)
    private val me get() = world.me
    private val pages = mutableListOf<WikiPage>()
    private val threads = mutableListOf<WikiThread>()
    private var favorites = mutableListOf("wp-2")
    private var following = mutableSetOf<String>()

    private fun page(id: String, parent: String?, title: String, icon: String, body: String, position: Int, daysAgo: Double, area: WikiArea = WikiArea.Wiki, deleted: Boolean = false) = WikiPage(
        id = id, parentId = parent, title = title, icon = icon, bodyHtml = body, position = position, version = 1, createdBy = me, updatedBy = me, createdAt = world.iso(daysAgo * 24 + 48),
        updatedAt = world.iso(daysAgo * 24), area = area, deletedAt = if (deleted) world.iso(24.0) else null, deletedBy = if (deleted) me else null,
    )

    init {
        fun text(t: String) = "<h2>$t</h2><p>Sample text for the demo. Nothing here is real.</p><ul><li>First point</li><li>Second point</li></ul>"
        pages += page("wp-1", null, "Handbook", "📘", text("Handbook"), 0, 30.0)
        pages += page("wp-2", "wp-1", "Onboarding", "🚀", text("Onboarding"), 0, 20.0)
        pages += page("wp-3", "wp-1", "Support tone of voice", "💬", text("Tone of voice"), 1, 14.0)
        pages += page("wp-4", "wp-1", "Escalation rules", "⚠️", text("Escalation rules"), 2, 9.0)
        pages += page("wp-5", null, "Runbooks", "🛠️", text("Runbooks"), 1, 25.0)
        pages += page("wp-6", "wp-5", "Outage checklist", "🚨", text("Outage checklist"), 0, 6.0)
        pages += page("wp-7", "wp-5", "Refund policy", "💶", text("Refund policy"), 1, 4.0)
        pages += page("wp-8", null, "Meeting notes", "📝", text("Meeting notes"), 2, 12.0)
        pages += page("wp-9", "wp-8", "Weekly sync", "🗓️", text("Weekly sync"), 0, 3.0)
        pages += page("wp-10", null, "Old process", "🗑️", text("Old process"), 3, 40.0, deleted = true)
        pages += page("pg-1", null, "Q4 plan", "📊", text("Q4 plan"), 0, 8.0, WikiArea.Pages)
        pages += page("pg-2", null, "Roadmap ideas", "💡", text("Roadmap ideas"), 1, 5.0, WikiArea.Pages)
        threads += WikiThread("wth-1", "wp-2", "", false, world.iso(30.0), comments = listOf(WikiComment("wcm-1", "wth-1", me, "<p>Please add the mailbox steps here.</p>", emptyList(), world.iso(30.0))))
    }

    private fun idx(id: String) = pages.indexOfFirst { it.id == id }.also { if (it < 0) problem(404, "not_found", "That page does not exist.") }
    private fun live(p: WikiPage) = p.deletedAt == null
    private fun refs(list: List<WikiPage>) = list.map { WikiRef(it.id, it.title, it.icon) }
    private fun full(p: WikiPage): WikiPage {
        val crumbs = generateSequence(p.parentId) { pid -> pages.firstOrNull { it.id == pid }?.parentId }.toList().reversed().mapNotNull { pid -> pages.firstOrNull { it.id == pid } }
        val kids = pages.filter { it.parentId == p.id && live(it) }.sortedBy { it.position }
        return p.copy(breadcrumbs = refs(crumbs), children = refs(kids))
    }
    private fun descendants(id: String): List<WikiPage> = pages.filter { it.parentId == id }.flatMap { listOf(it) + descendants(it.id) }
    private fun announce(type: String, p: WikiPage) = backend.publish(type, buildJsonObject { put("wiki_page_id", p.id); put("wiki_page", ApiJson.encodeToJsonElement(WikiNode.serializer(), p.node)) })
    private fun nodes(list: List<WikiPage>) = many(WikiNode.serializer(), list.map { it.node })

    @Synchronized
    override fun handle(call: DemoBackend.Call): DemoBackend.Reply? {
        if (call.match("GET", "wiki/pages") != null) {
            val area = call.query["area"] ?: "wiki"
            return nodes(pages.filter { live(it) && it.area.wire == area && !it.template }.sortedWith(compareBy({ it.parentId ?: "" }, { it.position })))
        }
        if (call.match("POST", "wiki/pages") != null) {
            val f = call.fields
            val title = f.text("title")?.trim().orEmpty().ifEmpty { "Untitled" }
            val parent = f.text("parent_id")?.also { if (!live(pages[idx(it)])) problem(422, "page_in_trash", "That page is in the trash.") }
            val area = if (parent != null) pages[idx(parent)].area else if (f.text("area") == "pages") WikiArea.Pages else WikiArea.Wiki
            val now = world.nowIso()
            val created = WikiPage("wp-${serial.incrementAndGet()}", parent, title, f.text("icon").orEmpty(), f.text("body_html").orEmpty(), pages.count { it.parentId == parent && it.area == area && live(it) }, 1, me, me, now, now, area = area, template = f.flag("template") == true, kind = f.text("kind") ?: "page")
            pages += created
            announce("wiki_page.created", created)
            return one(WikiPage.serializer(), full(created), 201)
        }
        call.match("GET", "wiki/pages/*")?.let { id -> return one(WikiPage.serializer(), full(pages[idx(id[0])])) }
        call.match("PATCH", "wiki/pages/*")?.let { id ->
            val i = idx(id[0]); val f = call.fields; var p = pages[i]
            if (!live(p)) problem(422, "page_in_trash", "That page is in the trash.")
            val sent = (f["version"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
            if (sent != null && sent != p.version) problem(409, "page_changed", "Someone changed this page since you opened it.")
            if ("title" in f) p = p.copy(title = f.text("title").orEmpty().trim().ifEmpty { "Untitled" })
            if ("icon" in f) p = p.copy(icon = f.text("icon").orEmpty())
            if ("body_html" in f) p = p.copy(bodyHtml = f.text("body_html").orEmpty())
            f.flag("verified")?.let { on -> p = p.copy(verification = if (on) WikiVerification(me, world.nowIso(), f.text("verified_days")?.toLongOrNull()?.let { world.iso(-it * 24.0) }, false) else null) }
            p = p.copy(version = p.version + 1, updatedBy = me, updatedAt = world.nowIso())
            pages[i] = p
            announce("wiki_page.updated", p)
            return one(WikiPage.serializer(), full(p))
        }
        call.match("POST", "wiki/pages/*/move")?.let { id ->
            val i = idx(id[0]); val f = call.fields; var p = pages[i]
            val parent = f.text("parent_id")
            if (parent != null && (parent == p.id || descendants(p.id).any { it.id == parent })) problem(422, "validation_failed", "A page cannot go inside itself.")
            p = p.copy(parentId = parent, position = (f["position"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: p.position, area = if (parent != null) pages[idx(parent)].area else if (f.text("area") == "pages") WikiArea.Pages else p.area)
            pages[i] = p
            descendants(p.id).forEach { d -> pages[idx(d.id)] = pages[idx(d.id)].copy(area = p.area) }
            announce("wiki_page.moved", p)
            return one(WikiPage.serializer(), full(p))
        }
        call.match("POST", "wiki/pages/*/trash")?.let { id ->
            val i = idx(id[0]); val now = world.nowIso()
            val gone = listOf(pages[i]) + descendants(id[0])
            gone.forEach { g -> val k = idx(g.id); pages[k] = pages[k].copy(deletedAt = now, deletedBy = me) }
            favorites.removeAll(gone.map { it.id }.toSet())
            backend.publish("wiki_page.deleted", buildJsonObject { put("wiki_page_id", id[0]) })
            return one(WikiPage.serializer(), full(pages[i]))
        }
        call.match("POST", "wiki/pages/*/restore")?.let { id ->
            val i = idx(id[0])
            val ids = listOf(id[0]) + descendants(id[0]).map { it.id }
            ids.forEach { k -> val j = idx(k); pages[j] = pages[j].copy(deletedAt = null, deletedBy = null) }
            announce("wiki_page.restored", pages[i])
            return one(WikiPage.serializer(), full(pages[i]))
        }
        call.match("DELETE", "wiki/pages/*")?.let { id ->
            val i = idx(id[0]); if (live(pages[i])) problem(422, "validation_failed", "Move the page to the trash first.")
            val ids = (listOf(id[0]) + descendants(id[0]).map { it.id }).toSet()
            pages.removeAll { it.id in ids }; threads.removeAll { it.pageId in ids }
            return noContent
        }
        if (call.match("GET", "wiki/trash") != null) {
            val area = call.query["area"] ?: "wiki"
            val rows = pages.filter { !live(it) && it.area.wire == area && (it.parentId == null || pages.firstOrNull { p -> p.id == it.parentId }?.let(::live) == true) }
                .map { WikiTrashedPage(it.id, it.parentId, it.title, it.icon, it.deletedAt.orEmpty(), it.deletedBy, world.iso(-24.0 * 29), descendants(it.id).size, refs(full(it).breadcrumbs.let { b -> b.mapNotNull { r -> pages.firstOrNull { p -> p.id == r.id } } }), it.createdBy?.id, it.area) }
            return many(WikiTrashedPage.serializer(), rows)
        }
        if (call.match("GET", "wiki/favorites") != null) return nodes(favorites.mapNotNull { id -> pages.firstOrNull { it.id == id && live(it) } })
        if (call.match("PUT", "wiki/favorites") != null) {
            favorites = (call.fields.texts("page_ids") ?: problem(422, "validation_failed", "page_ids is required.")).filter { id -> pages.any { it.id == id && live(it) } }.toMutableList()
            return nodes(favorites.mapNotNull { id -> pages.firstOrNull { it.id == id } })
        }
        if (call.match("GET", "wiki/templates") != null) return nodes(pages.filter { it.template && live(it) })
        call.match("POST", "wiki/pages/*/duplicate")?.let { id ->
            val src = pages[idx(id[0])]; val now = world.nowIso()
            val copy = src.copy(id = "wp-${serial.incrementAndGet()}", title = call.fields.text("title")?.takeIf { it.isNotBlank() } ?: (src.title + " (copy)"), version = 1, createdAt = now, updatedAt = now, createdBy = me, updatedBy = me)
            pages += copy
            announce("wiki_page.created", copy)
            return one(WikiPage.serializer(), full(copy), 201)
        }
        if (call.match("POST", "wiki/daily") != null) {
            val date = call.fields.text("date") ?: problem(422, "validation_failed", "A date is required.")
            pages.firstOrNull { it.journal && it.dailyDate == date }?.let { return one(WikiPage.serializer(), full(it)) }
            val now = world.nowIso()
            val created = WikiPage("wp-${serial.incrementAndGet()}", null, call.fields.text("title") ?: date, "", "", pages.size, 1, me, me, now, now, journal = true, dailyDate = date, area = if (call.fields.text("area") == "pages") WikiArea.Pages else WikiArea.Wiki)
            pages += created
            announce("wiki_page.created", created)
            return one(WikiPage.serializer(), full(created), 201)
        }
        if (call.match("GET", "wiki/search") != null) {
            val q = call.query["q"].orEmpty().trim()
            val area = call.query["area"]
            val hits = if (q.isEmpty()) emptyList() else pages.filter { live(it) && !it.template && (area == null || it.area.wire == area) && (it.title.contains(q, true) || it.bodyHtml.contains(q, true)) }.take(30)
                .map { WikiSearchHit(it.id, it.parentId, it.title, it.icon, it.bodyHtml.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(120), full(it).breadcrumbs, it.updatedAt, it.area) }
            return many(WikiSearchHit.serializer(), hits)
        }
        call.match("GET", "wiki/pages/*/revisions")?.let { id -> idx(id[0]); return many(WikiRevision.serializer(), emptyList()) }
        call.match("GET", "wiki/pages/*/comments")?.let { id -> idx(id[0]); return one(WikiComments.serializer(), WikiComments(threads.filter { it.pageId == id[0] }, id[0] in following)) }
        call.match("POST", "wiki/pages/*/comments")?.let { id ->
            idx(id[0]); val f = call.fields
            val html = f.text("body_html").orEmpty()
            if (html.replace(Regex("<[^>]*>"), "").isBlank()) problem(422, "validation_failed", "A comment needs some text.")
            val comment = WikiComment("wcm-${serial.incrementAndGet()}", "", me, html, emptyList(), world.nowIso())
            val tid = f.text("thread_id")
            if (tid != null) {
                val t = threads.indexOfFirst { it.id == tid && it.pageId == id[0] }.also { if (it < 0) problem(404, "not_found", "That thread does not exist.") }
                threads[t] = threads[t].copy(comments = threads[t].comments + comment.copy(threadId = tid))
                return one(WikiThread.serializer(), threads[t], 201)
            }
            val thread = WikiThread("wth-${serial.incrementAndGet()}", id[0], "", false, world.nowIso(), comments = listOf(comment))
            threads += thread.copy(comments = listOf(comment.copy(threadId = thread.id)))
            return one(WikiThread.serializer(), threads.last(), 201)
        }
        call.match("POST", "wiki/threads/*/resolve")?.let { id ->
            val t = threads.indexOfFirst { it.id == id[0] }.also { if (it < 0) problem(404, "not_found", "That thread does not exist.") }
            val resolved = call.fields.flag("resolved") ?: true
            threads[t] = threads[t].copy(resolvedAt = if (resolved) world.nowIso() else null, resolvedBy = if (resolved) me else null)
            return one(WikiThread.serializer(), threads[t])
        }
        call.match("DELETE", "wiki/comments/*")?.let { id ->
            val t = threads.indexOfFirst { th -> th.comments.any { it.id == id[0] } }.also { if (it < 0) problem(404, "not_found", "That comment does not exist.") }
            val rest = threads[t].comments.filter { it.id != id[0] }
            if (rest.isEmpty()) threads.removeAt(t) else threads[t] = threads[t].copy(comments = rest)
            return noContent
        }
        call.match("PUT", "wiki/pages/*/follow")?.let { id ->
            idx(id[0]); val on = call.fields.flag("following") ?: true
            if (on) following += id[0] else following -= id[0]
            return one(WikiFollowing.serializer(), WikiFollowing(on))
        }
        if (call.match("POST", "kb/articles/from-wiki") != null) {
            val p = pages[idx(call.fields.text("page_id") ?: problem(422, "validation_failed", "page_id is required."))]
            return one(KbFromWiki.serializer(), KbFromWiki(publishToHelpCenter(p.title, p.bodyHtml), 0), 201)
        }
        return null
    }
}
