package de.swovo.opendesk.core.session

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.instance.InstanceResolver
import de.swovo.opendesk.core.model.AuthConfig
import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.PasskeyBegin
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonElement

/** What a sign-in step asks for next. */
sealed interface SignInOutcome {
    /** In: the account is filed and open. [changePassword] when the server says the password no longer meets its rules. */
    data class SignedIn(val changePassword: Boolean = false) : SignInOutcome
    data class Mfa(val token: Secret) : SignInOutcome
    data class Link(val token: Secret, val email: String) : SignInOutcome
}

/** The server a sign-in is for and its options. */
data class AuthFlowState(val instance: Instance, val authConfig: AuthConfig? = null, val authConfigError: String? = null)

/** What the sign-in screens call. */
interface AuthActions {
    val state: StateFlow<AuthFlowState>
    suspend fun loadAuthConfig()
    /** Reads the typed address's config and moves the sign-in to that server. */
    suspend fun chooseServer(raw: String)
    suspend fun signIn(email: String, password: String, humanToken: String?): SignInOutcome
    suspend fun verifyMfa(token: Secret, code: String)
    suspend fun register(name: String, email: String, password: String, humanToken: String?): SignInOutcome
    suspend fun forgotPassword(email: String, humanToken: String?)
    suspend fun linkAccount(token: Secret, password: String): SignInOutcome
    /** Begins a sign-in at [provider]; the address to open in a browser tab. */
    fun oauthStartUrl(provider: String): String
    /** What came back from the provider (the app received its callback). */
    val oauthResults: SharedFlow<OAuthOutcome>
    suspend fun exchangeOAuth(code: Secret, verifier: Secret): SignInOutcome
    suspend fun beginPasskey(): PasskeyBegin
    suspend fun finishPasskey(token: Secret, credential: JsonElement): SignInOutcome
}

/**
 * One run of signing in: the server it is for and every way in (password, two-factor, linking,
 * registration, and later OAuth and passkeys). The signed-out screen has one; "Add another
 * account" makes its own, so the open account keeps working until the new one is in. Its client
 * holds the new session's refresh token in memory only; once the server answers with a session
 * the client is handed to the [SessionStore] to become an account. The human check is the
 * instance's Turnstile token, sent as `turnstile_token`; no other proof is ever sent.
 */
class SignInFlow(
    private val session: SessionStore,
    private val resolver: InstanceResolver,
    private val oauth: OAuthSignIn,
    instance: Instance,
    config: AuthConfig? = null,
    val adding: Boolean,
) : AuthActions {
    private val mutableState = MutableStateFlow(AuthFlowState(instance, config))
    override val state: StateFlow<AuthFlowState> = mutableState.asStateFlow()
    @Volatile private var api: ApiClient = session.newSignInClient(instance)

    override suspend fun loadAuthConfig() {
        val target = mutableState.value.instance
        try {
            val config = resolver.authConfig(target.apiUrl)
            mutableState.update { if (it.instance == target) it.copy(authConfig = config, authConfigError = null) else it }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            mutableState.update { if (it.instance == target) it.copy(authConfigError = error.userMessage.takeIf { _ -> error is ApiError } ?: (error.message ?: "Couldn't reach that server.")) else it }
        }
    }

    override suspend fun chooseServer(raw: String) {
        val (instance, config) = resolver.resolve(raw)
        useInstance(instance, config)
    }

    /** Moves the sign-in to another server. */
    suspend fun useInstance(next: Instance, config: AuthConfig?) {
        if (!adding) session.rememberInstance(next, config)
        mutableState.value = AuthFlowState(next, config)
        api = session.newSignInClient(next)
        if (config == null) loadAuthConfig()
    }

    // MARK: Steps

    /** The token for a protected request, or null when the instance has no human check. */
    private suspend fun humanCheck(token: String?): String? {
        val config = mutableState.value.authConfig ?: run {
            loadAuthConfig()
            mutableState.value.authConfig ?: throw ApiError.Transport(ApiError.Kind.CannotReach)
        }
        if (!config.humanCheckRequired) return null
        return token ?: throw SignInException(SignInException.Kind.HumanCheckMissing)
    }

    override suspend fun signIn(email: String, password: String, humanToken: String?): SignInOutcome {
        val proof = humanCheck(humanToken)
        val result: AuthResult = api.post(
            "v1/auth/login", jsonBody("email" to email, "password" to password, "turnstile_token" to proof), WorkspaceScope.None, authorized = false,
        )
        return complete(result)
    }

    override suspend fun verifyMfa(token: Secret, code: String) {
        val result: AuthResult = api.post("v1/auth/mfa", jsonBody("mfa_token" to token.reveal(), "code" to cleanCode(code)), WorkspaceScope.None, authorized = false)
        complete(result)
    }

    override suspend fun register(name: String, email: String, password: String, humanToken: String?): SignInOutcome {
        val proof = humanCheck(humanToken)
        val result: AuthResult = api.post(
            "v1/auth/register", jsonBody("name" to name, "email" to email, "password" to password, "turnstile_token" to proof), WorkspaceScope.None, authorized = false,
        )
        return complete(result)
    }

    override suspend fun forgotPassword(email: String, humanToken: String?) {
        val proof = humanCheck(humanToken)
        api.post<EmptyBody>("v1/auth/password/forgot", jsonBody("email" to email, "turnstile_token" to proof), WorkspaceScope.None, authorized = false)
    }

    override suspend fun linkAccount(token: Secret, password: String): SignInOutcome {
        val result: AuthResult = api.post("v1/auth/oauth/link", jsonBody("link_token" to token.reveal(), "password" to password), WorkspaceScope.None, authorized = false)
        return complete(result)
    }

    override fun oauthStartUrl(provider: String): String = oauth.begin(mutableState.value.instance, provider).toString()

    override val oauthResults: SharedFlow<OAuthOutcome> get() = oauth.results

    override suspend fun exchangeOAuth(code: Secret, verifier: Secret): SignInOutcome {
        val result: AuthResult = api.post("v1/auth/oauth/exchange", jsonBody("code" to code.reveal(), "code_verifier" to verifier.reveal()), WorkspaceScope.None, authorized = false)
        return complete(result)
    }

    override suspend fun beginPasskey(): PasskeyBegin = api.post("v1/auth/passkey/login/begin", null, WorkspaceScope.None, authorized = false)

    override suspend fun finishPasskey(token: Secret, credential: JsonElement): SignInOutcome {
        val result: AuthResult = api.post("v1/auth/passkey/login/finish", jsonBody("passkey_token" to token.reveal(), "credential" to credential), WorkspaceScope.None, authorized = false)
        return complete(result)
    }

    private suspend fun complete(result: AuthResult): SignInOutcome {
        val link = result.linkToken
        if (result.linkRequired && link != null) return SignInOutcome.Link(link, result.email.orEmpty())
        val mfa = result.mfaToken
        if (result.mfaRequired && mfa != null) return SignInOutcome.Mfa(mfa)
        if (result.accessToken == null) throw ApiError.Decoding()
        // A server that does not know this app as a native client answers with the refresh token in a cookie this app never keeps: the session would end with the app.
        if (result.refreshToken?.isEmpty != false) throw SignInException(SignInException.Kind.NoRefreshToken)
        val client = api
        client.adopt(result)
        // The session now belongs to the account; another try starts on a client of its own.
        api = session.newSignInClient(mutableState.value.instance)
        session.signedIn(client, mutableState.value.authConfig)
        if (result.changePassword) session.requirePasswordChange()
        return SignInOutcome.SignedIn(result.changePassword)
    }
}
