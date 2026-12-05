package de.swovo.opendesk.core.model

/** The From line of a reply: what the customer sees, and the address answers go to when the provider cannot send as an alias. */
data class FromLine(val name: String, val email: String, val replyTo: String? = null)

/**
 * Who a reply goes out as, the twin of `web/src/components/tickets/teams.tsx` and `web/src/lib/fromname.ts`
 * (contracts/teams.md "Reply address", "Aliases"). The server fills and checks the name again; this is what the bar shows.
 */
object ReplyFrom {
    private val separators = Regex("""^[\s\-\u2013\u2014|·:;,/]+|[\s\-\u2013\u2014|·:;,/]+$""")
    private val variable = Regex("""(\{(?:agent|agent_first|team|brand|mailbox)\})""")

    /**
     * The alias of [m] replies answer as: the one an agent chose ([replyAlias]), else the one the customer wrote to ([receivedAt]).
     * Null for the mailbox's own address; a chosen `""` is the own address and does not fall through to [receivedAt].
     */
    fun alias(m: ReplyAddress, replyAlias: String?, receivedAt: String): String? {
        val r = (replyAlias ?: receivedAt).lowercase()
        return if (r.isNotEmpty() && m.aliases.any { it.lowercase() == r }) r else null
    }

    /** Whether mail as [alias] goes out From it: always over SMTP, through Gmail for a verified send-as address, through Microsoft unless it refused the alias. */
    fun sendsAs(m: ReplyAddress, alias: String): Boolean {
        val st = m.aliasSettings[alias]?.sendAs ?: "unknown"
        return when (m.outboundKind) {
            "smtp" -> true
            "google" -> st == "verified"
            "microsoft" -> st != "unverified"
            else -> false
        }
    }

    /**
     * The From name for a format: `{agent}`, `{agent_first}`, `{team}`, `{brand}`, `{mailbox}` filled in one pass. Without an agent the
     * variable and the words up to the next variable are dropped; a format left with no variable falls back to the mailbox name.
     */
    fun fillName(format: String, agent: String, team: String, brand: String, mailbox: String): String {
        val text = format.trim().ifEmpty { "{agent} at {mailbox}" }
        val parts = mutableListOf<String>()
        var at = 0
        for (m in variable.findAll(text)) {
            if (m.range.first > at) parts += text.substring(at, m.range.first)
            parts += m.value
            at = m.range.last + 1
        }
        if (at < text.length) parts += text.substring(at)
        fun isVar(p: String) = variable.matches(p)
        var kept = parts
        if (agent.isBlank()) {
            val out = mutableListOf<String>()
            var i = 0
            while (i < parts.size) {
                if (parts[i] == "{agent}" || parts[i] == "{agent_first}") {
                    if (i + 1 < parts.size && !isVar(parts[i + 1])) i++
                } else out += parts[i]
                i++
            }
            kept = out
            if (kept.none(::isVar)) return mailbox
        }
        val value = mapOf(
            "agent" to agent, "agent_first" to agent.trim().split(Regex("\\s+")).first(),
            "team" to team.ifEmpty { brand }, "brand" to brand, "mailbox" to mailbox,
        )
        val name = kept.joinToString("") { if (isVar(it)) value[it.drop(1).dropLast(1)].orEmpty() else it }
            .replace(Regex("\\s+"), " ").replace(separators, "")
        return name.ifEmpty { mailbox }
    }

    /**
     * The From line of a reply from [m] with [alias] (null: its own address). [agent] is the signed-in member's name; [team] is the ticket's team.
     * shortcut: no brand lookup on Android yet, so `{brand}` fills with an empty name (the default format has none); add one with the brands list.
     */
    fun line(m: ReplyAddress, alias: String?, agent: String, team: String): FromLine {
        val name = fillName(m.fromNameFormat, agent, team, "", alias?.let { m.aliasSettings[it]?.displayName }?.ifEmpty { null } ?: m.displayName.ifEmpty { m.name })
        return if (alias != null && !sendsAs(m, alias)) FromLine(name, m.email, replyTo = alias) else FromLine(name, alias ?: m.email)
    }

    /** "Name <email>", the label of an address in the picker. */
    fun addressLabel(m: ReplyAddress): String {
        val name = m.displayName.ifEmpty { m.name }
        return if (name.isNotEmpty() && name != m.email) "$name <${m.email}>" else m.email
    }

    /** The name an alias shows in the picker: its own From name, else the mailbox's. */
    fun aliasLabel(m: ReplyAddress, alias: String): String = (m.aliasSettings[alias]?.displayName?.ifEmpty { null } ?: m.label)

    /**
     * The address a personal reply's answers go to: [replyTo] as chosen, else [rule] (the reply address's or workspace's, `"address"` by default).
     * `"address"` is [own] (the identity's reply-to, else the address), `"mailbox"` the ticket's [mailbox] address (or [own] without one), else an address typed.
     */
    fun answersGoTo(replyTo: String, rule: String, own: String, mailbox: String?): String = when (val mode = replyTo.ifEmpty { rule }) {
        "address" -> own
        "mailbox" -> mailbox ?: own
        else -> mode
    }

    private fun ofBrand(m: ReplyAddress, brandId: String) = m.brandId == brandId || m.aliasSettings.values.any { it.brandId == brandId }

    /** The addresses a reply on a ticket of [brandId] may go out from: its brand's, minus disabled ones, ones that cannot send, and a private team's the member is not on. */
    fun addresses(all: List<ReplyAddress>, brandId: String?, myTeams: Set<String>): List<ReplyAddress> {
        val usable = all.filter { it.status != "disabled" && it.canSend && (!it.isPrivate || (it.teamId != null && it.teamId in myTeams)) }
        val own = if (brandId != null) usable.filter { ofBrand(it, brandId) } else usable
        return own.ifEmpty { usable }
    }
}
