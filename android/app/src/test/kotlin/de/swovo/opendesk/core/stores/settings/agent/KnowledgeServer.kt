package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.Huma
import de.swovo.opendesk.core.stores.settings.K
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The knowledge sources of the model server, written from `internal/ai/knowledge/api.go` and `knowledge.go` (the rules are this model's own copy): list 98 (viewer, `?kind` website|file|snippet, newest first,
 * NOT paged: `{data}`), create 117 / `create` 440 (admin; huma `CreateInput` 55: `kind` website|snippet, name <= 100, `website` url 1..2000, `max_pages` 1..500, include and exclude <= 20, `recrawl` off|weekly; snippet
 * question 3..300 and answer 1..4000 CHARACTERS), `siteURL` 312 (a URL without a scheme gets `https://`; https only; a public host: here a private literal or name is `422`), `prefixes` 333, `website` 363 (max_pages 100 and
 * recrawl weekly when left out), `snippet` 390 (the question is `cleanLine`: cut at 300), `cleanName` 281; update 173 / 640 (a website source takes `website`, a snippet source `snippet`: the other is `422`; a PATCH's
 * include and exclude replace the whole list; a changed crawl setting sets the status to pending again), sync 206 / 828 (`409 knowledge_syncing` while pending or syncing), delete 191 (204), docs 222 / 857
 * (`{data, next_cursor}`, `limit`), delete doc 239 (204). Limits: 50 sources (`422 knowledge_limit`).
 */
class KnowledgeServer(desk: Desk) {
    @Volatile var role = "admin"
    val sources = LinkedHashMap<String, JsonObject>()
    val docs = HashMap<String, MutableList<JsonObject>>()
    val writes = mutableListOf<String>()
    @Volatile var failNext: Pair<Int, String>? = null
    /** The docs read of this page (1 based) answers `500`. */
    @Volatile var docsFailOnPage = 0
    @Volatile var docsDelayMs = 0L
    private var next = 100

    init { desk.fallback { r -> handle(r) } }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun rune(s: String) = s.codePointCount(0, s.length)

    fun seedWebsite(id: String, name: String, url: String = "https://example.com/", status: String = "ready", error: String? = null, enabled: Boolean = true, include: List<String> = emptyList(), exclude: List<String> = emptyList()): JsonObject {
        val o = buildJsonObject {
            put("id", id); put("kind", "website"); put("name", name); put("status", status); put("error", error?.let { JsonPrimitive(it) } ?: JsonNull); put("enabled", enabled)
            put("website", buildJsonObject { put("url", url); put("max_pages", 100); put("include", JsonArray(include.map { JsonPrimitive(it) })); put("exclude", JsonArray(exclude.map { JsonPrimitive(it) })); put("recrawl", "weekly") })
            put("doc_count", 0); put("char_count", 0); put("last_synced_at", "2026-01-01T00:00:00Z"); put("created_at", "2026-01-01T00:00:00Z"); put("updated_at", "2026-01-01T00:00:00Z")
        }
        sources[id] = o
        return o
    }

    fun seedSnippet(id: String, question: String = "How do refunds work?", answer: String = "Within 14 days.", name: String = question): JsonObject {
        val o = buildJsonObject {
            put("id", id); put("kind", "snippet"); put("name", name); put("status", "ready"); put("error", JsonNull); put("enabled", true)
            put("snippet", buildJsonObject { put("question", question); put("answer", answer) }); put("doc_count", 1); put("char_count", answer.length); put("last_synced_at", "2026-01-01T00:00:00Z")
            put("created_at", "2026-01-01T00:00:00Z"); put("updated_at", "2026-01-01T00:00:00Z")
        }
        sources[id] = o
        return o
    }

    fun seedFile(id: String, name: String = "guide.pdf"): JsonObject {
        val o = buildJsonObject {
            put("id", id); put("kind", "file"); put("name", name); put("status", "ready"); put("error", JsonNull); put("enabled", true)
            put("file", buildJsonObject { put("filename", name); put("content_type", "application/pdf"); put("size_bytes", 1000) }); put("doc_count", 1); put("char_count", 10); put("last_synced_at", "2026-01-01T00:00:00Z")
            put("created_at", "2026-01-01T00:00:00Z"); put("updated_at", "2026-01-01T00:00:00Z")
        }
        sources[id] = o
        return o
    }

