package de.swovo.opendesk.core.session

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.security.Pkce
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.HttpUrl
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicReference

/** What a sign-in at a provider came back with. */
sealed interface OAuthOutcome {
    /** The one-time code and the verifier that goes with it to `POST /v1/auth/oauth/exchange`. */
    class Code(val code: Secret, val verifier: Secret) : OAuthOutcome {
        override fun toString() = "OAuthOutcome.Code(***)"
    }

    data class Failure(val reason: Reason, val providerCode: String? = null) : OAuthOutcome

    enum class Reason { Cancelled, Provider, StateMismatch, NoCode }

    /** The person-facing line; null for a cancellation the person made. */
    val message: String?
        get() = (this as? Failure)?.let { failure ->
            when (failure.reason) {
                Reason.Cancelled -> null
                Reason.Provider -> when (failure.providerCode) {
                    "access_denied" -> "Sign-in was cancelled at the provider."
                    "email_unverified" -> "That account's email isn't verified with the provider."
                    "signup_disabled" -> "This server only accepts invited people."
                    "account_disabled" -> "That account can't sign in."
                    else -> "The provider didn't complete the sign-in. Try again."
                }
                Reason.StateMismatch, Reason.NoCode -> "The sign-in didn't finish. Try again."
            }
        }
}

/**
 * Native OAuth: the provider runs in a browser tab and the server sends the result to
 * `opendesk://auth/callback?code=…&state=…` (contracts/native.md). One attempt is pending at a
 * time. It holds a fresh PKCE verifier and a fresh `state`; a callback is accepted only for the
 * exact callback address, only while an attempt is pending, and only with the attempt's `state`.
 * Completing takes the attempt, so a verifier and a callback each work once.
 */
class OAuthSignIn(private val random: SecureRandom = SecureRandom()) {
    private class Attempt(val verifier: Secret, val state: String)

    private val pending = AtomicReference<Attempt?>(null)
    private val mutableResults = MutableSharedFlow<OAuthOutcome>(extraBufferCapacity = 4)
    /** Outcomes of callbacks the app received; only a sign-in that started an attempt acts on them. */
    val results: SharedFlow<OAuthOutcome> = mutableResults.asSharedFlow()

    /** Starts an attempt (replacing any earlier one) and returns the address to open in the browser tab. */
    fun begin(instance: Instance, provider: String): HttpUrl {
        require(PROVIDER.matches(provider)) { "malformed provider id" }
        val attempt = Attempt(Pkce.verifier(random), Pkce.state(random))
        pending.set(attempt)
        return instance.apiUrl.newBuilder()
            .addPathSegments("v1/auth/oauth/$provider/start")
            .addQueryParameter("client", "native")
            .addQueryParameter("code_challenge", Pkce.challenge(attempt.verifier.reveal()))
            .addQueryParameter("state", attempt.state)
            .addQueryParameter("redirect_to", "/inbox")
            .build()
    }

    fun cancel() { pending.set(null) }

    val isPending: Boolean get() = pending.get() != null

    /** Handles a callback address; null when it is not the OAuth callback at all (nothing is consumed). */
    fun complete(callback: String): OAuthOutcome? {
        val uri = try {
            URI(callback)
        } catch (_: Exception) {
            return null
        }
        if (!isCallbackShape(uri)) return null
        val attempt = pending.getAndSet(null) ?: return null
        val query = parseQuery(uri.rawQuery)
        val state = query["state"]
        if (state == null || !MessageDigest.isEqual(state.toByteArray(), attempt.state.toByteArray())) {
            return OAuthOutcome.Failure(OAuthOutcome.Reason.StateMismatch)
        }
        query["error"]?.let { return OAuthOutcome.Failure(OAuthOutcome.Reason.Provider, it.take(64)) }
        val code = query["code"]
        if (code.isNullOrEmpty() || code.length > MAX_CODE) return OAuthOutcome.Failure(OAuthOutcome.Reason.NoCode)
        return OAuthOutcome.Code(Secret(code), attempt.verifier)
    }

    /** Handles a callback and tells every listener its outcome. Returns whether it was the OAuth callback. */
    fun onCallback(callback: String): Boolean {
        val outcome = complete(callback) ?: return false
        mutableResults.tryEmit(outcome)
        return true
    }

    companion object {
        private val PROVIDER = Regex("^[a-z0-9_-]{1,32}$")
        private const val MAX_CODE = 4096

        /** Exactly `opendesk://auth/callback`: no user information, no port, no other path, no fragment. */
        fun isCallbackShape(uri: URI): Boolean =
            uri.scheme == "opendesk" && uri.host == "auth" && uri.rawPath == "/callback" && uri.rawUserInfo == null && uri.port == -1 && uri.rawFragment == null

        private fun parseQuery(raw: String?): Map<String, String> {
            if (raw.isNullOrEmpty()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (pair in raw.split('&')) {
                val key = pair.substringBefore('=')
                if (key.isEmpty() || key in out) continue
                out[URLDecoder.decode(key, "UTF-8")] = URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
            }
            return out
        }
    }
}
