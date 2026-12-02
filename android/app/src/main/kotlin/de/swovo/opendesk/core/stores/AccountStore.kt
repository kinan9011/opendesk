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
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonElement

/**
 * An action that needs a fresh sign-in (`reauth_required`) or one that passed two-factor (`mfa_required`): the screen asks for the password, then retries.
 * The prompt belongs to the account ([accountId]) and workspace ([workspaceId]) it was raised under; [onDenied] runs when it is dismissed or dropped (the old state stays), and
 * [onFailed] receives what the retry threw (without one the retry's failure propagates to whoever calls [AccountStore.retryAfterReauth]).
 */
class ReauthPrompt(
    val needsMfa: Boolean,
    val accountId: String? = null,
    val onDenied: () -> Unit = {},
    val onFailed: ((Throwable) -> Unit)? = null,
    /** The workspace that was open when it was raised: a prompt of another workspace never retries its action in the open one. */
    val workspaceId: String? = null,
    val retry: suspend () -> Unit,
) {
    override fun toString() = "ReauthPrompt(needsMfa=$needsMfa)"
}

sealed interface ReauthStep {
    data object Done : ReauthStep
    /** The person closed the system's passkey sheet: nothing happened. */
    data object Cancelled : ReauthStep
    data class Code(val token: Secret) : ReauthStep
}

/** A sign-in that is not for the account that is open: refused, and the other session ended where the server allowed it. */
class ReauthMismatch(val ended: Boolean, val unknown: Boolean = false) : Exception(
    when {
        unknown && ended -> "We couldn't tell who that sign-in was for, so it was refused and signed out again. Try again."
        unknown -> "We couldn't tell who that sign-in was for, so it was refused. Try again."
        ended -> "That sign-in was for another account, so it was refused and signed out again. Nothing was changed."
        else -> "That sign-in was for another account, so it was refused. Nothing was changed."
    },
), de.swovo.opendesk.core.net.UserFacing

/** The API asked for two-factor on an account that has none: no prompt could be answered, so the person is told to turn it on first. */
class TwoFactorNeeded : Exception(MESSAGE), de.swovo.opendesk.core.net.UserFacing {
    companion object { const val MESSAGE = "Turn on two-factor first, then try again." }
}

/**
 * Signing in and staying safe: password, two-factor, passkeys, sessions, and signing in again
 * for the changes that need a recent sign-in. The open account's client does the calls. [scope] is the container's: a sign-in prompt's retry runs
 * there ([finishReauth]), so leaving a screen never cancels a change that was waiting for the sign-in.
 */
