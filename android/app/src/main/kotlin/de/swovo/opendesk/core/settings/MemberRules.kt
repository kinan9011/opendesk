package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.Role

/**
 * Who may change whom, as the server decides it (contracts/api.md "Member rules"): owners change and remove anyone but themselves, admins manage
 * agents and viewers, only the owner grants `admin`, and `owner` moves only by transfer. The app offers a control by these rules so the server's
 * `403` is the exception; the server stays the authority and a refusal removes the control.
 */
object MemberRules {
    /** The roles [actor] may give [target], or empty when they may not change that person. */
    fun assignable(actor: Role, actorId: String, target: Member): List<Role> {
        if (target.user.id == actorId || target.role == Role.Owner) return emptyList()
        return when (actor) {
            Role.Owner -> listOf(Role.Admin, Role.Agent, Role.Viewer)
            Role.Admin -> if (target.role.isAdmin) emptyList() else listOf(Role.Agent, Role.Viewer)
            else -> emptyList()
        }.filter { it != target.role }
    }

    fun canRemove(actor: Role, actorId: String, target: Member): Boolean {
        if (target.user.id == actorId || target.role == Role.Owner) return false
        return when (actor) { Role.Owner -> true; Role.Admin -> !target.role.isAdmin; else -> false }
    }

    /** Leaving: any member but the owner (who hands the workspace over first). */
    fun canLeave(role: Role): Boolean = role != Role.Owner

    /** Only agents take a delete rule of their own (`422` otherwise); only admins set it. */
    fun canSetDeleteRule(actor: Role, target: Member): Boolean = actor.isAdmin && target.role == Role.Agent

    /** Invitations may name any role but owner; only the owner invites an admin. */
    fun inviteRoles(actor: Role): List<Role> = when (actor) { Role.Owner -> listOf(Role.Admin, Role.Agent, Role.Viewer); Role.Admin -> listOf(Role.Agent, Role.Viewer); else -> emptyList() }

    private val EMAIL = Regex("""^[^\s@<>"]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9.\-]{0,251}[A-Za-z0-9])?\.[A-Za-z]{2,63}$""")
    fun emailOk(email: String): Boolean = email.trim().length <= 254 && EMAIL.matches(email.trim())
}
