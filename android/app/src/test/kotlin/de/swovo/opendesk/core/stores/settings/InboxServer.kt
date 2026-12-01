package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.stores.Desk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * A stand-in for the Inbox settings endpoints, written from the Go handlers and used by every Inbox store test (lesson 36: the tests model the server
 * where the bug is about the server). What it copies, with the handler it comes from:
 *
 * - `internal/helpdesk/resources/labels.go` (tags: `tagBody` 104, `apply` 120, `cleanScopes` 71, `tagNameTaken` 90, create 376, update 429, delete 488, merge 515,
 *   reorder 596 + `reorder` 640; tag groups: `tagGroupBody` 700, `apply` 706, create 795 (at most `MaxTagGroups` 50), reorder 933), `domain/labels.go` (colours, scopes, `CleanTagName`).
 * - `internal/helpdesk/resources/fields.go` (`fieldCreateBody` 31, `fieldPatchBody` 42, `cleanOptions` 61, create 196, update 289, delete 365, reorder 396).
 * - `internal/helpdesk/resources/settings.go` (`slaPolicyWriteBody` 42, `apply` 52, list 206, create 234, update 283, delete 323; automations `automationWriteBody` 130, `apply` 138,
 *   list 367, create 387, update 435, delete 474).
 * - `internal/helpdesk/resources/routing.go` (`assignmentPatch` 42, update 147, `replaceRules` 318, `triagePatch` 62, update 220, `BusinessHoursBody` 70, update 285) with
 *   `hd/hours.go` `ValidateBusinessHours` and `hd/automation.go` `ValidateActionTrigger`, `UsesCallFields`.
 *
 * huma rejects a body with a key the struct does not have (`additionalProperties: false`), a value of another JSON type, an enum value that is not listed
 * and a length or number out of the tag's range: all `422 validation_failed`. A `Nullable` key present with `null` clears; an absent key leaves the value.
 * The list endpoints answer `{"data": [...], "next_cursor": null}`, a delete answers `204` with no body.
 */
class InboxServer(desk: Desk, val teams: MutableSet<String> = mutableSetOf("team1")) {
    val tags = LinkedHashMap<String, JsonObject>()
    val groups = LinkedHashMap<String, JsonObject>()
    val fields = LinkedHashMap<String, JsonObject>()
    val sla = LinkedHashMap<String, JsonObject>()
    val automations = LinkedHashMap<String, JsonObject>()
    var assignment: JsonObject = buildJsonObject {
        put("mode", "none"); put("rules", JsonArray(emptyList())); put("auto_away_minutes", 0); put("new_ticket_notify", "auto"); put("followup_keeps_assignee", false); put("chat_mode", "none"); put("chat_skill_id", JsonNull)
    }
    var triage: JsonObject = buildJsonObject {
        put("auto_triage", false); put("fields", JsonArray(listOf("priority", "severity", "labels").map { JsonPrimitive(it) })); put("assign_after_triage", false); put("threshold", 0.8)
        put("engine", buildJsonObject { put("provider", "none"); put("model", ""); put("connected", false) }); put("available", true)
    }
    var hours: JsonObject = buildJsonObject {
        put("enabled", false); put("timezone", "UTC")
        put("schedule", buildJsonObject { for (d in listOf("mon", "tue", "wed", "thu", "fri")) put(d, JsonArray(listOf(buildJsonObject { put("start", "09:00"); put("end", "17:00") }))); put("sat", JsonArray(emptyList())); put("sun", JsonArray(emptyList())) })
        put("holidays", JsonArray(emptyList()))
    }
    val mailboxes = mutableSetOf("m1")
    private var next = 100
    private fun newId(prefix: String) = "$prefix${++next}"
    /** Every request the server accepted past validation, as `METHOD path body`, in order. */
    val writes = mutableListOf<String>()
    /** Makes the next write answer with this status (and code), once; for a refusal the store must show. */
    @Volatile var failNext: Pair<Int, String>? = null

    init { desk.fallback { r -> handle(r) } }

    // ---- shapes ----
    private val colors = listOf("gray", "red", "orange", "amber", "yellow", "lime", "green", "teal", "cyan", "blue", "indigo", "violet", "purple", "pink", "rose")
    private val scopes = listOf("tickets", "contacts", "companies")
    private val tagChars = Regex("""^[\p{L}\p{N} _.:/&+#-]+$""")
    private val priorities = listOf("low", "normal", "high", "urgent")
    private val fieldTypes = listOf("text", "long_text", "number", "select", "multi_select", "date", "checkbox", "url", "email", "user")

    private sealed interface K {
        data class Str(val max: Int = Int.MAX_VALUE, val enum: List<String>? = null) : K
        data class Num(val min: Int = Int.MIN_VALUE, val max: Int = Int.MAX_VALUE) : K
        data object Bool : K
        data class Real(val min: Double, val max: Double) : K
        data class Arr(val max: Int, val enum: List<String>? = null, val objects: Boolean = false) : K
        data class Nullable(val of: K) : K
    }

    private fun problem(code: Int, kind: String, detail: String) = json(code, """{"code":"$kind","detail":${JsonPrimitive(detail)}}""")
    private fun invalid(detail: String) = problem(422, "validation_failed", detail)
    private fun conflict(detail: String) = problem(409, "conflict", detail)
    private fun notFound(what: String) = problem(404, "not_found", "$what not found")
    private fun page(items: Collection<JsonObject>) = json(body = Json.encodeToString(JsonObject.serializer(), buildJsonObject { put("data", JsonArray(items.toList())); put("next_cursor", JsonNull) }))
    private fun one(code: Int, o: JsonObject) = json(code, Json.encodeToString(JsonObject.serializer(), o))