    fun seedDocs(sourceId: String, count: Int) { docs[sourceId] = (1..count).map { buildJsonObject { put("id", "d$sourceId-$it"); put("title", "Page $it"); put("url", "https://example.com/p$it"); put("chars", 100); put("updated_at", "2026-01-01T00:00:00Z") } }.toMutableList() }

    private fun handle(r: RecordedRequest): MockResponse? {
        val parts = r.url.encodedPath.removePrefix("/v1/").split('/')
        if (parts.size < 2 || parts[0] != "ai" || parts[1] != "knowledge") return null
        if (r.method != "GET" && role != "admin") return Answers.forbidden()
        if (role == "none") return Answers.forbidden()
        val tail = parts.drop(2)
        return when {
            tail.isEmpty() && r.method == "GET" -> list(r.url.queryParameter("kind").orEmpty())
            tail.isEmpty() && r.method == "POST" -> create(Answers.parse(r.bodyText))
            tail.size == 1 && r.method == "GET" -> sources[tail[0]]?.let { Answers.one(200, it) } ?: Answers.notFound("Knowledge source")
            tail.size == 1 && r.method == "PATCH" -> update(tail[0], Answers.parse(r.bodyText))
            tail.size == 1 && r.method == "DELETE" -> delete(tail[0])
            tail.size == 2 && tail[1] == "sync" && r.method == "POST" -> sync(tail[0])
            tail.size == 2 && tail[1] == "docs" && r.method == "GET" -> docsPage(tail[0], r.url.queryParameter("cursor"), r.url.queryParameter("limit")?.toIntOrNull() ?: 50)
            tail.size == 3 && tail[1] == "docs" && r.method == "DELETE" -> deleteDoc(tail[0], tail[2])
            else -> null
        }
    }

    private fun list(kind: String): MockResponse {
        if (kind != "" && kind !in listOf("website", "file", "snippet")) return Answers.invalid("kind must be website, file or snippet")
        val rows = sources.values.filter { kind == "" || str(it, "kind") == kind }.reversed()
        return Answers.one(200, buildJsonObject { put("data", JsonArray(rows)) })
    }

    // ---- the server's own rules ----