class AccountStore(
    private val session: SessionStore,
    private val scope: kotlinx.coroutines.CoroutineScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
    /** A prompt nobody answers is denied after this long (the store that waits for it is released, and an old action is never retried hours later). */
    private val promptTtlMs: Long = PROMPT_TTL_MS,
    /** How long a prompt may be without a screen that can show it before it is denied (another screen may take over within it). */
    private val hostGraceMs: Long = HOST_GRACE_MS,
    /** A prompt is denied this long after it was raised even if a step is still in flight (a passkey sheet left open for hours never retries an old action). */
    private val promptMaxMs: Long = PROMPT_MAX_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    @Volatile private var raisedAt = 0L
    private val hosts = java.util.concurrent.atomic.AtomicInteger(0)
    private var expiryJob: kotlinx.coroutines.Job? = null

    private val mutablePrompt = MutableStateFlow<ReauthPrompt?>(null)
    val reauthPrompt: StateFlow<ReauthPrompt?> = mutablePrompt.asStateFlow()
    @Volatile private var pendingPrevious: String? = null

    private val api get() = session.api

    /** Runs an action; a `reauth_required` or `mfa_required` answer asks for the password, then retries it. */
    suspend fun withReauth(onDenied: () -> Unit = {}, onFailed: ((Throwable) -> Unit)? = null, action: suspend () -> Unit) {
        try {
            action()
        } catch (error: ApiError.Problem) {
            if (error.code != "reauth_required" && error.code != "mfa_required") throw error
            // A code from an authenticator cannot be given by an account that has none: say so instead of asking for it. The server answers mfa_required only
            // for an account that has it on, so a local "off" is read again first (the flag may be old) and trusted only if it still says off.
            if (error.code == "mfa_required" && !hasTwoFactor()) throw TwoFactorNeeded()
            val prompt = ReauthPrompt(error.code == "mfa_required", session.state.value.activeAccountId, onDenied, onFailed, session.state.value.workspace?.id, action)
            // The prompt and its timer are set in one step: a second prompt raised meanwhile can never leave its own timer cancelled by the first one's.
            val replaced = synchronized(this) { mutablePrompt.getAndUpdate { prompt }.also { raisedAt = clock(); armExpiry(prompt) } }
            replaced?.onDenied?.invoke()
            if (hosts.get() == 0) denyIfNoHostLater(prompt)
        }
    }

    private suspend fun hasTwoFactor(): Boolean {
        if (session.state.value.user?.totpEnabled != false) return true
        runCatching { session.loadMe() }
        return session.state.value.user?.totpEnabled != false
    }

    /** Takes the prompt away in one step: of the callers that race for it (the retry, a dismissal, a drop, the timeout) exactly one gets it and so exactly one of run and onDenied happens. */
    private fun takePrompt(): ReauthPrompt? = takeAged()?.first

    /** The same, with the prompt's age at the moment it was taken (read in the same step, so it is the age of this prompt and no later one). */
    private fun takeAged(): Pair<ReauthPrompt, Long>? = synchronized(this) {
        val prompt = mutablePrompt.getAndUpdate { null } ?: return@synchronized null
        cancelExpiry()
        prompt to clock() - raisedAt
    }

    /** Test seam: runs just before a prompt's expiry is armed. */
    @Volatile internal var beforeArm: ((ReauthPrompt) -> Unit)? = null

    /** The sign-in steps that are out right now (a password, a code, a passkey): the prompt does not expire under one. */
    private val stepsInFlight = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * The person is working on the prompt (typing in it, a step finished): the time counts from now. A prompt expires after [promptTtlMs] without
     * activity, not that long after it was raised.
     */
    fun promptActivity() {
        synchronized(this) { mutablePrompt.value?.let { armExpiry(it) } }
    }

    /** Work the person is doing for the prompt that is not a request of the store's own (the system's passkey sheet): the prompt does not expire under it. */
    suspend fun <T> working(block: suspend () -> T): T = step(block)

    private suspend fun <T> step(block: suspend () -> T): T {
        stepsInFlight.incrementAndGet()
        try {
            return block()
        } finally {
            stepsInFlight.decrementAndGet()
            promptActivity()
        }
    }

    private fun armExpiry(prompt: ReauthPrompt) {
        beforeArm?.invoke(prompt)
        synchronized(this) {
            expiryJob?.cancel()
            expiryJob = scope.launch {
                while (true) {
                    kotlinx.coroutines.delay(promptTtlMs)
                    if (stepsInFlight.get() == 0 || clock() - raisedAt >= promptMaxMs) { deny(prompt); return@launch }
                }
            }
        }
    }

    private fun cancelExpiry() { synchronized(this) { expiryJob?.cancel(); expiryJob = null } }

    /** Denies this prompt if it is still the one up (a prompt that was already taken is not touched). */
    private fun deny(prompt: ReauthPrompt) {
        val taken = synchronized(this) { mutablePrompt.compareAndSet(prompt, null).also { if (it) cancelExpiry() } }
        if (taken) prompt.onDenied()
    }

    /** The prompt is denied if no screen that can show it is there when [hostGraceMs] is over (another may attach within it). */
    private fun denyIfNoHostLater(prompt: ReauthPrompt? = mutablePrompt.value) {
        // The prompt this timer was started for: a timer of an earlier prompt never denies a newer one before its own grace is over.
        prompt ?: return
        scope.launch {
            kotlinx.coroutines.delay(hostGraceMs)
            if (hosts.get() == 0) deny(prompt)
        }
    }

    /** A screen that can show the sign-in prompt is on screen (see ReauthHost); the prompt is denied when none is for [hostGraceMs] while it is up. */
    fun hostAttached() { hosts.incrementAndGet() }

    fun hostDetached() {
        if (hosts.decrementAndGet() > 0) return
        denyIfNoHostLater()
    }

    /** The prompt is dismissed: the action does not run and the state stays as it was. */
    fun dismissReauth() { takePrompt()?.onDenied?.invoke() }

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
    suspend fun reauthenticate(password: String, humanToken: String?): ReauthStep = step { reauthenticateNow(password, humanToken) }

    private suspend fun reauthenticateNow(password: String, humanToken: String?): ReauthStep {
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

    suspend fun reauthenticateWithCode(token: Secret, code: String) = step { reauthenticateWithCodeNow(token, code) }

    private suspend fun reauthenticateWithCodeNow(token: Secret, code: String) {
        val result: AuthResult = api.post("v1/auth/mfa", jsonBody("mfa_token" to token.reveal(), "code" to cleanCode(code)), WorkspaceScope.None, authorized = false)
        val previous = pendingPrevious
        pendingPrevious = null
        adopt(result, previous)
    }

    /** The sign-in is done: the retry runs in the container's scope, whatever screen is showing (a failure goes to the prompt's own reporter). */
    fun finishReauth() {
        scope.launch {
            try {
                retryAfterReauth()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // A prompt without a reporter has nobody to tell; the change was not made.
            }
        }
    }

    /** Runs the retry of the prompt that asked for the sign-in, once it is done. */
    suspend fun retryAfterReauth() {
        val (prompt, age) = takeAged() ?: return
        // The cap is absolute: a prompt raised more than [promptMaxMs] ago is never retried, whatever step was in flight when it ran out.
        if (age >= promptMaxMs) { prompt.onDenied(); return }
        // A prompt raised under another account or workspace is never run: its action belongs to a session or a workspace that is not the open one.
        if (!isOpen(prompt)) { prompt.onDenied(); return }
        val failed = prompt.onFailed
        if (failed == null) { prompt.retry(); return }
        try {
            prompt.retry()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            failed(error)
        }
    }

    private fun isOpen(prompt: ReauthPrompt): Boolean =
        (prompt.accountId == null || prompt.accountId == session.state.value.activeAccountId) &&
            (prompt.workspaceId == null || prompt.workspaceId == session.state.value.workspace?.id)

    /** Whether the prompt on screen belongs to the open account and workspace; a stale one is dropped (account or workspace switch, sign-out). */
    fun dropStalePrompt() {
        val prompt = mutablePrompt.value ?: return
        if (!isOpen(prompt)) deny(prompt)
    }

    // MARK: Signing in again with a passkey

    /** Starts a passkey sign-in for the recent-sign-in check: the options for the system sheet. */
    suspend fun beginPasskeyReauth(): PasskeyBegin = api.post("v1/auth/passkey/login/begin", null, WorkspaceScope.None, authorized = false)

    /**
     * Finishes it with the credential the system made: the new session replaces this device's earlier one, but only when it is for the person
     * who is signed in here. The begin call is a discoverable sign-in (it takes no list of allowed credentials), so the person the passkey
     * belongs to is read from the answer: a session of anyone else is ended and refused ([ReauthMismatch]) and the open session is untouched.
     * [ReauthStep.Code] when the account's second factor is still asked.
     */
    suspend fun reauthenticateWithPasskey(token: Secret, credential: JsonElement): ReauthStep = step { reauthenticateWithPasskeyNow(token, credential) }

    private suspend fun reauthenticateWithPasskeyNow(token: Secret, credential: JsonElement): ReauthStep {
        val previous = currentSessionId()
        val result: AuthResult = api.post("v1/auth/passkey/login/finish", jsonBody("passkey_token" to token.reveal(), "credential" to credential), WorkspaceScope.None, authorized = false)
        val mfa = result.mfaToken
        if (result.mfaRequired && mfa != null) { pendingPrevious = previous; return ReauthStep.Code(mfa) }
        adopt(result, previous)
        return ReauthStep.Done
    }

    private suspend fun adopt(result: AuthResult, previous: String?) {
        if (result.accessToken == null) throw ApiError.Decoding()
        // The sign-in must be for the person who is signed in: anything else (a passkey of another account, the other account's password) is
        // ended on the server and never adopted, so the open session and everything it can reach stay as they were.
        // Who is signed in here is read again if it is not known yet; a sign-in that cannot be matched is refused in neutral words.
        if (session.state.value.user?.id == null) runCatching { session.loadMe() }
        val open = session.state.value.user?.id
        val got = result.user?.id
        if (open == null || got == null) throw ReauthMismatch(endForeign(result), unknown = true)
        if (got != open) throw ReauthMismatch(endForeign(result))
        api.adopt(result)
        // The session this device used before is ended, so one device keeps one session.
        if (previous != null) runCatching { api.delete("v1/me/sessions/$previous", workspace = WorkspaceScope.None) }
        runCatching { session.loadMe() }
    }

    /** Ends the session a refused sign-in created (with its own refresh token); false when the server could not be told. */
    private suspend fun endForeign(result: AuthResult): Boolean {
        val token = result.refreshToken?.takeIf { !it.isEmpty } ?: return false
        return try {
            api.post<EmptyBody>("v1/auth/logout", jsonBody("refresh_token" to token.reveal()), WorkspaceScope.None, authorized = false)
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun currentSessionId(): String? = try {
        sessions().firstOrNull { it.current == true }?.id
    } catch (_: ApiError) {
        null
    }


    companion object {
        const val PROMPT_TTL_MS = 3 * 60_000L
        const val PROMPT_MAX_MS = 10 * 60_000L
        const val HOST_GRACE_MS = 2_000L
    }
}