    /** huma's body validation: unknown keys, JSON types, enums, ranges. Null is the problem line, or the response to give. */
    private fun validate(body: JsonObject, schema: Map<String, K>): MockResponse? {
        for ((key, value) in body) {
            val kind = schema[key] ?: return invalid("unexpected property $key")
            check(key, value, kind)?.let { return invalid(it) }
        }
        return null
    }

    private fun check(key: String, v: JsonElement, kind: K): String? = when (kind) {
        is K.Nullable -> if (v is JsonNull) null else check(key, v, kind.of)
        is K.Real -> if (v !is JsonPrimitive || v.isString || v.doubleOrNull == null) "expected number for $key" else if (v.doubleOrNull!! < kind.min || v.doubleOrNull!! > kind.max) "$key out of range" else null
        is K.Str -> if (v !is JsonPrimitive || !v.isString) "expected string for $key" else if (v.content.length > kind.max) "$key is too long" else if (kind.enum != null && v.content !in kind.enum) "$key must be one of ${kind.enum}" else null
        is K.Num -> if (v !is JsonPrimitive || v.isString || v.intOrNull == null) "expected integer for $key" else if (v.intOrNull!! < kind.min || v.intOrNull!! > kind.max) "$key out of range" else null
        K.Bool -> if (v !is JsonPrimitive || v.isString || v.booleanOrNull == null) "expected boolean for $key" else null
        is K.Arr -> if (v !is JsonArray) "expected array for $key" else if (v.size > kind.max) "$key has too many items" else
            v.firstNotNullOfOrNull { e ->
                if (kind.objects) (if (e !is JsonObject) "expected object in $key" else null)
                else if (e !is JsonPrimitive || !e.isString) "expected string in $key" else if (kind.enum != null && e.content !in kind.enum) "$key must be one of ${kind.enum}" else null
            }
    }

    private fun clean(s: String) = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    private fun cleanName(field: String, s: String, max: Int): Pair<String?, MockResponse?> {
        val c = clean(s)
        return when {
            c.isEmpty() -> null to invalid("$field is required")
            c.length > max -> null to invalid("$field is too long")
            c.any { it.isISOControl() || it == '<' || it == '>' } -> null to invalid("$field contains characters that are not allowed")
            else -> c to null
        }
    }
    private fun cleanDescription(s: String, max: Int): Pair<String?, MockResponse?> {
        val c = clean(s)
        return when {
            c.length > max -> null to invalid("description is too long")
            c.any { it.isISOControl() || it == '<' || it == '>' } -> null to invalid("description contains characters that are not allowed")
            else -> c to null
        }
    }

    private fun body(r: RecordedRequest): JsonObject? = runCatching { Json.parseToJsonElement(r.bodyText).jsonObject }.getOrNull()
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
    private fun JsonObject.flag(k: String) = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    private fun JsonObject.with(vararg pairs: Pair<String, JsonElement>) = JsonObject(this + pairs)
    private fun JsonObject.sortedByPosition() = this

    private fun refused(): MockResponse? = failNext?.let { failNext = null; problem(it.first, it.second, "refused") }

    // ---- routing ----
    fun handle(r: RecordedRequest): MockResponse? {
        val path = r.url.encodedPath.removePrefix("/v1/").split('/')
        val m = r.method
        return when (path.firstOrNull()) {
            "tags" -> when {
                path.size == 1 && m == "GET" -> page(tagOrder())
                path.size == 1 && m == "POST" -> createTag(r)
                path == listOf("tags", "reorder") && m == "POST" -> reorder(r, tags, "label", null)
                path.size == 2 && m == "GET" -> tags[path[1]]?.let { one(200, it) } ?: notFound("Label")
                path.size == 2 && m == "PATCH" -> updateTag(path[1], r)
                path.size == 2 && m == "DELETE" -> if (tags.remove(path[1]) != null) json(204, "") else notFound("Label")
                path.size == 3 && path[2] == "merge" && m == "POST" -> mergeTag(path[1], r)
                else -> null
            }
            "tag-groups" -> when {
                path.size == 1 && m == "GET" -> page(groups.values.sortedBy { it.int("position") }.map { g -> g.with("tag_count" to JsonPrimitive(tags.values.count { it.str("group_id") == g.str("id") })) })
                path.size == 1 && m == "POST" -> createGroup(r)
                path == listOf("tag-groups", "reorder") && m == "POST" -> reorder(r, groups, "label group", null)
                path.size == 2 && m == "PATCH" -> updateGroup(path[1], r)
                path.size == 2 && m == "DELETE" -> if (groups.remove(path[1]) != null) { tags.replaceAll { _, t -> if (t.str("group_id") == path[1]) t.with("group_id" to JsonNull) else t }; json(204, "") } else notFound("Label group")
                else -> null
            }
            "custom-fields" -> when {
                path.size == 1 && m == "GET" -> page(fields.values.filter { f -> r.url.queryParameter("entity").let { it == null || it.isEmpty() || f.str("entity") == it } }.sortedWith(compareBy({ listOf("ticket", "contact", "company").indexOf(it.str("entity")) }, { it.int("position") })))
                path.size == 1 && m == "POST" -> createField(r)
                path == listOf("custom-fields", "reorder") && m == "POST" -> reorderFields(r)
                path.size == 2 && m == "GET" -> fields[path[1]]?.let { one(200, it) } ?: notFound("Custom field")
                path.size == 2 && m == "PATCH" -> updateField(path[1], r)
                path.size == 2 && m == "DELETE" -> if (fields.remove(path[1]) != null) json(204, "") else notFound("Custom field")
                else -> null
            }
            "sla-policies" -> when {
                path.size == 1 && m == "GET" -> page(sla.values.sortedBy { it.int("position") })
                path.size == 1 && m == "POST" -> createSla(r)
                path.size == 2 && m == "GET" -> sla[path[1]]?.let { one(200, it) } ?: notFound("SLA policy")
                path.size == 2 && m == "PATCH" -> updateSla(path[1], r)
                path.size == 2 && m == "DELETE" -> if (sla.remove(path[1]) != null) json(204, "") else notFound("SLA policy")
                else -> null
            }
            "automations" -> when {
                path.size == 1 && m == "GET" -> page(automations.values.sortedBy { it.int("position") })
                path.size == 1 && m == "POST" -> createAutomation(r)
                path.size == 2 && m == "GET" -> automations[path[1]]?.let { one(200, it) } ?: notFound("Automation")
                path.size == 2 && m == "PATCH" -> updateAutomation(path[1], r)
                path.size == 2 && m == "DELETE" -> if (automations.remove(path[1]) != null) json(204, "") else notFound("Automation")
                else -> null
            }
            "assignment" -> when (m) { "GET" -> one(200, assignment); "PATCH" -> patchAssignment(r); else -> null }
            "triage" -> when (m) { "GET" -> one(200, triage); "PATCH" -> patchTriage(r); else -> null }
            "business-hours" -> when (m) { "GET" -> one(200, hours); "PUT" -> putHours(r); else -> null }
            else -> null
        }
    }

