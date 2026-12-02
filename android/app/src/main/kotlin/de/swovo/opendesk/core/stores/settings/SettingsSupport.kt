package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.stores.Bound
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/** Fixed lines the settings stores say; none is built from what a person typed or from a server's free text. */
object SettingsText {
    const val BUSY = "Hold on, the last change is still being saved."
    const val ENDED = "This account or workspace isn't open any more. Nothing was changed."
    const val GONE = "That isn't here any more."
    const val KEY_LOST = "The key was made, but you left before its secret could be shown. Revoke it and make a new one."
    const val HOOK_LOST = "The webhook was made, but you left before its signing secret could be shown. Delete it and make a new one."
    const val CHANGED = "This changed while you were editing. Your edit was not saved: look at it again and save once more."
    const val REORDER_STALE = "The order changed somewhere else. It was read again: try once more."
    const val WIDGET_LOST = "The secret was replaced, but you left before it could be shown. Rotate it again to see a new one."
    const val CODES_LOST = "Two-factor is on, but you left before the recovery codes were shown. Turn it off and on again to get new ones."
}

/** Who a secret of this binding belongs to: the account, and the workspace for a workspace's. A secret is shown only while that is still the open one. */
internal fun Bound.accountOwner() = de.swovo.opendesk.core.settings.SecretPresenter.Owner(owner.id, null)
internal fun Bound.workspaceOwner() = de.swovo.opendesk.core.settings.SecretPresenter.Owner(owner.id, workspaceId)

/** Turns what the presenter said into the fixed line a person reads when the secret could not be shown: busy, or the owner left (the secret is dropped, never shown to someone else). */
internal fun de.swovo.opendesk.core.settings.ShowResult.orThrow(busy: String, lost: String) {
    when (this) {
        de.swovo.opendesk.core.settings.ShowResult.Shown -> Unit
        de.swovo.opendesk.core.settings.ShowResult.Busy -> throw Invalid(busy)
        de.swovo.opendesk.core.settings.ShowResult.Stale -> throw Invalid(lost)
    }
}

/** What a sign-in retry asks before it runs again: is the account (and workspace) that raised it still the open one. */
internal val Bound.workspaceCheck: () -> Boolean get() = { live() }
internal val Bound.accountCheck: () -> Boolean get() = { accountLive() }

/** A refusal the store makes before sending (a field the server would refuse): fixed text written for a person. */
class Invalid(message: String) : Exception(message), de.swovo.opendesk.core.net.UserFacing

/**
 * One send at a time per store: the claim is taken before anything waits and released in `finally`, so a double tap sends once (lesson 19).
 * The binding is checked before the request, so nothing typed in one account or workspace is sent under another (lesson 1). Returns the person-facing
 * line when it failed, null when it worked; a cancelled caller is rethrown.
 */
class Sender(private val bound: Bound, private val workspaceLevel: Boolean = true) {
    private val claim = AtomicBoolean(false)

    val busy: Boolean get() = claim.get()

    suspend fun act(block: suspend () -> Unit): String? {
        if (!claim.compareAndSet(false, true)) return SettingsText.BUSY
        try {
            if (!(if (workspaceLevel) bound.live() else bound.accountLive())) return SettingsText.ENDED
            block()
            return null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            return error.userMessage
        } finally {
            claim.set(false)
        }
    }

    /** Like [act] with the typed failure kept, for a store that maps a `403` or a `404` itself. */
    suspend fun <T> attempt(block: suspend () -> T): Result<T?> {
        if (!claim.compareAndSet(false, true)) return Result.failure(Invalid(SettingsText.BUSY))
        try {
            if (!(if (workspaceLevel) bound.live() else bound.accountLive())) return Result.failure(Invalid(SettingsText.ENDED))
            return Result.success(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            return Result.failure(error)
        } finally {
            claim.set(false)
        }
    }
}

internal val Throwable.statusOrZero: Int get() = (this as? ApiError)?.statusOrZero ?: ((this as? de.swovo.opendesk.core.settings.StepUp.FailedException)?.error as? ApiError)?.statusOrZero ?: 0

/** The line for a refused upload: typed by status, never the server's free text. */
internal fun uploadLine(failure: Throwable): String = when (failure.statusOrZero) {
    413 -> "That image is too large. Pick a smaller one."
    422 -> "That image can't be used. Pick a PNG, JPEG, GIF or WebP image."
    429 -> "Too many uploads. Wait a moment and try again."
    else -> failure.userMessage
}

/** The id a settings text is sealed under: page, mode, target and a digest of the workspace (a plain id, so it passes the id check; lesson 20). */
object SettingsDrafts {
    fun id(page: String, mode: String, target: String?, workspaceId: String): String {
        val ws = java.security.MessageDigest.getInstance("SHA-256").digest(workspaceId.toByteArray()).take(4).joinToString("") { "%02x".format(it) }
        return listOf(page, mode, target ?: "new", ws).joinToString("-")
    }
}

/** Reads a list through its cursor (100 at a time, at most [maxPages] pages): one page is not the whole list. */
internal suspend inline fun <reified T> de.swovo.opendesk.core.net.ApiClient.allPages(
    path: String,
    workspace: de.swovo.opendesk.core.net.WorkspaceScope,
    maxPages: Int = 20,
): List<T> {
    val out = mutableListOf<T>()
    var cursor: String? = null
    repeat(maxPages) {
        val query = buildMap { put("limit", "100"); cursor?.let { put("cursor", it) } }
        val page: de.swovo.opendesk.core.model.Page<T> = get(path, query, workspace)
        out += page.data
        cursor = page.nextCursor ?: return out
    }
    return out
}
