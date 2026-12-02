package de.swovo.opendesk.core.settings.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.support.Ids

data class PeerPerson(val id: String, val name: String, val email: String)
data class PeerTeam(val id: String, val name: String)
data class PeerAccount(val id: String, val email: String, val name: String, val provider: String, val mode: String, val chosen: Boolean)

/**
 * A member's own agent-to-agent sharing (`internal/ai/assistant/peer_settings.go`, `contracts/ai.md` "Asking a teammate"). [available] is the workspace's word (AI, the agent, Collab and the admin's switch);
 * the rest is the person's own choice. Mail accounts are only ever the person's OWN accounts. Nothing here is read from anyone else.
 */
data class PeerSettings(
    val available: Boolean, val enabled: Boolean, val shareWith: String, val users: List<PeerPerson>, val teams: List<PeerTeam>,
    val allAccounts: Boolean, val defaultMode: String, val accounts: List<PeerAccount>, val rules: String,
)

/** The rules of the PUT (`peer_settings.go` 138-245: `share_with` everyone or chosen, three modes, <=200 people, <=100 teams, <=100 accounts, rules <=2000 after `cleanText`) and the draft arithmetic. */
object PeerRules {
    val MODES = listOf("verbatim", "summary", "none")
    const val MAX_USERS = 200
    const val MAX_TEAMS = 100
    const val MAX_ACCOUNTS = 100
    const val MAX_RULES = 2000

    fun modeTitle(mode: String) = when (mode) { "verbatim" -> "Can be quoted"; "summary" -> "Summaries only"; else -> "Nothing" }

    /** Go `cleanText`: CRLF is one newline, the text is trimmed, every control character but a newline and a tab is dropped. Counted in characters afterwards. */
    fun cleanRules(raw: String): String {
        val text = raw.replace("\r\n", "\n").trim()
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i); i += Character.charCount(cp)
            if (cp != '\n'.code && cp != '\t'.code && Character.isISOControl(cp)) continue
            out.appendCodePoint(cp)
        }
        return out.toString().trim()
    }

    fun rulesProblem(raw: String): String? = if (cleanRules(raw).let { it.codePointCount(0, it.length) } > MAX_RULES) "The rules are at most 2000 characters." else null

    /** Accounts without a choice of their own follow the scope and the default (Go `loadPeerSettings`: the default for all accounts, none for chosen ones). */
    fun remode(s: PeerSettings): PeerSettings = s.copy(accounts = s.accounts.map { if (it.chosen) it else it.copy(mode = if (s.allAccounts) s.defaultMode else "none") })

    /** The line for a draft the server would refuse, or null. */
    fun problem(s: PeerSettings, selfId: String): String? = when {
        s.shareWith != "everyone" && s.shareWith != "chosen" -> "Choose who may ask."
        s.defaultMode !in MODES || s.accounts.any { it.mode !in MODES } -> "Choose what an account may share."
        s.users.count { it.id != selfId } > MAX_USERS -> "At most 200 people can be chosen."
        s.teams.size > MAX_TEAMS -> "At most 100 teams can be chosen."
        s.accounts.count { it.chosen } > MAX_ACCOUNTS -> "At most 100 accounts can have their own choice."
        else -> rulesProblem(s.rules)
    }

    /** The whole PUT body (`PeerSettingsInput`): the person themselves is never in the audience (Go drops them), only accounts with their own choice are named, the rules are cleaned. */
    fun input(s: PeerSettings, selfId: String): JsonObject = buildJsonObject {
        put("enabled", s.enabled)
        put("share_with", s.shareWith)
        put("audience", buildJsonObject {
            put("user_ids", JsonArray(s.users.map { it.id }.filter { it != selfId }.distinct().map { JsonPrimitive(it) }))
            put("team_ids", JsonArray(s.teams.map { it.id }.distinct().map { JsonPrimitive(it) }))
        })
        put("all_accounts", s.allAccounts)
        put("default_mode", s.defaultMode)
        put("accounts", JsonArray(s.accounts.filter { it.chosen }.map { a -> buildJsonObject { put("id", a.id); put("mode", a.mode) } }))
        put("rules", cleanRules(s.rules))
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    private fun JsonObject.flag(k: String, default: Boolean) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: default
    private fun JsonObject.rows(k: String) = (this[k] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    private fun mode(v: String, default: String) = if (v in MODES) v else default

    /** The server's answer as the page holds it; ids are filtered, texts cleaned and bounded. */
    fun parse(o: JsonObject): PeerSettings {
        val audience = o["audience"] as? JsonObject ?: JsonObject(emptyMap())
        return PeerSettings(
            available = o.flag("available", false), enabled = o.flag("enabled", false), shareWith = if (o.str("share_with") == "chosen") "chosen" else "everyone",
            users = audience.rows("users").take(MAX_USERS).mapNotNull { u -> u.str("id").takeIf(Ids::ok)?.let { PeerPerson(it, PlainText.clean(u.str("name"), 80), PlainText.clean(u.str("email"), 120)) } },
            teams = audience.rows("teams").take(MAX_TEAMS).mapNotNull { t -> t.str("id").takeIf(Ids::ok)?.let { PeerTeam(it, PlainText.clean(t.str("name"), 80)) } },
            allAccounts = o.flag("all_accounts", true), defaultMode = mode(o.str("default_mode"), "summary"),
            accounts = o.rows("accounts").take(MAX_ACCOUNTS).mapNotNull { a -> a.str("id").takeIf(Ids::ok)?.let { PeerAccount(it, PlainText.clean(a.str("email"), 120), PlainText.clean(a.str("name"), 80), PlainText.clean(a.str("provider"), 20), mode(a.str("mode"), "none"), a.flag("chosen", false)) } },
            // the person's own text, kept as the server holds it (a tab or a blank line is theirs): it is only bounded, so a save of an unedited text sends the same text back
            rules = o.str("rules").let { if (it.length > MAX_RULES * 2) it.take(MAX_RULES * 2) else it },
        )
    }
}
