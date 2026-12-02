package de.swovo.opendesk.core.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** What the server's rate-limit headers said (`RateLimit-Limit`, `-Remaining`, `-Reset`). */
data class RateLimitInfo(val limit: Int?, val remaining: Int?, val resetSeconds: Int?)

/**
 * A failure of an API call. The message is always the person-facing line, built from stable
 * codes and the server's own problem `detail`; it never holds a request, a header or a token.
 */
sealed class ApiError(message: String) : IOException(message) {
    /** An RFC 9457 problem from the API. */
    class Problem(
        val status: Int,
        val code: String?,
        val title: String?,
        val detail: String?,
        val fieldErrors: List<FieldError> = emptyList(),
        val requestId: String? = null,
        val retryAfterSeconds: Int? = null,
        val rateLimit: RateLimitInfo? = null,
    ) : ApiError(describe(status, code, title, detail, fieldErrors))

    /** No answer at all (offline, DNS, TLS, timeout). */
    class Transport(val kind: Kind) : ApiError(kind.message)

    /** The server answered with something this app does not understand. */
    class Decoding : ApiError("The server sent an answer this app doesn't understand. Update the app or try again.")

    /** The session ended: the refresh token was revoked, rotated elsewhere or expired. */
    class SignedOut : ApiError("Your session ended. Sign in again.")

    enum class Kind(val message: String) {
        Timeout("The server took too long to answer."),
        CannotReach("Couldn't reach the server."),
        Certificate("The server's certificate isn't trusted."),
        Connection("Something went wrong with the connection."),
    }

    @Serializable
    data class FieldError(val message: String? = null, val location: String? = null)

    val isUnauthenticated: Boolean get() = this is Problem && status == 401 && (code == null || code == "unauthenticated")
    val statusOrZero: Int get() = (this as? Problem)?.status ?: 0
    val problemCode: String? get() = (this as? Problem)?.code

    @Serializable
    internal data class ProblemBody(
        val title: String? = null,
        val detail: String? = null,
        val code: String? = null,
        @SerialName("errors") val errors: List<FieldError>? = null,
    )

    companion object {
        fun transport(error: IOException): Transport = Transport(
            when (error) {
                is SocketTimeoutException -> Kind.Timeout
                is UnknownHostException -> Kind.CannotReach
                is SSLException -> Kind.Certificate
                is java.net.ConnectException -> Kind.CannotReach
                else -> Kind.Connection
            },
        )

        private fun describe(status: Int, code: String?, title: String?, detail: String?, fieldErrors: List<FieldError>): String {
            when (code) {
                "invalid_credentials" -> return "That email and password don't match."
                "invalid_code" -> return "That code didn't work. Try a fresh one."
                "mfa_required" -> return "Sign in again with your two-factor code to do this."
                "reauth_required" -> return "This needs a sign-in from the last 12 hours. Sign in again to confirm it's you."
                "captcha_failed" -> return "This device couldn't be verified. Try again, or sign in another way."
                "rate_limited" -> return "Too many tries. Wait a moment and try again."
                "email_taken" -> return "An account with that email already exists."
                "signup_disabled" -> return "This server only accepts invited people."
                "weak_password", "password_breached" -> return detail?.takeIf { it.isNotEmpty() } ?: "Choose a different password."
                "workspace_required" -> return "Pick a workspace first."
                "forbidden" -> return "You don't have access to that."
                "not_found" -> return "That isn't here any more."
                "sole_owner" -> return "Transfer or delete the workspaces you own with other members first."
                "too_many_accounts" -> return "You're signed in to the most accounts this app holds. Sign out of one, then try again."
                "push_unavailable" -> return "This server doesn't send push notifications to this phone."
            }
            if (!detail.isNullOrEmpty()) return detail
            fieldErrors.firstOrNull()?.message?.takeIf { it.isNotEmpty() }?.let { return it }
            return when {
                status == 401 -> "Your session ended. Sign in again."
                status == 403 -> "You don't have access to that."
                status == 404 -> "That isn't here any more."
                status == 409 -> "Someone changed this at the same time. Refresh and try again."
                status == 429 -> "Too many requests. Wait a moment."
                status >= 500 -> "The server had a problem. Try again in a moment."
                else -> title?.takeIf { it.isNotEmpty() } ?: "Something went wrong."
            }
        }
    }
}

/** An exception whose message was written for a person (never built from request data). */
interface UserFacing

/** A person-facing line for any failure. */
val Throwable.userMessage: String
    get() = when (this) {
        is ApiError -> message ?: "Something went wrong."
        is UserFacing -> message ?: "Something went wrong."
        is IOException -> ApiError.transport(this).message ?: "Something went wrong."
        else -> "Something went wrong."
    }

val Throwable.isCancellation: Boolean get() = this is kotlinx.coroutines.CancellationException
