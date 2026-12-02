package de.swovo.opendesk.core.settings.collab

import de.swovo.opendesk.core.settings.DisplayName
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.support.Ids
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** One tab of an inbox. [key] is the server's identity of it: kept for a category that exists, left out for a new one (the server makes it from the name). */
data class Category(val key: String?, val name: String, val description: String, val color: String)
data class CategorySet(val enabled: Boolean, val categories: List<Category>)
data class TeamCategories(val teamId: String, val teamName: String, val set: CategorySet, val position: Int)
data class CategorySettings(val workspace: CategorySet?, val locked: Boolean, val teams: List<TeamCategories>, val presets: List<Category>, val sorting: String)

/**
 * The inbox categories of the workspace and its teams (`internal/collab/api_categories.go`, `category_sets.go` `cleanCategories` 432): 2 to 10 categories when on, **primary first and only first**, each with its own name
 * (case-insensitive, at most 40 characters, no links) and one of ten colours, a description the server CUTS at 300 characters (it never refuses one), a key of `a-z 0-9 - _` that exists or is made by the server.
 * A set is sent whole. Everything else is the server's.
 */
object CategoryRules {
    const val MIN = 2
    const val MAX = 10
    const val NAME_MAX = 40
    const val DESC_MAX = 300
    const val PRIMARY = "primary"
    private val KEY = Regex("^[a-z0-9_-]{1,40}$")

    private fun chars(s: String) = s.codePointCount(0, s.length)

    /** The line for one name the server would refuse, or null. */
    fun nameProblem(name: String): String? {
        val n = DisplayName.normalize(name)
        if (n.isEmpty()) return "Give each category a name."
        if (chars(n) > NAME_MAX) return "A category name is at most 40 characters."
        return DisplayName.problem("Name", n)?.let { "Give each category a name of up to 40 characters, without links." }
    }

    /** The line for a set the server would refuse, or null. A set that is off sends no categories, so it has nothing to check. */
    fun problem(set: CategorySet): String? {
        if (!set.enabled) return null
        val list = set.categories
        if (list.size < MIN || list.size > MAX) return "Use 2 to 10 categories."
        val names = HashSet<String>(); val keys = HashSet<String>()
        for ((i, c) in list.withIndex()) {
            nameProblem(c.name)?.let { return it }
            if (c.color !in MailAccountRules.COLORS) return "Choose one of the category colours."
            if ((i == 0) != (c.key == PRIMARY || (i == 0 && c.key == null))) return "Primary comes first, once."
            if (c.key != null && !KEY.matches(c.key)) return "A category key is 1 to 40 of a-z, 0-9, - and _."
            if (!names.add(DisplayName.normalize(c.name).lowercase())) return "Each category needs its own name."
            if (c.key != null && !keys.add(c.key)) return "Each category needs its own name."
        }
        return null
    }

    /** Moves the category at [index] by [by] places; primary (the first) never moves and nothing moves before it. */
    fun move(list: List<Category>, index: Int, by: Int): List<Category> {
        val to = index + by
        if (index < 1 || index >= list.size || to < 1 || to >= list.size) return list
        return list.toMutableList().also { val c = it.removeAt(index); it.add(to, c) }
    }

    fun canMoveUp(list: List<Category>, index: Int) = index > 1 && index < list.size
    fun canMoveDown(list: List<Category>, index: Int) = index >= 1 && index < list.size - 1

    private fun category(c: Category) = buildJsonObject {
        c.key?.takeIf { KEY.matches(it) }?.let { put("key", it) }
        put("name", DisplayName.normalize(c.name)); put("description", c.description.trim().take(DESC_MAX)); put("color", c.color)
    }

    /** A whole set as a PUT body: `enabled`, the categories only while it is on, and `locked` only when the person changed it (left out it keeps the stored value). */
    fun body(set: CategorySet, locked: Boolean? = null): JsonObject = buildJsonObject {
        put("enabled", set.enabled)
        if (set.enabled) put("categories", JsonArray(set.categories.map(::category)))
        locked?.let { put("locked", it) }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    private fun parseCategory(o: JsonObject): Category? {
        val name = PlainText.clean(o.str("name"), NAME_MAX).ifEmpty { return null }
        return Category(o.str("key").takeIf { KEY.matches(it) }, name, PlainText.clean(o.str("description"), DESC_MAX), o.str("color").let { if (it in MailAccountRules.COLORS) it else "gray" })
    }
    private fun parseSet(o: JsonObject) = CategorySet((o["enabled"] as? JsonPrimitive)?.booleanOrNull == true, (o["categories"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(MAX).mapNotNull(::parseCategory))

    fun parse(o: JsonObject): CategorySettings {
        val ws = o["workspace"] as? JsonObject
        return CategorySettings(
            ws?.let(::parseSet), (ws?.get("locked") as? JsonPrimitive)?.booleanOrNull == true,
            (o["teams"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(500).mapNotNull { t -> t.str("team_id").takeIf(Ids::ok)?.let { TeamCategories(it, PlainText.clean(t.str("team_name"), 80), parseSet(t), (t["position"] as? JsonPrimitive)?.intOrNull ?: 0) } }.sortedBy { it.position },
            (o["presets"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(20).mapNotNull(::parseCategory), if (o.str("sorting") == "ai") "ai" else "rules",
        )
    }

    /** The default set a new default starts with: the first four presets of the answer. */
    fun defaultSet(presets: List<Category>) = CategorySet(true, presets.take(4))
}