    private fun record(r: RecordedRequest) { writes += "${r.method} ${r.url.encodedPath} ${r.bodyText}" }

    // ---- labels (labels.go) ----
    private val tagSchema = mapOf(
        "name" to K.Str(100), "color" to K.Str(enum = colors), "description" to K.Str(300), "group_id" to K.Nullable(K.Str()), "position" to K.Num(0, 100_000),
        "archived" to K.Bool, "applies_to" to K.Arr(3),
    )

    /** `tagBody.apply` for the fields both create and update take. */
    private fun applyTag(b: JsonObject, row: MutableMap<String, JsonElement>): MockResponse? {
        b.str("name")?.let { n ->
            val c = clean(n)
            if (c.isEmpty()) return invalid("label name is required")
            if (c.length > 50) return invalid("label names must be 50 characters or less")
            if (!tagChars.matches(c)) return invalid("label names may contain letters, numbers, spaces and - _ . / : & + #")
            row["name"] = JsonPrimitive(c)
        }
        if ((row["name"] as? JsonPrimitive)?.content.isNullOrEmpty()) return invalid("name is required")
        b.str("description")?.let { d -> val (c, bad) = cleanDescription(d, 300); if (bad != null) return bad; row["description"] = JsonPrimitive(c) }
        if ("group_id" in b) {
            val g = b["group_id"]
            if (g is JsonNull || (g as JsonPrimitive).content.isBlank()) row["group_id"] = JsonNull
            else if (g.content !in groups) return invalid("label group not found in this workspace") else row["group_id"] = g
        }
        b.int("position")?.let { row["position"] = JsonPrimitive(it) }
        b.flag("archived")?.let { row["archived"] = JsonPrimitive(it) }
        b["applies_to"]?.let { a ->
            val list = (a as JsonArray).map { (it as JsonPrimitive).content.trim() }
            if (list.any { it !in scopes }) return invalid("applies_to may contain ${scopes.joinToString(", ")}")
            val out = list.distinct().sortedBy { scopes.indexOf(it) }
            if (out.isEmpty()) return invalid("applies_to needs at least one of ${scopes.joinToString(", ")}")
            row["applies_to"] = JsonArray(out.map { JsonPrimitive(it) })
        }
        return null
    }

    private fun nameTaken(name: String, except: String?) = tags.values.any { it.str("id") != except && it.str("name")!!.equals(name, ignoreCase = true) }

    private fun createTag(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        validate(b, tagSchema)?.let { return it }
        val row = mutableMapOf<String, JsonElement>("name" to JsonPrimitive(""), "color" to JsonPrimitive("gray"), "description" to JsonPrimitive(""), "group_id" to JsonNull, "position" to JsonPrimitive(0), "archived" to JsonPrimitive(false), "applies_to" to JsonArray(scopes.map { JsonPrimitive(it) }))
        applyTag(b, row)?.let { return it }
        if (nameTaken((row["name"] as JsonPrimitive).content, null)) return conflict("A label with this name already exists.")
        if (tags.size >= 1000) return invalid("a workspace can have at most 1000 labels")
        if ("position" !in b) row["position"] = JsonPrimitive((tags.values.maxOfOrNull { it.int("position")!! } ?: -1) + 1)
        val id = newId("t"); row["id"] = JsonPrimitive(id); row["usage"] = buildJsonObject { put("tickets", 0); put("contacts", 0); put("companies", 0) }
        return JsonObject(row).also { tags[id] = it; record(r) }.let { one(201, it) }
    }

