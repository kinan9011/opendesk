package de.swovo.opendesk.core.model

/**
 * Who a reply goes to, the twin of the web's `replyRecipient.ts`, `replyAllRecipients.ts` and `lib/collab/recipients.ts`: the address
 * typed into a To, Cc or Bcc field, the customer's reply address, and the people Reply all adds. The server checks every address again.
 */
object ReplyRecipients {
    /** The most addresses one field holds and the longest one (the API's limits). */
    const val MAX = 20
    const val MAX_LENGTH = 254

    private val email = Regex("""^[^\s<>"',;:\\@]+@[^\s<>"',;:\\@]+\.[^\s<>"',;:\\@]+$""")
    private val separators = charArrayOf(',', ';', ' ', '\n')

    fun isEmail(text: String) = email.matches(text.trim())

    private fun norm(address: String) = address.trim().lowercase()

    /** A field after text was typed into it: [values] with the new addresses, and [rejected], what was not an address or did not fit. */
    class Added(val values: List<String>, val rejected: List<String>)

    /**
     * Adds the addresses in [typed] (separated by commas, semicolons, spaces or new lines) to [values]: one already there, in any case, is
     * not added again; a token that is not an address, is longer than [MAX_LENGTH] or would pass [MAX] addresses is returned in `rejected`.
     */
    fun add(values: List<String>, typed: String): Added {
        val out = values.toMutableList()
        val seen = values.mapTo(mutableSetOf(), ::norm)
        val rejected = mutableListOf<String>()
        for (token in typed.split(*separators).map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                norm(token) in seen -> {}
                token.length > MAX_LENGTH || !isEmail(token) || out.size >= MAX -> rejected += token
                else -> { out += token; seen += norm(token) }
            }
        }
        return Added(out, rejected)
    }

    /**
     * Where an email to the customer goes: the reply address of their latest email, when it named one at their own organisation, else
     * their address (contracts/api.md "Inbound email").
     */
    fun replyRecipient(contactEmail: String, messages: List<Message>): String {
        val last = messages.lastOrNull { it.direction == "inbound" && it.kind == MessageKind.Reply && !it.authFailed }
        if (last == null || last.replyAddress.isEmpty() || !last.fromEmail.equals(contactEmail, ignoreCase = true)) return contactEmail
        return last.replyAddress
    }

    /** The ticket's latest email from the customer's side: not a note, a side conversation, a deleted or a local copy, and not one that failed authentication. */
    fun latestInbound(messages: List<Message>): Message? = messages.lastOrNull {
        it.kind == MessageKind.Reply && it.direction == "inbound" && it.threadId == null && it.deletedAt == null && !it.authFailed && !it.id.startsWith("tmp-")
    }

    /** Every address of ours: each mailbox's own, its aliases and its forwarding address, and the writer's. Reply all never copies one. */
    fun ownAddresses(mailboxes: List<ReplyAddress>, userEmail: String?): Set<String> = buildSet {
        for (m in mailboxes) {
            if (m.email.isNotEmpty()) add(norm(m.email))
            m.aliases.forEach { add(norm(it)) }
            m.forwardingAddress?.takeIf { it.isNotEmpty() }?.let { add(norm(it)) }
        }
        if (!userEmail.isNullOrEmpty()) add(norm(userEmail))
    }

    /**
     * The addresses Reply all adds: the email's sender (where replies to it go), its To and its Cc, without our own, the contact's, the
     * ones the reply already goes to ([to]) or hides ([bcc]), once each and in the email's order. An email that failed authentication adds nobody.
     */
    fun replyAllExtras(m: Message?, own: Set<String>, contactEmail: String?, to: List<String>, bcc: List<String>): List<String> {
        if (m == null || m.authFailed) return emptyList()
        val skip = HashSet(own)
        if (!contactEmail.isNullOrEmpty()) skip += norm(contactEmail)
        to.forEach { skip += norm(it) }
        bcc.forEach { skip += norm(it) }
        val seen = mutableSetOf<String>()
        return (listOf(m.replyAddress.ifEmpty { m.fromEmail }) + m.to + m.cc).filter { a -> a.isNotEmpty() && isEmail(a) && norm(a) !in skip && seen.add(norm(a)) }
    }

    /** Whether Reply all is on: some address it added is still in the Cc. */
    fun replyAllOn(cc: List<String>, added: List<String>): Boolean {
        if (added.isEmpty()) return false
        val inCc = cc.mapTo(mutableSetOf(), ::norm)
        return added.any { norm(it) in inCc }
    }

    /** Reply all: the extras the Cc does not have yet go in after it, up to [MAX] addresses; `added` is exactly those. */
    fun addReplyAll(cc: List<String>, extras: List<String>): Pair<List<String>, List<String>> {
        val inCc = cc.mapTo(mutableSetOf(), ::norm)
        val added = extras.filter { inCc.add(norm(it)) }.take((MAX - cc.size).coerceAtLeast(0))
        return (cc + added) to added
    }

    /** Back to Reply: what Reply all added leaves the Cc, what was typed stays. */
    fun removeReplyAll(cc: List<String>, added: List<String>): List<String> {
        val out = added.mapTo(mutableSetOf(), ::norm)
        return cc.filter { norm(it) !in out }
    }
}
