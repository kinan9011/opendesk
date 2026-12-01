package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.Passkey
import de.swovo.opendesk.core.model.RecoveryCodes
import de.swovo.opendesk.core.model.SessionInfo
import de.swovo.opendesk.core.model.TotpSetup
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.model.PasskeyBegin
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.session.PasskeyResult
import de.swovo.opendesk.core.session.SessionStore
import de.swovo.opendesk.core.session.cleanCode
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonElement

data class SecurityState(
    val sessions: List<SessionInfo> = emptyList(),
    val sessionsLoaded: Boolean = false,
    val sessionsError: String? = null,
    val passkeys: List<Passkey> = emptyList(),
    val passkeysLoaded: Boolean = false,
    val passkeysError: String? = null,
    val busy: Boolean = false,
)

/**
 * Password, two-factor, passkeys, sessions and deleting the account, for the open account (no workspace in any request). Every change that the
 * API may ask a recent sign-in for goes through [StepUp]; nothing changes here until the server accepted it (no optimistic write), and a denied
 * or failed step-up leaves the old state. The authenticator seed and the recovery codes go straight to the [SecretPresenter] and are in no state.
 */
class SecurityStore(
    private val api: ApiClient,
    private val bound: Bound,
    private val stepUp: StepUp,
    private val secrets: SecretPresenter,
    private val session: SessionStore,
) : SettingsStore {
    private val mutable = MutableStateFlow(SecurityState())
    val state: StateFlow<SecurityState> = mutable.asStateFlow()
    private val sender = Sender(bound, workspaceLevel = false)
    @Volatile private var generation = 0

    private fun set(change: (SecurityState) -> SecurityState) = mutable.update(change)

    private inline fun <T> MutableStateFlow<T>.update(f: (T) -> T) { while (true) { val cur = value; if (compareAndSet(cur, f(cur))) return } }

    // MARK: Reads

    suspend fun loadSessions() {
        val gen = ++generation
        try {
            val page: Page<SessionInfo> = api.get("v1/me/sessions", mapOf("limit" to "100"), WorkspaceScope.None)
            if (gen != generation || !bound.accountLive()) return
            val rows = page.data.filter { Ids.ok(it.id) }.sortedWith(compareByDescending<SessionInfo> { it.current == true }.thenByDescending { it.lastUsedAt.orEmpty() })
            set { it.copy(sessions = rows, sessionsLoaded = true, sessionsError = null) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) set { it.copy(sessionsLoaded = true, sessionsError = error.userMessage) }
        }
    }

    suspend fun loadPasskeys() {
        try {
            val page: Page<Passkey> = api.get("v1/me/passkeys", mapOf("limit" to "100"), WorkspaceScope.None)
            if (!bound.accountLive()) return
            set { it.copy(passkeys = page.data.filter { p -> Ids.ok(p.id) }, passkeysLoaded = true, passkeysError = null) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            set { it.copy(passkeysLoaded = true, passkeysError = error.userMessage) }
        }
    }

    // MARK: Password

    /** `POST /v1/me/password`. The server signs out every other session. */
    suspend fun changePassword(current: String, new: String): String? = sender.act {
        stepUp.await(bound.accountCheck) { api.post<EmptyBody>("v1/me/password", jsonBody("current_password" to current, "new_password" to new), WorkspaceScope.None) }
        session.passwordChanged()
        loadSessions()
    }

    // MARK: Two-factor

    /** Starts two-factor: the seed and its code go to the overlay, with a field for the authenticator's code that turns it on while the seed is still up. */
    suspend fun beginTotp(): String? = sender.act {
        val setup: TotpSetup = stepUp.await(bound.accountCheck) { api.post("v1/auth/totp/setup", null, WorkspaceScope.None) }
        secrets.offer(
            "Turn on two-factor", SecretPresenter.Kind.TotpSeed, listOf(SecretPresenter.Item("Key for your authenticator app", setup.secret)),
            qr = setup.otpauthUrl,
            codeEntry = SecretPresenter.CodeEntry("Code from your authenticator app") { seed, code -> enableTotp(code, seed) },
            owner = bound.accountOwner(),
        ).orThrow(SettingsText.BUSY, SettingsText.ENDED)
    }

    /** Turns it on with the code; the recovery codes replace the seed in the overlay. Returns the error line, or null. */
    suspend fun enableTotp(code: String, seed: SecretPresenter.Shown? = null): String? = Sender(bound, workspaceLevel = false).act {
        val clean = cleanCode(code)
        if (clean.isEmpty()) throw Invalid("Enter the code from your authenticator app.")
        val answer: RecoveryCodes = stepUp.await(bound.accountCheck) { api.post("v1/auth/totp/enable", jsonBody("code" to clean), WorkspaceScope.None) }
        // This runs in the container's scope, so the person may have signed out or switched account while the request was out: the codes are shown only to
        // the account that asked, and otherwise dropped with a line that says two-factor is on and the codes were not shown.
        if (!bound.accountLive()) throw Invalid(SettingsText.CODES_LOST)
        runCatching { session.loadMe() }
        secrets.offer(
            "Your recovery codes", SecretPresenter.Kind.RecoveryCodes, answer.recoveryCodes.mapIndexed { i, c -> SecretPresenter.Item("Code ${i + 1}", c) },
            owner = bound.accountOwner(), replacing = seed,
        ).orThrow(SettingsText.CODES_LOST, SettingsText.CODES_LOST)
    }

    /** `POST /v1/auth/totp/disable` with a current code or a recovery code. */
    suspend fun disableTotp(code: String): String? = sender.act {
        val clean = cleanCode(code)
        if (clean.isEmpty()) throw Invalid("Enter a code.")
        stepUp.await(bound.accountCheck) { api.post<EmptyBody>("v1/auth/totp/disable", jsonBody("code" to clean), WorkspaceScope.None) }
        runCatching { session.loadMe() }
    }

    // MARK: Passkeys

    /** Adds a passkey: begin, the system's sheet through [system], finish. A cancelled sheet changes nothing. */
    suspend fun addPasskey(name: String?, rpHost: String, system: suspend (JsonElement, String) -> PasskeyResult): String? = sender.act {
        var message: String? = null
        val added: Passkey? = stepUp.await(bound.accountCheck) {
            val begin: PasskeyBegin = api.post("v1/me/passkeys/register/begin", null, WorkspaceScope.None)
            when (val result = system(begin.options, rpHost)) {
                is PasskeyResult.Ok -> api.post<Passkey>("v1/me/passkeys/register/finish", jsonBody("passkey_token" to begin.passkeyToken.reveal(), "credential" to result.credential, "name" to name?.trim()?.takeIf { it.isNotEmpty() }), WorkspaceScope.None)
                PasskeyResult.Cancelled -> null
                is PasskeyResult.Failed -> { message = result.reason.message; null }
            }
        }
        if (added != null && bound.accountLive()) set { s -> s.copy(passkeys = listOf(added) + s.passkeys.filter { it.id != added.id }) }
        message?.let { throw PasskeyFailed(it) }
    }

    suspend fun renamePasskey(id: String, name: String): String? = sender.act {
        val saved: Passkey = api.patch("v1/me/passkeys/${Ids.require(id)}", jsonBody("name" to name.trim()), WorkspaceScope.None)
        if (bound.accountLive()) set { s -> s.copy(passkeys = s.passkeys.map { if (it.id == saved.id) saved else it }) }
    }

    suspend fun deletePasskey(id: String): String? = sender.act {
        val path = "v1/me/passkeys/${Ids.require(id)}"
        try {
            stepUp.await(bound.accountCheck) { api.delete(path, workspace = WorkspaceScope.None) }
        } catch (error: Throwable) {
            if (error.statusOrZero != 404) throw error
        }
        if (bound.accountLive()) set { s -> s.copy(passkeys = s.passkeys.filter { it.id != id }) }
    }

    // MARK: Sessions

    /** Signs one device out. A `404` is success (it is gone). The current session is never offered here: it is "Sign out" in the account page. */
    suspend fun revoke(id: String): String? = sender.act {
        val path = "v1/me/sessions/${Ids.require(id)}"
        if (mutable.value.sessions.firstOrNull { it.id == id }?.current == true) throw Invalid("Use Sign out for this device.")
        try {
            api.delete(path, workspace = WorkspaceScope.None)
        } catch (error: ApiError) {
            if (error.statusOrZero != 404) throw error
        }
        if (bound.accountLive()) set { s -> s.copy(sessions = s.sessions.filter { it.id != id }) }
    }

    /** Signs out every other session: one sign-in check for the lot, then the list is read again (a session that was already gone is not an error). */
    suspend fun revokeOthers(): String? = sender.act {
        val others = mutable.value.sessions.filter { it.current != true }.map { Ids.require(it.id) }
        stepUp.await(bound.accountCheck) {
            for (id in others) {
                try { api.delete("v1/me/sessions/$id", workspace = WorkspaceScope.None) } catch (error: ApiError) { if (error.statusOrZero != 404) throw error }
            }
        }
        loadSessions()
    }

    // MARK: Delete account

    /** `DELETE /v1/me {password?, code?}`: the account and every workspace it solely owns. `409 sole_owner` is shown in the server's typed words. */
    suspend fun deleteAccount(password: String, code: String): String? = sender.act {
        stepUp.await(bound.accountCheck) { session.deleteAccount(password.takeIf { it.isNotEmpty() }, cleanCode(code).takeIf { it.isNotEmpty() }) }
    }

    override fun stop() { generation++ }
}

private class PasskeyFailed(message: String) : Exception(message), de.swovo.opendesk.core.net.UserFacing
