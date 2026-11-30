package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.ApiError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One thing a person may be offered: a page's write controls, or a named operation. [key] is stable and plain. */
class Capability(val key: String, val need: Need) {
    override fun equals(other: Any?) = other is Capability && other.key == key
    override fun hashCode() = key.hashCode()

    companion object {
        fun write(page: SettingsPage) = Capability("write:${page.path}", page.minWrite)
        fun read(page: SettingsPage) = Capability("read:${page.path}", page.minRead)
        fun op(name: String, need: Need) = Capability("op:$name", need)

        val TransferOwnership = op("workspace.transfer", Need.Owner)
        val DeleteWorkspace = op("workspace.delete", Need.Owner)
        val GrantAdmin = op("member.grant_admin", Need.Owner)
        val ChangeRole = op("member.role", Need.Admin)
        val RemoveMember = op("member.remove", Need.Admin)
        val RotateWidgetSecret = op("widget.rotate_secret", Need.Owner)
    }
}

/**
 * What to draw for a role. The role is the API's own answer (`/v1/me`), used only as a hint: every write still goes to the server, which decides.
 * A `403 forbidden` on a write removes the control until the hub restarts and shows a fixed line; a `403` that only asks for a sign-in
 * (`reauth_required`, `mfa_required`) or says a product is off is never a refusal.
 */
class Gate(private val role: () -> Role) {
    private val mutable = MutableStateFlow<Set<String>>(emptySet())
    val refused: StateFlow<Set<String>> = mutable.asStateFlow()

    fun offers(cap: Capability): Boolean = cap.need.met(role()) && cap.key !in mutable.value

    fun refuse(cap: Capability) { mutable.value = mutable.value + cap.key }

    /** Records a refusal when [error] is the server saying this person may not do [cap]. True when it was one. */
    fun refuseFrom(cap: Capability, error: Throwable): Boolean {
        if (!isRefusal(error)) return false
        refuse(cap)
        return true
    }

    fun clear() { mutable.value = emptySet() }

    companion object {
        private val notARefusal = setOf("reauth_required", "mfa_required", "feature_disabled", "workspace_suspended", "account_suspended")

        fun isRefusal(error: Throwable): Boolean {
            val problem = ((error as? StepUp.FailedException)?.error ?: error) as? ApiError.Problem ?: return false
            return problem.status == 403 && problem.code !in notARefusal
        }
    }
}

/** The fixed lines for a refusal: the server's own text is never shown for one. */
object RefusalText {
    const val Write = "You don't have access to change this."
    const val Page = "You don't have access to this page."
}
