package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.UserFacing
import de.swovo.opendesk.core.net.isCancellation
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.stores.AccountStore
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.settings.Invalid
import de.swovo.opendesk.core.stores.settings.SettingsText

/**
 * Every sensitive change goes through here. The action runs once; only the API's own answers (`reauth_required`, `mfa_required`) ask for the
 * password (or a passkey, or the code), after which the SAME closure runs again. The client never decides a check is unnecessary and never
 * skips one. A dismissed prompt leaves the old state ([Outcome.Denied]); a retry that fails is reported as text and never thrown into a screen's scope.
 *
 * The server stores the answer to every request that carries an idempotency key (a refusal below 500 too) and replays it for the same key. So the
 * refusal that asks for a sign-in must not be replayed to the retry: the [keys] of the action are reset when that answer comes, and the closure
 * takes its key from them again ([AttemptKey.forBody]) on the retry. A genuine failure (a timeout, a 5xx) keeps its key. Before the retry
 * [live] is asked again: if the account or workspace that raised it is no longer open, the action never runs.
 */
class StepUp(private val accounts: AccountStore) {
    sealed interface Outcome<out T> {
        data class Done<T>(val value: T) : Outcome<T>
        /** The prompt is up; the final result arrives through the same callback. */
        data object Asked : Outcome<Nothing>
        data class Failed(val message: String, val error: Throwable? = null) : Outcome<Nothing>
        data object Denied : Outcome<Nothing>
    }

    /** [onResult] gets `Asked` at most once, then exactly one of Done, Failed or Denied. */
    suspend fun <T> run(action: suspend () -> T, live: () -> Boolean = { true }, keys: List<AttemptKey> = emptyList(), onResult: (Outcome<T>) -> Unit) {
        val once = java.util.concurrent.atomic.AtomicBoolean(false)
        fun finish(outcome: Outcome<T>) { if (once.compareAndSet(false, true)) onResult(outcome) }
        val first = java.util.concurrent.atomic.AtomicBoolean(true)
        val body: suspend () -> Unit = {
            // The retry (not the first run) first asks whether the binding that raised the prompt is still the open one.
            if (!first.compareAndSet(true, false) && !live()) throw Invalid(SettingsText.ENDED)
            val value = try {
                action()
            } catch (error: ApiError.Problem) {
                if (error.code == "reauth_required" || error.code == "mfa_required") keys.forEach { it.reset() }
                throw error
            }
            // The keys are reset here, before the caller hears of the success: a caller that was cancelled meanwhile never runs code after its wait.
            keys.forEach { it.reset() }
            finish(Outcome.Done(value))
        }
        try {
            accounts.withReauth(
                onDenied = { finish(Outcome.Denied) },
                onFailed = { error -> finish(Outcome.Failed(failureText(error), error)) },
                action = body,
            )
            if (accounts.reauthPrompt.value != null && !once.get()) onResult(Outcome.Asked)
        } catch (error: Throwable) {
            if (error.isCancellation) throw error
            finish(Outcome.Failed(failureText(error), error))
        }
    }

    /** The person dismissed the sign-in prompt: nothing was changed. */
    class DeniedException : Exception("Cancelled. Nothing was changed."), UserFacing

    /** The action failed with a fixed or typed line (never request data). */
    class FailedException(message: String, val error: Throwable?) : Exception(message), UserFacing

    /**
     * [run] for a caller that waits for the end: returns the action's value, or throws [DeniedException] / [FailedException] (a cancelled caller
     * leaves the prompt as it is; the action still runs once the person signs in). The same closure runs again after a sign-in, so a key it holds is reused.
     */
    suspend fun <T> await(live: () -> Boolean, vararg keys: AttemptKey, action: suspend () -> T): T {
        val done = kotlinx.coroutines.CompletableDeferred<Outcome<T>>()
        run(action, live, keys.toList()) { outcome -> if (outcome !is Outcome.Asked) done.complete(outcome) }
        return when (val outcome = done.await()) {
            is Outcome.Done -> outcome.value
            is Outcome.Failed -> throw FailedException(outcome.message, outcome.error)
            Outcome.Denied -> throw DeniedException()
            Outcome.Asked -> error("unreachable")
        }
    }

    companion object {
        /** A fixed or typed message: a step-up that asks again after the sign-in is not retried in a loop. */
        fun failureText(error: Throwable): String = when {
            error is ApiError.Problem && (error.code == "reauth_required" || error.code == "mfa_required") -> "Couldn't confirm it's you. Try again."
            else -> error.userMessage
        }
    }
}
