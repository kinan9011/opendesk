package de.swovo.opendesk.core.settings.channels

import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.agent.AgentRules
import de.swovo.opendesk.core.support.Ids
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * A support channel destination as the list sends it (`internal/supportchannels/supportchannels.go` `destination` 101): where a team's tickets are mirrored. Only what the page draws is kept: the
 * conditions are a COUNT (they are never read back, shown or sent: a PATCH replaces them whole, `routing.go` 58), nothing of a credential is in the answer.
 */
data class Destination(
    val id: String, val connectionId: String, val teamId: String?, val priority: String?, val channelId: String, val channelName: String,
    val includeNotes: Boolean, val mode: String, val conditions: Int, val mirror: List<String>,
    val ollieSummary: Boolean, val ollieWarnings: Boolean, val personality: String, val length: String, val minRole: String, val allowed: List<String>,
)

/** What a form holds for one destination: the editable keys of the PATCH (`ollie.go` 219: `include_notes`, `mode`, `mirror`, `min_role`, `allowed_user_ids` and the Ollie keys). */
data class DestinationEdit(
    val includeNotes: Boolean, val mode: String, val mirror: Set<String>, val who: DestinationRules.Who, val allowed: List<String>,
    val ollieSummary: Boolean, val ollieWarnings: Boolean, val personality: String, val length: String,
) {
    companion object {
        fun of(d: Destination) = DestinationEdit(d.includeNotes, d.mode, d.mirror.toSet(), DestinationRules.who(d.minRole, d.allowed), d.allowed, d.ollieSummary, d.ollieWarnings, d.personality, d.length)
    }
}

/** A channel the provider offers (`AvailableDestination`, `supportchannels.go` 177): only an id and a cleaned name. */
data class FoundChannel(val id: String, val name: String)

/** What a new destination is made from: a channel the provider listed, an optional public team, an optional priority, and whether internal notes are mirrored. Nothing else is sent: the server's defaults apply. */
data class DestinationDraft(val connectionId: String, val channel: FoundChannel?, val teamId: String?, val priority: String?, val includeNotes: Boolean)

/**
 * The rules of a destination, mirrored from the Go (`routing.go` 51-175, `access.go` 26-98, `ollie.go` 93-150, `api.go` 533-628). Every body is only what changed; `conditions` never appears.
 */
object DestinationRules {
    /** The five things a thread shows besides the ticket card, in the server's own order (`routing.go` `mirrorOptions`): the server keeps this order whatever it is sent. */
    val MIRROR = listOf("customer_replies", "agent_replies", "status_changes", "assignee_changes", "priority_changes")
    val PRIORITIES = listOf("low", "normal", "high", "urgent")
    val LENGTHS = listOf("brief", "standard", "detailed")
    const val MAX_PEOPLE = 100
    const val MAX_PERSONALITY = 500
    const val MAX_NAME = 100
    const val MAX_CHANNEL_ID = 200
    const val MAX_LIST = 200

    fun mirrorTitle(key: String) = when (key) {
        "customer_replies" -> "Customer replies"; "agent_replies" -> "Agent replies"; "status_changes" -> "Status changes"
        "assignee_changes" -> "Assignee changes"; "priority_changes" -> "Priority changes"; else -> key
    }
    fun lengthTitle(key: String) = when (key) { "brief" -> "Brief"; "standard" -> "Standard"; "detailed" -> "Detailed"; else -> key }
    fun priorityTitle(key: String) = key.replaceFirstChar { it.uppercase() }

    /** What a form shows the mirror as: the chosen names in the server's order, whatever was typed (repeats dropped, unknown names never). */
    fun cleanMirror(chosen: Collection<String>): List<String> = MIRROR.filter { it in chosen }

    private fun str(o: JsonObject, key: String) = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    private fun flag(o: JsonObject, key: String, default: Boolean) = (o[key] as? JsonPrimitive)?.booleanOrNull ?: default