    private fun updateTag(id: String, r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val cur = tags[id] ?: return notFound("Label")
        val b = body(r) ?: return invalid("body")
        validate(b, tagSchema)?.let { return it }
        val row = cur.toMutableMap()
        applyTag(b, row)?.let { return it }
        if (nameTaken((row["name"] as JsonPrimitive).content, id)) return conflict("A label with this name already exists.")
        return JsonObject(row).also { tags[id] = it; record(r) }.let { one(200, it) }
    }

    private fun mergeTag(id: String, r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        validate(b, mapOf("into" to K.Str()))?.let { return it }
        val into = b.str("into") ?: return invalid("into is required")
        if (into == id) return invalid("a label cannot be merged into itself")
        if (id !in tags) return notFound("Label")
        val dst = tags[into] ?: return invalid("into is not a label in this workspace")
        tags.remove(id); record(r)
        return one(200, dst)
    }

    /** `reorder` (labels.go 640): ids must not repeat and must all be this kind's; positions become the index of each. */
    private fun reorder(r: RecordedRequest, store: LinkedHashMap<String, JsonObject>, what: String, scope: ((JsonObject) -> Boolean)?): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        validate(b, mapOf("ids" to K.Arr(1000)))?.let { return it }
        val ids = (b["ids"] as? JsonArray)?.map { (it as JsonPrimitive).content } ?: return invalid("ids is required")
        if (ids.isEmpty()) return invalid("ids needs at least 1 item")
        if (ids.toSet().size != ids.size) return invalid("ids must not repeat")
        if (ids.any { id -> store[id]?.let { scope?.invoke(it) ?: true } != true }) return invalid("ids must all be ${what}s of this workspace")
        ids.forEachIndexed { i, id -> store[id] = store[id]!!.with("position" to JsonPrimitive(i)) }
        record(r)
        return page(if (store === tags) tagOrder() else store.values.sortedBy { it.int("position") })
    }

    /** `domain.TagOrder` (domain/tags.go 23): by the group's position (ungrouped last), then position, then name, then id. */
    private fun tagOrder(): List<JsonObject> = tags.values.sortedWith(
        compareBy<JsonObject>({ t -> t.str("group_id")?.let { groups[it]?.int("position") } ?: Int.MAX_VALUE }, { it.int("position") }, { it.str("name")!!.lowercase() }, { it.str("id") }),
    )

    // ---- label groups ----
    private val groupSchema = mapOf("name" to K.Str(100), "color" to K.Nullable(K.Str()), "exclusive" to K.Bool, "position" to K.Num(0, 100_000))

    private fun applyGroup(b: JsonObject, row: MutableMap<String, JsonElement>): MockResponse? {
        b.str("name")?.let { val (c, bad) = cleanName("name", it, 50); if (bad != null) return bad; row["name"] = JsonPrimitive(c) }
        if ((row["name"] as? JsonPrimitive)?.content.isNullOrEmpty()) return invalid("name is required")
        if ("color" in b) {
            val c = b["color"]
            if (c is JsonNull || (c as JsonPrimitive).content.isBlank()) row["color"] = JsonNull
            else if (c.content !in colors) return invalid("color must be one of ${colors.joinToString(", ")}") else row["color"] = c
        }
        b.flag("exclusive")?.let { row["exclusive"] = JsonPrimitive(it) }
        b.int("position")?.let { row["position"] = JsonPrimitive(it) }
        return null
    }

    private fun groupNameTaken(name: String, except: String?) = groups.values.any { it.str("id") != except && it.str("name")!!.equals(name, ignoreCase = true) }

    private fun createGroup(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        validate(b, groupSchema)?.let { return it }
        val row = mutableMapOf<String, JsonElement>("name" to JsonPrimitive(""), "color" to JsonNull, "exclusive" to JsonPrimitive(false), "position" to JsonPrimitive(0), "tag_count" to JsonPrimitive(0))
        applyGroup(b, row)?.let { return it }
        if (groupNameTaken((row["name"] as JsonPrimitive).content, null)) return conflict("A label group with this name already exists.")
        if (groups.size >= 50) return invalid("a workspace can have at most 50 label groups")
        if ("position" !in b) row["position"] = JsonPrimitive((groups.values.maxOfOrNull { it.int("position")!! } ?: -1) + 1)
        val id = newId("g"); row["id"] = JsonPrimitive(id)
        return JsonObject(row).also { groups[id] = it; record(r) }.let { one(201, it) }
    }

    private fun updateGroup(id: String, r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val cur = groups[id] ?: return notFound("Label group")
        val b = body(r) ?: return invalid("body")
        validate(b, groupSchema)?.let { return it }
        val row = cur.toMutableMap()
        applyGroup(b, row)?.let { return it }
        if (groupNameTaken((row["name"] as JsonPrimitive).content, id)) return conflict("A label group with this name already exists.")
        return JsonObject(row).also { groups[id] = it; record(r) }.let { one(200, it) }
    }

    // ---- custom fields (fields.go) ----
    private val optionId = Regex("^[a-z0-9_-]{1,40}$")
    private val fieldKey = Regex("^[a-z][a-z0-9_]{0,39}$")
    private val createSchema = mapOf(
        "entity" to K.Str(enum = listOf("ticket", "contact", "company")), "key" to K.Str(40), "name" to K.Str(100), "type" to K.Str(enum = fieldTypes), "options" to K.Arr(200, objects = true),
        "required_on_solve" to K.Bool, "description" to K.Str(300), "position" to K.Num(0, 100_000),
    )
    private val patchSchema = mapOf("name" to K.Str(100), "options" to K.Arr(200, objects = true), "required_on_solve" to K.Bool, "description" to K.Str(300), "position" to K.Num(0, 100_000), "archived" to K.Bool)

    private fun cleanOptions(type: String, raw: JsonArray): Pair<JsonArray?, MockResponse?> {
        if (type != "select" && type != "multi_select") return if (raw.isNotEmpty()) null to invalid("only select and multi_select fields have options") else JsonArray(emptyList()) to null
        val taken = mutableSetOf<String>(); val out = mutableListOf<JsonElement>()
        for (e in raw) {
            val o = e as JsonObject
            for ((k, v) in o) { val kind = mapOf("id" to K.Str(40), "label" to K.Str(60), "color" to K.Str(enum = colors))[k] ?: return null to invalid("unexpected property $k"); check(k, v, kind)?.let { return null to invalid(it) } }
            val (label, bad) = cleanName("option label", o.str("label") ?: "", 60); if (bad != null) return null to bad
            var id = o.str("id")?.trim().orEmpty()
            if (id.isEmpty()) { id = label!!.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "option" }; var i = 2; val base = id; while (id in taken) id = "$base-${i++}" }
            if (!optionId.matches(id)) return null to invalid("option ids may use up to 40 lowercase letters, digits, - and _")
            if (!taken.add(id)) return null to invalid("option id \"$id\" repeats")
            out += buildJsonObject { put("id", id); put("label", label!!); put("color", o.str("color")?.takeIf { it.isNotEmpty() } ?: "gray") }
        }
        return JsonArray(out) to null
    }

    private fun createField(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        validate(b, createSchema)?.let { return it }
        val entity = b.str("entity") ?: return invalid("entity must be one of ticket, contact, company")
        val type = b.str("type") ?: return invalid("type must be one of ${fieldTypes.joinToString(", ")}")
        val (name, nameBad) = cleanName("name", b.str("name") ?: "", 60); if (nameBad != null) return nameBad
        val (desc, descBad) = cleanDescription(b.str("description") ?: "", 300); if (descBad != null) return descBad
        val (opts, optBad) = cleanOptions(type, (b["options"] as? JsonArray) ?: JsonArray(emptyList())); if (optBad != null) return optBad
        if (b.flag("required_on_solve") == true && entity != "ticket") return invalid("required_on_solve applies to ticket fields only")
        var key = b.str("key")?.trim().orEmpty().ifEmpty { name!!.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').let { if (it.isEmpty() || it[0] !in 'a'..'z') "f_$it" else it }.take(36) }
        if (!fieldKey.matches(key)) return invalid("key must start with a letter and use up to 40 lowercase letters, digits and _")
        val inEntity = fields.values.filter { it.str("entity") == entity }
        if (inEntity.size >= 100) return invalid("a workspace can have at most 100 custom fields per entity")
        val base = key; var i = 2; while (inEntity.any { it.str("key") == key }) key = "${base}_${i++}"
        val id = newId("f")
        val row = buildJsonObject {
            put("id", id); put("entity", entity); put("key", key); put("name", name!!); put("type", type); put("options", opts!!)
            put("required_on_solve", b.flag("required_on_solve") ?: false); put("description", desc!!)
            put("position", b.int("position") ?: ((inEntity.maxOfOrNull { it.int("position")!! } ?: -1) + 1)); put("archived", false)
        }
        fields[id] = row; record(r)
        return one(201, row)
    }

    private fun updateField(id: String, r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val cur = fields[id] ?: return notFound("Custom field")
        val b = body(r) ?: return invalid("body")
        validate(b, patchSchema)?.let { return it }
        val row = cur.toMutableMap()
        b.str("name")?.let { val (c, bad) = cleanName("name", it, 60); if (bad != null) return bad; row["name"] = JsonPrimitive(c) }
        b.str("description")?.let { val (c, bad) = cleanDescription(it, 300); if (bad != null) return bad; row["description"] = JsonPrimitive(c) }
        (b["options"] as? JsonArray)?.let { val (o, bad) = cleanOptions(cur.str("type")!!, it); if (bad != null) return bad; row["options"] = o!! }
        b.flag("required_on_solve")?.let { if (it && cur.str("entity") != "ticket") return invalid("required_on_solve applies to ticket fields only"); row["required_on_solve"] = JsonPrimitive(it) }
        b.int("position")?.let { row["position"] = JsonPrimitive(it) }
        b.flag("archived")?.let { row["archived"] = JsonPrimitive(it) }
        return JsonObject(row).also { fields[id] = it; record(r) }.let { one(200, it) }
    }

    private fun reorderFields(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        validate(b, mapOf("entity" to K.Str(enum = listOf("ticket", "contact", "company")), "ids" to K.Arr(100)))?.let { return it }
        val entity = b.str("entity") ?: return invalid("entity is required")
        val ids = (b["ids"] as? JsonArray)?.map { (it as JsonPrimitive).content } ?: return invalid("ids is required")
        if (ids.isEmpty()) return invalid("ids needs at least 1 item")
        if (ids.toSet().size != ids.size) return invalid("ids must not repeat")
        if (ids.any { fields[it]?.str("entity") != entity }) return invalid("ids must all be fields of this workspace")
        ids.forEachIndexed { i, id -> fields[id] = fields[id]!!.with("position" to JsonPrimitive(i)) }
        record(r)
        return page(fields.values.filter { it.str("entity") == entity }.sortedBy { it.int("position") })
    }

    // ---- SLA policies (settings.go) ----
    private val slaSchema = mapOf(
        "name" to K.Str(200), "priority" to K.Nullable(K.Str()), "first_response_minutes" to K.Num(1, 525_600), "resolution_minutes" to K.Num(1, 525_600),
        "business_hours" to K.Bool, "enabled" to K.Bool, "position" to K.Num(0, 100_000), "team_id" to K.Nullable(K.Str()),
    )

    private fun applySla(b: JsonObject, row: MutableMap<String, JsonElement>): MockResponse? {
        if ("team_id" in b) {
            val t = b["team_id"]
            if (t is JsonNull || (t as JsonPrimitive).content.isBlank()) row["team_id"] = JsonNull
            else if (t.content !in teams) return invalid("team_id is not a team of this workspace") else row["team_id"] = t
        }
        b.str("name")?.let { val (c, bad) = cleanName("name", it, 200); if (bad != null) return bad; row["name"] = JsonPrimitive(c) }
        if ((row["name"] as? JsonPrimitive)?.content.isNullOrEmpty()) return invalid("name is required")
        if ("priority" in b) {
            val p = b["priority"]
            if (p is JsonNull || (p as JsonPrimitive).content.isEmpty()) row["priority"] = JsonNull
            else if (p.content !in priorities) return invalid("priority must be one of ${priorities.joinToString(", ")}, or null") else row["priority"] = p
        }
        b.int("first_response_minutes")?.let { row["first_response_minutes"] = JsonPrimitive(it) }
        b.int("resolution_minutes")?.let { row["resolution_minutes"] = JsonPrimitive(it) }
        for (k in listOf("first_response_minutes", "resolution_minutes")) { val m = (row[k] as JsonPrimitive).intOrNull ?: 0; if (m < 1 || m > 525_600) return invalid("first_response_minutes and resolution_minutes must be between 1 and 525600") }
        b.flag("business_hours")?.let { row["business_hours"] = JsonPrimitive(it) }
        b.flag("enabled")?.let { row["enabled"] = JsonPrimitive(it) }
        b.int("position")?.let { row["position"] = JsonPrimitive(it) }
        return null
    }

    private fun createSla(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        validate(b, slaSchema)?.let { return it }
        val row = mutableMapOf<String, JsonElement>("name" to JsonPrimitive(""), "priority" to JsonNull, "first_response_minutes" to JsonPrimitive(0), "resolution_minutes" to JsonPrimitive(0), "business_hours" to JsonPrimitive(false), "enabled" to JsonPrimitive(true), "position" to JsonPrimitive(-1), "team_id" to JsonNull)
        applySla(b, row)?.let { return it }
        if ((row["position"] as JsonPrimitive).intOrNull!! < 0) row["position"] = JsonPrimitive((sla.values.maxOfOrNull { it.int("position")!! } ?: -1) + 1)
        val id = newId("s"); row["id"] = JsonPrimitive(id)
        return JsonObject(row).also { sla[id] = it; record(r) }.let { one(201, it) }
    }

    private fun updateSla(id: String, r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val cur = sla[id] ?: return notFound("SLA policy")
        val b = body(r) ?: return invalid("body")
        validate(b, slaSchema)?.let { return it }
        val row = cur.toMutableMap()
        applySla(b, row)?.let { return it }
        return JsonObject(row).also { sla[id] = it; record(r) }.let { one(200, it) }
    }

    // ---- automations (settings.go 130..) ----
    private val triggers = listOf("ticket_created", "customer_replied", "agent_replied", "ticket_updated", "call_ended")
    private val callFields = listOf("call_outcome", "call_direction", "call_missed_reason", "call_time", "call_line", "call_tag")
    private val autoSchema = mapOf("name" to K.Str(200), "trigger" to K.Str(enum = triggers), "conditions" to K.Arr(1000, objects = true), "actions" to K.Arr(1000, objects = true), "enabled" to K.Bool, "position" to K.Num(0, 100_000))

    private fun applyAutomation(b: JsonObject, row: MutableMap<String, JsonElement>): MockResponse? {
        b.str("name")?.let { val (c, bad) = cleanName("name", it, 200); if (bad != null) return bad; row["name"] = JsonPrimitive(c) }
        if ((row["name"] as? JsonPrimitive)?.content.isNullOrEmpty()) return invalid("name is required")
        b.str("trigger")?.let { row["trigger"] = JsonPrimitive(it) }
        (b["conditions"] as? JsonArray)?.let { row["conditions"] = it }
        (b["actions"] as? JsonArray)?.let { row["actions"] = it }
        val trigger = (row["trigger"] as JsonPrimitive).content
        val actions = (row["actions"] as? JsonArray).orEmpty().map { (it as JsonObject).str("type") }
        val conditions = (row["conditions"] as? JsonArray).orEmpty().map { (it as JsonObject).str("field") }
        if (trigger != "ticket_created" && "merge_into_open_ticket" in actions) return invalid("merge_into_open_ticket runs only on the ticket_created trigger")
        if (trigger == "ticket_updated" && "run_procedure" in actions) return invalid("run_procedure runs on ticket_created, customer_replied, agent_replied and call_ended, not on ticket_updated")
        if (trigger != "call_ended" && conditions.any { it in callFields }) return invalid("call conditions need the call_ended trigger")
        b.flag("enabled")?.let { row["enabled"] = JsonPrimitive(it) }
        b.int("position")?.let { row["position"] = JsonPrimitive(it) }
        return null
    }

    private fun JsonArray?.orEmpty() = this ?: JsonArray(emptyList())

    private fun createAutomation(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        validate(b, autoSchema)?.let { return it }
        val row = mutableMapOf<String, JsonElement>("name" to JsonPrimitive(""), "trigger" to JsonPrimitive(""), "conditions" to JsonArray(emptyList()), "actions" to JsonArray(emptyList()), "enabled" to JsonPrimitive(true), "position" to JsonPrimitive(-1), "run_count" to JsonPrimitive(0))
        applyAutomation(b, row)?.let { return it }
        if (triggers.none { it == (row["trigger"] as JsonPrimitive).content }) return invalid("trigger must be one of ${triggers.joinToString(", ")}")
        if ((row["position"] as JsonPrimitive).intOrNull!! < 0) row["position"] = JsonPrimitive((automations.values.maxOfOrNull { it.int("position")!! } ?: -1) + 1)
        val id = newId("a"); row["id"] = JsonPrimitive(id)
        return JsonObject(row).also { automations[id] = it; record(r) }.let { one(201, it) }
    }

    private fun updateAutomation(id: String, r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val cur = automations[id] ?: return notFound("Automation")
        val b = body(r) ?: return invalid("body")
        validate(b, autoSchema)?.let { return it }
        val row = cur.toMutableMap()
        applyAutomation(b, row)?.let { return it }
        return JsonObject(row).also { automations[id] = it; record(r) }.let { one(200, it) }
    }

    // ---- assignment, triage, business hours (routing.go) ----
    private val modes = listOf("none", "round_robin", "load_balanced")
    private fun patchAssignment(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        validate(b, mapOf("mode" to K.Str(enum = modes), "rules" to K.Arr(200, objects = true), "auto_away_minutes" to K.Num(0, 1440), "new_ticket_notify" to K.Str(enum = listOf("auto", "everyone", "leads", "off")), "followup_keeps_assignee" to K.Bool, "chat_mode" to K.Str(enum = modes), "chat_skill_id" to K.Str()))?.let { return it }
        b.int("auto_away_minutes")?.let { if (it != 0 && (it < 10 || it > 1440)) return invalid("auto_away_minutes must be 0 (off) or between 10 and 1440.") }
        (b["rules"] as? JsonArray)?.let { rules ->
            val seen = mutableSetOf<String>()
            for (e in rules) {
                val o = e as JsonObject
                for ((k, v) in o) { val kind = mapOf("target_type" to K.Str(enum = listOf("mailbox", "team")), "target_id" to K.Str(), "mode" to K.Str(enum = modes))[k] ?: return invalid("unexpected property $k"); check(k, v, kind)?.let { return invalid(it) } }
                val type = o.str("target_type") ?: return invalid("target_type must be mailbox or team."); val target = o.str("target_id") ?: return invalid("target_id is required")
                if (o.str("mode") == null) return invalid("mode must be none, round_robin or load_balanced.")
                if (!seen.add("$type:$target")) return invalid("Each mailbox and team takes one rule.")
                if ((type == "mailbox" && target !in mailboxes) || (type == "team" && target !in teams)) return invalid("target_id is not a $type of this workspace")
            }
        }
        if (b.str("chat_skill_id")?.isNotBlank() == true) return invalid("chat_skill_id must be a skill of this workspace.")
        val row = assignment.toMutableMap()
        for (k in listOf("mode", "rules", "auto_away_minutes", "new_ticket_notify", "followup_keeps_assignee", "chat_mode")) b[k]?.let { row[k] = it }
        record(r)
        assignment = JsonObject(row)
        return one(200, assignment)
    }

    private fun patchTriage(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        validate(b, mapOf("auto_triage" to K.Bool, "fields" to K.Arr(4, enum = listOf("priority", "severity", "labels", "team")), "assign_after_triage" to K.Bool, "threshold" to K.Real(0.5, 0.99)))?.let { return it }
        val row = triage.toMutableMap()
        for (k in listOf("auto_triage", "assign_after_triage")) b[k]?.let { row[k] = it }
        (b["fields"] as? JsonArray)?.let { row["fields"] = JsonArray(it.distinct()) }
        (b["threshold"] as? JsonPrimitive)?.let { row["threshold"] = JsonPrimitive(Math.round(it.doubleOrNull!! * 100) / 100.0) }
        record(r)
        triage = JsonObject(row)
        return one(200, triage)
    }

    private val weekdays = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    private fun minutesOf(s: String): Int? {
        val m = Regex("^([01][0-9]|2[0-4]):([0-5][0-9])$").matchEntire(s) ?: return null
        val h = m.groupValues[1].toInt(); val mm = m.groupValues[2].toInt()
        return if (h == 24 && mm != 0) null else h * 60 + mm
    }

    private fun putHours(r: RecordedRequest): MockResponse {
        refused()?.let { return it }
        val b = body(r) ?: return invalid("body")
        validate(JsonObject(b - "schedule"), mapOf("enabled" to K.Bool, "timezone" to K.Str(), "holidays" to K.Arr(100, objects = true)))?.let { return it }
        val tz = b.str("timezone") ?: return invalid("timezone must be an IANA time zone like Europe/Berlin.")
        if (tz !in java.time.ZoneId.getAvailableZoneIds() || tz == "Local") return invalid("timezone must be an IANA time zone like Europe/Berlin.")
        val schedule = b["schedule"] as? JsonObject ?: return invalid("schedule is required")
        for (k in schedule.keys) if (k !in weekdays) return invalid("schedule keys must be mon, tue, wed, thu, fri, sat or sun.")
        val out = LinkedHashMap<String, JsonElement>()
        for (d in weekdays) {
            val ranges = (schedule[d] as? JsonArray) ?: JsonArray(emptyList())
            if (ranges.size > 3) return invalid("At most 3 opening ranges per day.")
            val spans = mutableListOf<Pair<Int, Int>>()
            for (e in ranges) {
                val o = e as? JsonObject ?: return invalid("expected object in $d")
                for ((k, v) in o) { if (k != "start" && k != "end") return invalid("unexpected property $k"); if (v !is JsonPrimitive || !v.isString) return invalid("expected string for $k") }
                val s = minutesOf(o.str("start") ?: ""); val e2 = minutesOf(o.str("end") ?: "")
                if (s == null || e2 == null || s % 15 != 0 || e2 % 15 != 0) return invalid("Opening times are HH:MM on the quarter hour, like 09:00 or 17:30.")
                if (s >= e2) return invalid("On $d, each range must end after it starts.")
                spans += s to e2
            }
            spans.sortBy { it.first }
            for (i in 1 until spans.size) if (spans[i].first < spans[i - 1].second) return invalid("On $d, opening ranges overlap.")
            out[d] = JsonArray(spans.map { (s, e2) -> buildJsonObject { put("start", "%02d:%02d".format(s / 60, s % 60)); put("end", "%02d:%02d".format(e2 / 60, e2 % 60)) } })
        }
        val holidays = mutableListOf<JsonObject>(); val seen = mutableSetOf<String>()
        for (e in (b["holidays"] as? JsonArray).orEmpty()) {
            val o = e as JsonObject
            for ((k, v) in o) { if (k != "date" && k != "name") return invalid("unexpected property $k"); if (v !is JsonPrimitive || !v.isString) return invalid("expected string for $k") }
            val date = o.str("date") ?: ""; if (runCatching { java.time.LocalDate.parse(date) }.isFailure) return invalid("Holiday dates are YYYY-MM-DD.")
            val name = clean(o.str("name") ?: ""); if (name.codePointCount(0, name.length) > 100 || name.any { it == '<' || it == '>' || it == '`' || it.isISOControl() }) return invalid("Holiday names are up to 100 characters, without markup.")
            if (seen.add(date)) holidays += buildJsonObject { put("date", date); put("name", name) }
        }
        hours = buildJsonObject { put("enabled", b.flag("enabled") ?: false); put("timezone", tz); put("schedule", JsonObject(out)); put("holidays", JsonArray(holidays.sortedBy { it.str("date") })) }
        record(r)
        return one(200, hours)
    }

    // ---- helpers for tests ----
    fun seedAutomation(id: String, name: String, trigger: String = "ticket_created", conditions: List<Pair<String, String>> = emptyList(), actions: List<String> = listOf("add_note"), enabled: Boolean = true, position: Int = automations.size) {
        automations[id] = buildJsonObject {
            put("id", id); put("name", name); put("trigger", trigger)
            put("conditions", JsonArray(conditions.map { (f, v) -> buildJsonObject { put("field", f); put("op", "equals"); put("value", v) } }))
            put("actions", JsonArray(actions.map { buildJsonObject { put("type", it); put("value", "x") } })); put("enabled", enabled); put("position", position); put("run_count", 4)
        }
    }
    fun seedTag(id: String, name: String, group: String? = null, position: Int = tags.size, archived: Boolean = false, appliesTo: List<String> = scopes) {
        tags[id] = buildJsonObject {
            put("id", id); put("name", name); put("color", "gray"); put("description", ""); put("group_id", group?.let { JsonPrimitive(it) } ?: JsonNull); put("position", position); put("archived", archived)
            put("applies_to", JsonArray(appliesTo.map { JsonPrimitive(it) })); put("usage", buildJsonObject { put("tickets", 3); put("contacts", 1); put("companies", 0) })
        }
    }
    fun seedGroup(id: String, name: String, position: Int = groups.size) { groups[id] = buildJsonObject { put("id", id); put("name", name); put("color", JsonNull); put("exclusive", false); put("position", position); put("tag_count", 0) } }
    fun seedField(id: String, entity: String, name: String, type: String, position: Int = fields.size, options: List<Triple<String, String, String>> = emptyList(), requiredOnSolve: Boolean = false) {
        fields[id] = buildJsonObject {
            put("id", id); put("entity", entity); put("key", name.lowercase().replace(' ', '_')); put("name", name); put("type", type)
            put("options", JsonArray(options.map { (i, l, c) -> buildJsonObject { put("id", i); put("label", l); put("color", c) } })); put("required_on_solve", requiredOnSolve); put("description", ""); put("position", position); put("archived", false)
        }
    }
    fun seedSla(id: String, name: String, priority: String? = null, first: Int = 60, resolution: Int = 480, team: String? = null, position: Int = sla.size) {
        sla[id] = buildJsonObject {
            put("id", id); put("name", name); put("priority", priority?.let { JsonPrimitive(it) } ?: JsonNull); put("first_response_minutes", first); put("resolution_minutes", resolution)
            put("business_hours", false); put("enabled", true); put("position", position); put("team_id", team?.let { JsonPrimitive(it) } ?: JsonNull)
        }
    }
}