    private fun cleanName(s: String): Pair<String?, String> {
        val m = s.map { if (Character.getType(it) == Character.CONTROL.toInt() || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it }.joinToString("")
        val n = m.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return when { n.isEmpty() -> null to "name is required"; rune(n) > 100 -> null to "name can be at most 100 characters"; else -> n to "" }
    }

    private fun cleanLine(s: String): String {
        val m = s.map { if (Character.getType(it) == Character.CONTROL.toInt() || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it }.joinToString("")
        val n = m.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return if (rune(n) > 300) n.substring(0, n.offsetByCodePoints(0, 300)).trim() else n
    }

    private fun siteUrl(raw: String): Pair<String?, String> {
        var t = raw.trim()
        if ("://" !in t) t = "https://$t"
        val u = runCatching { java.net.URI(t) }.getOrNull()
        val host = u?.host?.lowercase()
        if (u == null || host.isNullOrEmpty() || u.userInfo != null) return null to "website.url: Enter a full URL starting with https://."
        if (u.scheme != "https") return null to "website.url: The URL must use https://."
        if (host == "localhost" || host.endsWith(".internal") || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.") || Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host) || host == "::1") {
            return null to "website.url: The URL must point to a public internet address."
        }
        return "https://$host${u.rawPath.orEmpty()}${u.rawQuery?.let { "?$it" } ?: ""}" to ""
    }

    private fun prefixes(field: String, list: List<String>): Pair<List<String>?, String> {
        if (list.size > 20) return null to "website.$field can have at most 20 prefixes"
        val out = mutableListOf<String>()
        for (raw in list) {
            var p = raw.trim()
            if (p.isEmpty()) continue
            runCatching { java.net.URI(p) }.getOrNull()?.let { if (it.host != null) p = it.rawPath.orEmpty() }
            if (!p.startsWith("/")) p = "/$p"
            if (rune(p) > 200 || p.any { it.isWhitespace() } || '?' in p || '#' in p) return null to "website.$field must be URL paths such as /docs"
            if (p !in out) out += p
        }
        return out to ""
    }

    private val websiteSchema = mapOf("url" to K.Str(max = 2000, min = 1), "max_pages" to K.Num(1, 500), "include" to K.Arr(20, K.Str()), "exclude" to K.Arr(20, K.Str()), "recrawl" to K.Str(enum = listOf("off", "weekly")))
    private val snippetSchema = mapOf("question" to K.Str(max = 300, min = 3), "answer" to K.Str(max = 4000, min = 1))
    private val createSchema = mapOf("kind" to K.Str(enum = listOf("website", "snippet")), "name" to K.Str(max = 100), "website" to K.Opt(K.Obj(websiteSchema)), "snippet" to K.Opt(K.Obj(snippetSchema)))
    private val patchSchema = mapOf(
        "name" to K.Opt(K.Str(max = 100)), "enabled" to K.Opt(K.Bool),
        "website" to K.Opt(K.Obj(mapOf("url" to K.Opt(K.Str(max = 2000)), "max_pages" to K.Opt(K.Num(1, 500)), "include" to K.Arr(20, K.Str()), "exclude" to K.Arr(20, K.Str()), "recrawl" to K.Opt(K.Str(enum = listOf("off", "weekly")))))),
        "snippet" to K.Opt(K.Obj(mapOf("question" to K.Opt(K.Str(max = 300, min = 3)), "answer" to K.Opt(K.Str(max = 4000, min = 1))))),
    )

    private fun create(body: JsonObject): MockResponse {
        Huma.problem(body, createSchema)?.let { return Answers.invalid(it) }
        if ("kind" !in body) return Answers.invalid("expected required property kind to be present")
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        if (sources.size >= 50) return Answers.problem(422, "knowledge_limit", "A workspace can have at most 50 knowledge sources.")
        val id = "s${++next}"
        val kind = str(body, "kind")!!
        var name = str(body, "name")?.takeIf { it.isNotBlank() }?.let { cleanName(it).let { p -> p.first ?: return Answers.invalid(p.second) } }
        val o: JsonObject
        if (kind == "website") {
            val w = body["website"] as? JsonObject ?: return Answers.invalid("a website source needs website (and no snippet)")
            if (body["snippet"] != null) return Answers.invalid("a website source needs website (and no snippet)")
            val url = siteUrl(str(w, "url") ?: "").let { it.first ?: return Answers.invalid(it.second) }
            val inc = prefixes("include", (w["include"] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }).let { it.first ?: return Answers.invalid(it.second) }
            val exc = prefixes("exclude", (w["exclude"] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }).let { it.first ?: return Answers.invalid(it.second) }
            name = name ?: java.net.URI(url).host
            o = buildJsonObject {
                put("id", id); put("kind", kind); put("name", name!!); put("status", "pending"); put("error", JsonNull); put("enabled", true)
                put("website", buildJsonObject { put("url", url); put("max_pages", (w["max_pages"] as? JsonPrimitive)?.content?.toInt() ?: 100); put("include", JsonArray(inc.map { JsonPrimitive(it) })); put("exclude", JsonArray(exc.map { JsonPrimitive(it) })); put("recrawl", str(w, "recrawl") ?: "weekly") })
                put("doc_count", 0); put("char_count", 0); put("last_synced_at", JsonNull); put("created_at", "2026-01-02T00:00:00Z"); put("updated_at", "2026-01-02T00:00:00Z")
            }
        } else {
            val sn = body["snippet"] as? JsonObject ?: return Answers.invalid("a snippet source needs snippet (and no website)")
            if (body["website"] != null) return Answers.invalid("a snippet source needs snippet (and no website)")
            val q = cleanLine(str(sn, "question") ?: "")
            if (rune(q) < 3) return Answers.invalid("snippet.question must be 3 to 300 characters")
            val a = (str(sn, "answer") ?: "").replace("\r\n", "\n").trim()
            if (rune(a) < 1 || rune(a) > 4000) return Answers.invalid("snippet.answer must be 1 to 4,000 characters")
            name = name ?: q
            o = buildJsonObject {
                put("id", id); put("kind", kind); put("name", name!!); put("status", "ready"); put("error", JsonNull); put("enabled", true)
                put("snippet", buildJsonObject { put("question", q); put("answer", a) }); put("doc_count", 1); put("char_count", a.length); put("last_synced_at", "2026-01-02T00:00:00Z")
                put("created_at", "2026-01-02T00:00:00Z"); put("updated_at", "2026-01-02T00:00:00Z")
            }
        }
        sources[id] = o
        writes += "POST ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(201, o)
    }

    private fun update(id: String, body: JsonObject): MockResponse {
        Huma.problem(body, patchSchema)?.let { return Answers.invalid(it) }
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val cur = sources[id] ?: return Answers.notFound("Knowledge source")
        val m = cur.toMutableMap()
        str(body, "name")?.let { n -> m["name"] = JsonPrimitive(cleanName(n).let { it.first ?: return Answers.invalid(it.second) }) }
        (body["enabled"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { m["enabled"] = it }
        (body["website"] as? JsonObject)?.let { w ->
            val site = (cur["website"] as? JsonObject) ?: return Answers.invalid("website can only be changed on a website source")
            val s = site.toMutableMap()
            str(w, "url")?.let { u -> s["url"] = JsonPrimitive(siteUrl(u).let { it.first ?: return Answers.invalid(it.second) }) }
            (w["max_pages"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { s["max_pages"] = it }
            str(w, "recrawl")?.let { s["recrawl"] = JsonPrimitive(it) }
            (w["include"] as? JsonArray)?.let { l -> s["include"] = JsonArray(prefixes("include", l.map { (it as JsonPrimitive).content }).let { it.first ?: return Answers.invalid(it.second) }.map { JsonPrimitive(it) }) }
            (w["exclude"] as? JsonArray)?.let { l -> s["exclude"] = JsonArray(prefixes("exclude", l.map { (it as JsonPrimitive).content }).let { it.first ?: return Answers.invalid(it.second) }.map { JsonPrimitive(it) }) }
            if (JsonObject(s) != site && (s.filterKeys { it != "recrawl" } != site.filterKeys { it != "recrawl" })) m["status"] = JsonPrimitive("pending")
            m["website"] = JsonObject(s)
        }
        (body["snippet"] as? JsonObject)?.let { sn ->
            val cs = (cur["snippet"] as? JsonObject) ?: return Answers.invalid("snippet can only be changed on a snippet source")
            val s = cs.toMutableMap()
            str(sn, "question")?.let { q -> val c = cleanLine(q); if (rune(c) < 3) return Answers.invalid("snippet.question must be 3 to 300 characters"); s["question"] = JsonPrimitive(c) }
            str(sn, "answer")?.let { a -> val t = a.replace("\r\n", "\n").trim(); if (rune(t) < 1 || rune(t) > 4000) return Answers.invalid("snippet.answer must be 1 to 4,000 characters"); s["answer"] = JsonPrimitive(t) }
            m["snippet"] = JsonObject(s)
        }
        sources[id] = JsonObject(m)
        writes += "PATCH $id ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(200, sources.getValue(id))
    }

    private fun delete(id: String): MockResponse {
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        if (sources.remove(id) == null) return Answers.notFound("Knowledge source")
        writes += "DELETE $id"
        return Answers.empty204()
    }

    private fun sync(id: String): MockResponse {
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val cur = sources[id] ?: return Answers.notFound("Knowledge source")
        if (str(cur, "status") == "pending" || str(cur, "status") == "syncing") return Answers.problem(409, "knowledge_syncing", "This source is already syncing.")
        sources[id] = JsonObject(cur + ("status" to JsonPrimitive("pending")))
        writes += "SYNC $id"
        return Answers.one(200, sources.getValue(id))
    }

    private fun docsPage(id: String, cursor: String?, limit: Int): MockResponse {
        if (docsDelayMs > 0) Thread.sleep(docsDelayMs)
        if (id !in sources) return Answers.notFound("Knowledge source")
        val all = docs[id].orEmpty()
        val from = cursor?.toIntOrNull() ?: 0
        val page = from / limit + 1
        if (docsFailOnPage == page) return Answers.problem(500, "internal", "boom")
        val rows = all.drop(from).take(limit)
        val nextCursor = if (from + limit < all.size) JsonPrimitive((from + limit).toString()) else JsonNull
        return Answers.one(200, buildJsonObject { put("data", JsonArray(rows)); put("next_cursor", nextCursor) })
    }

    private fun deleteDoc(id: String, docId: String): MockResponse {
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        if (id !in sources) return Answers.notFound("Knowledge source")
        if (docs[id]?.removeAll { str(it, "id") == docId } != true) return Answers.notFound("Document")
        writes += "DELDOC $id $docId"
        return Answers.empty204()
    }

    fun bodyOf(prefix: String): JsonObject = Answers.parse(writes.last { it.startsWith(prefix) }.substringAfter(' ').let { if (prefix.startsWith("PATCH")) it.substringAfter(' ') else it })
}
