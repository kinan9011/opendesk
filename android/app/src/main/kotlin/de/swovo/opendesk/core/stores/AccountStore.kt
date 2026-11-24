package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.PasskeyBegin
import de.swovo.opendesk.core.model.Passkey
import de.swovo.opendesk.core.model.RecoveryCodes
import de.swovo.opendesk.core.model.SessionInfo
import de.swovo.opendesk.core.model.TotpSetup
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.session.SessionStore
import de.swovo.opendesk.core.session.SignInException
import de.swovo.opendesk.core.session.cleanCode
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonElement

/** An action that needs a fresh sign-in (`reauth_required`) or one that passed two-factor (`mfa_required`): the screen asks for the password, then retries. */
class ReauthPrompt(val needsMfa: Boolean, val retry: suspend () -> Unit)

sealed interface ReauthStep {
    data object Done : ReauthStep
    data class Code(val token: Secret) : ReauthStep
}

/**
 * Signing in and staying safe: password, two-factor, passkeys, sessions, and signing in again
 * for the changes that need a recent sign-in. The open account's client does the calls.
 */
class AccountStore(private val session: SessionStore) {
    private val mutablePrompt = MutableStateFlow<ReauthPrompt?>(null)
    val reauthPrompt: StateFlow<ReauthPrompt?> = mutablePrompt.asStateFlow()
    @Volatile private var pendingPrevious: String? = null

    private val api get() = session.api

    /** Runs an action; a `reauth_required` or `mfa_required` answer asks for the password, then retries it. */
    suspend fun withReauth(action: suspend () -> Unit) {
        try {
            action()
        } catch (error: ApiError.Problem) {
            if (error.code != "reauth_required" && error.code != "mfa_required") throw error
            mutablePrompt.value = ReauthPrompt(error.code == "mfa_required", action)
        }
    }

    fun dismissReauth() { mutablePrompt.value = null }

    // MARK: Password

    /** `POST /v1/me/password`. The server signs out every other session. */
    suspend fun changePassword(current: String, new: String) {
        api.post<EmptyBody>("v1/me/password", jsonBody("current_password" to current, "new_password" to new), WorkspaceScope.None)
        session.passwordChanged()
    }

    // MARK: Two-factor

    suspend fun beginTotp(): TotpSetup = api.post("v1/auth/totp/setup", null, WorkspaceScope.None)

    /** The recovery codes, shown once. */
    suspend fun enableTotp(code: String): List<Secret> {
        val answer: RecoveryCodes = api.post("v1/auth/totp/enable", jsonBody("code" to cleanCode(code)), WorkspaceScope.None)
        runCatching { session.loadMe() }
        return answer.recoveryCodes
    }

    /** With a current code or a recovery code. */
    suspend fun disableTotp(code: String) {
        api.post<EmptyBody>("v1/auth/totp/disable", jsonBody("code" to cleanCode(code)), WorkspaceScope.None)
        runCatching { session.loadMe() }
    }

    // MARK: Passkeys

    suspend fun beginPasskey(): PasskeyBegin = api.post("v1/me/passkeys/register/begin", null, WorkspaceScope.None)

    suspend fun finishPasskey(token: Secret, credential: JsonElement, name: String?): Passkey =
        api.post("v1/me/passkeys/register/finish", jsonBody("passkey_token" to token.reveal(), "credential" to credential, "name" to name), WorkspaceScope.None)

    // MARK: Sessions

    suspend fun sessions(): List<SessionInfo> =
        api.get<Page<SessionInfo>>("v1/me/sessions", mapOf("limit" to "100"), WorkspaceScope.None).data

    /** Signs one device out. Its sockets close and its push devices go with it. */
    suspend fun revoke(id: String) = api.delete("v1/me/sessions/$id", workspace = WorkspaceScope.None)

    // MARK: Signing in again

    /**
     * Signs in again with the password on this device, then ends the old session. [Code] when the
     * account has two-factor on. The human check is the instance's Turnstile token when it has one.
     */
    suspend fun reauthenticate(password: String, humanToken: String?): ReauthStep {
        val state = session.state.value
        val email = state.user?.email ?: throw ApiError.SignedOut()
        val needsCheck = state.authConfig?.humanCheckRequired == true
        if (needsCheck && humanToken == null) throw SignInException(SignInException.Kind.HumanCheckMissing)
        val previous = currentSessionId()
        val result: AuthResult = api.post(
            "v1/auth/login", jsonBody("email" to email, "password" to password, "turnstile_token" to humanToken.takeIf { needsCheck }), WorkspaceScope.None, authorized = false,
        )
        val mfa = result.mfaToken
        if (result.mfaRequired && mfa != null) {
            pendingPrevious = previous
            return ReauthStep.Code(mfa)
        }
        adopt(result, previous)
        return ReauthStep.Done
    }

    suspend fun reauthenticateWithCode(token: Secret, code: String) {
        val result: AuthResult = api.post("v1/auth/mfa", jsonBody("mfa_token" to token.reveal(), "code" to cleanCode(code)), WorkspaceScope.None, authorized = false)
        adopt(result, pendingPrevious)
        pendingPrevious = null
    }

    /** Runs the retry of the prompt that asked for the sign-in, once it is done. */
    suspend fun retryAfterReauth() {
        val prompt = mutablePrompt.value ?: return
        mutablePrompt.value = null
        prompt.retry()
    }

    private suspend fun adopt(result: AuthResult, previous: String?) {
        if (result.accessToken == null) throw ApiError.Decoding()
        api.adopt(result)
        // The session this device used before is ended, so one device keeps one session.
        if (previous != null) runCatching { api.delete("v1/me/sessions/$previous", workspace = WorkspaceScope.None) }
        runCatching { session.loadMe() }
    }

    private suspend fun currentSessionId(): String? = try {
        sessions().firstOrNull { it.current == true }?.id
    } catch (_: ApiError) {
        null
    }

}