    /** One record of the list, or null when it has no usable id. Ids are filtered, texts are cleaned and bounded, the conditions are counted and dropped. */
    fun parse(o: JsonObject): Destination? {
        val id = str(o, "id").takeIf(Ids::ok) ?: return null
        val connection = str(o, "connection_id").takeIf(Ids::ok) ?: return null
        val mode = str(o, "mode").takeIf { it == "route" || it == "copy" } ?: "route"
        val length = str(o, "ollie_length").takeIf { it in LENGTHS } ?: "standard"
        val minRole = str(o, "min_role").takeIf { it == "agent" || it == "admin" } ?: "agent"
        val mirror = ((o["mirror"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }).let { cleanMirror(it) }
        val allowed = ((o["allowed_user_ids"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf(Ids::ok) }).distinct().take(MAX_LIST)
        return Destination(
            id, connection, str(o, "team_id").takeIf(Ids::ok), str(o, "priority").takeIf { it in PRIORITIES },
            PlainText.clean(str(o, "external_channel_id"), MAX_CHANNEL_ID), PlainText.clean(str(o, "external_channel_name"), MAX_NAME),
            flag(o, "include_notes", false), mode, (o["conditions"] as? JsonArray)?.size ?: 0, mirror,
            flag(o, "ollie_summary", true), flag(o, "ollie_warnings", true), boundedPersonality(str(o, "ollie_personality")), length, minRole, allowed,
        )
    }

    /** Go's `cleanPersonality` (`ollie.go` 133): trimmed, controls other than a newline dropped; `<` and `>` are refused and so is more than 500 characters. Null (the text is fine) or the reason. */
    fun cleaned(personality: String): String = AgentRules.trim(AgentRules.validUtf8(personality)).let { s -> buildString { s.codePoints().forEach { cp -> if (cp == '\n'.code || !Character.isISOControl(cp)) appendCodePoint(cp) } } }

    /** A stored personality as the form shows it: Go's `cleanPersonality` keeps a newline, so it is kept here (never flattened), and it is cut by characters, not by code units. */
    private fun boundedPersonality(raw: String): String = cleaned(raw).let { s -> if (s.codePointCount(0, s.length) > MAX_PERSONALITY) s.substring(0, s.offsetByCodePoints(0, MAX_PERSONALITY)) else s }

    fun personalityProblem(personality: String): String? {
        val s = cleaned(personality)
        if (s.any { it == '<' || it == '>' }) return "The personality can't contain < or >."
        if (s.codePointCount(0, s.length) > MAX_PERSONALITY) return "The personality must be $MAX_PERSONALITY characters or less."
        return null
    }

    /** Who may act, as the page shows it. */
    enum class Who { Everyone, AdminsOnly, Chosen }
    fun who(minRole: String, allowed: List<String>) = when { minRole == "admin" -> Who.AdminsOnly; allowed.isNotEmpty() -> Who.Chosen; else -> Who.Everyone }

    /** The access the form means: admins only holds no list; "everyone with the role" holds none either; only the chosen people hold one. */
    private fun access(e: DestinationEdit): Pair<String, List<String>> = when (e.who) { Who.AdminsOnly -> "admin" to emptyList(); Who.Everyone -> "agent" to emptyList(); Who.Chosen -> "agent" to e.allowed }

    /** Why a form cannot be sent, or null. The server's own refusals that a form can know: people limit, chosen people without anyone, the personality. */
    fun problem(d: Destination, e: DestinationEdit): String? {
        personalityProblem(e.personality)?.let { return it }
        if (e.mode != "route" && e.mode != "copy") return "Pick route or copy."
        if (e.length !in LENGTHS) return "Pick a length."
        val (_, list) = access(e)
        if (list.size > MAX_PEOPLE) return "Choose at most $MAX_PEOPLE people."
        if (e.who == Who.Chosen && list.isEmpty()) return "Choose someone, or let every agent and admin act."
        return null
    }

    /**
     * The PATCH of a form: ONLY the keys the admin changed, judged against [base] (the row the form opened from, never a row read again meanwhile, so a change somebody else made is not sent back with its old value);
     * `conditions` is never one of them (the server replaces them whole, and they are not edited here). Empty when nothing changed. [current] is the row as it is now: it only decides whether admins only must
     * also clear a list that was added meanwhile.
     */
    fun body(base: Destination, e: DestinationEdit, current: Destination = base): JsonObject = buildJsonObject {
        if (e.includeNotes != base.includeNotes) put("include_notes", e.includeNotes)
        if (e.mode != base.mode) put("mode", e.mode)
        val mirror = cleanMirror(e.mirror)
        if (mirror != base.mirror) putJsonArray("mirror") { mirror.forEach { add(JsonPrimitive(it)) } }
        val (role, list) = access(e)
        if (role != base.minRole) put("min_role", role)
        // Admins only drops the list in the SAME request: the server refuses admins with a stored list even when no list is sent (`access.go` 92-95), also one that was added after the form opened.
        if (list.toSet() != base.allowed.toSet() || (role == "admin" && role != base.minRole && current.allowed.isNotEmpty())) putJsonArray("allowed_user_ids") { list.forEach { add(JsonPrimitive(it)) } }
        if (e.ollieSummary != base.ollieSummary) put("ollie_summary", e.ollieSummary)
        if (e.ollieWarnings != base.ollieWarnings) put("ollie_warnings", e.ollieWarnings)
        val personality = cleaned(e.personality)
        if (personality != base.personality) put("ollie_personality", personality)
        if (e.length != base.length) put("ollie_length", e.length)
    }

    /**
     * The server's one-route-per-team-and-priority rule (`routing.go` `checkRouteUnique` 155, `sameRoute` 147: same connection, both routes, same team and priority AND the same conditions) as far as the app can
     * know it: it sees only the NUMBER of conditions, so two routes with none are the same, and a route with conditions of its own ([ownConditions]) is never known to be the same as another.
     */
    fun routeTaken(others: List<Destination>, connectionId: String, teamId: String?, priority: String?, mode: String, exceptId: String?, ownConditions: Int = 0): Boolean =
        mode == "route" && others.any { it.id != exceptId && it.connectionId == connectionId && it.mode == "route" && it.teamId == teamId && it.priority == priority && it.conditions == 0 && ownConditions == 0 }

    /** Why a new destination cannot be made, or null. The refusals are the server's: a channel is needed, a channel has one destination, a private team cannot be mirrored, the priority is one of four, a route is unique. */
    fun createProblem(draft: DestinationDraft, others: List<Destination>, publicTeams: Set<String>): String? {
        val channel = draft.channel ?: return "Pick a channel."
        if (channel.id.isEmpty() || channel.id.length > MAX_CHANNEL_ID) return "Pick a channel."
        if (others.any { it.connectionId == draft.connectionId && it.channelId == channel.id }) return "That channel already has a destination."
        if (draft.teamId != null && draft.teamId !in publicTeams) return "Pick a team that is not private."
        if (draft.priority != null && draft.priority !in PRIORITIES) return "Pick a priority."
        if (routeTaken(others, draft.connectionId, draft.teamId, draft.priority, "route", null)) return "Another route on this connection already has that team and priority."
        return null
    }

    /** The create body (`api.go` 533): the connection, the channel's id and cleaned name, and only the choices made. Every other key is the server's default, which is what the edit form then shows from the answer. */
    fun createBody(draft: DestinationDraft): JsonObject = buildJsonObject {
        put("connection_id", draft.connectionId)
        put("external_channel_id", draft.channel?.id.orEmpty())
        draft.channel?.name?.takeIf { it.isNotEmpty() }?.let { put("external_channel_name", it.take(MAX_NAME)) }
        draft.teamId?.let { put("team_id", it) }
        draft.priority?.let { put("priority", it) }
        if (draft.includeNotes) put("include_notes", true)
    }

    /** A channel of a discovery answer: an id and a name, both bounded. Rows the provider says are not available, or without an id, are never offered. */
    fun parseFound(o: JsonObject): FoundChannel? {
        if ((o["available"] as? JsonPrimitive)?.booleanOrNull != true) return null
        val id = str(o, "id").trim().takeIf { it.isNotEmpty() && it.length <= MAX_CHANNEL_ID && it.none { c -> Character.isISOControl(c) } } ?: return null
        return FoundChannel(id, PlainText.clean(str(o, "name"), MAX_NAME).ifEmpty { id.take(40) })
    }
}
