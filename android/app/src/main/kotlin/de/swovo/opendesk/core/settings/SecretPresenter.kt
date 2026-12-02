package de.swovo.opendesk.core.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What a clear of the clipboard found. */
enum class ClearResult {
    /** Our clip was on it and is gone. */
    Cleared,
    /** The clip can be read and is not ours (the person copied something since): left alone, and no longer ours to track. */
    NotOurs,
    /** The clip cannot be read now (Android 10 and up give it only to the window that has focus): nothing was cleared, try again with focus. */
    Unreadable,
}

/** The system clipboard as the presenter needs it. */
interface SecretClipboard {
    fun copy(text: String)
    /**
     * Clears the clip only when it can be read and is the one [copy] made (its label and the time it was made). An unreadable clip is never cleared:
     * it may be something the person copied since (the code from an authenticator app, say), so the answer is [ClearResult.Unreadable] and the caller
     * tries again when the window has focus.
     */
    fun clearIfOurs(): ClearResult
}

/** The clipboard flagged as sensitive (a keyboard or a clipboard preview does not show it) and labelled, so only our own clip is cleared. */
class AndroidSecretClipboard(private val context: Context) : SecretClipboard {
    private val manager get() = context.getSystemService(ClipboardManager::class.java)
    /** When the clip we made was created (`ClipDescription.timestamp`), read back at copy time, when the window has focus; -1 when it could not be read. */
    @Volatile private var copiedAt = -1L

    override fun copy(text: String) {
        val clip = ClipData.newPlainText(LABEL, text)
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        manager?.setPrimaryClip(clip)
        copiedAt = runCatching { manager?.primaryClipDescription?.timestamp }.getOrNull() ?: -1L
    }

    override fun clearIfOurs(): ClearResult {
        val m = manager ?: return ClearResult.NotOurs
        val description = runCatching { m.primaryClipDescription }.getOrNull()
        return when (verdict(description != null, description?.label?.toString(), description?.timestamp ?: -1L, copiedAt)) {
            Verdict.Unreadable -> ClearResult.Unreadable
            Verdict.NotOurs -> ClearResult.NotOurs
            Verdict.Ours -> if (runCatching { m.clearPrimaryClip(); true }.getOrDefault(false)) ClearResult.Cleared else ClearResult.Unreadable
        }
    }

    internal enum class Verdict { Ours, NotOurs, Unreadable }

    companion object {
        const val LABEL = "opendesk-secret"
        /**
         * Unreadable (no description: no window focus, or nothing on the clipboard) is told apart from readable-and-not-ours. A readable clip is ours
         * only with our label and the time we made it (a clip with the same label made later is not the one we copied; [copiedAt] -1 compares the label only).
         */
        internal fun verdict(readable: Boolean, label: String?, timestamp: Long, copiedAt: Long): Verdict = when {
            !readable -> Verdict.Unreadable
            label == LABEL && (copiedAt < 0 || timestamp == copiedAt) -> Verdict.Ours
            else -> Verdict.NotOurs
        }
    }
}

/** What [SecretPresenter.offer] did. */
enum class ShowResult {
    Shown,
    /** Another secret is up (the modal overlay makes this unreachable for the person). */
    Busy,
    /** The account or workspace that asked is not the open one any more: nothing was kept. */
    Stale,
}

/**
 * Secrets the server shows once: an API key, a webhook signing secret, an authenticator seed, recovery codes, a client secret. The store that
 * receives one hands it to [offer] inside the same call and returns only what is safe to keep; no state, result, exception, log, intent or
 * saved state holds it. Memory only: [dismiss] and [wipe] drop every reference (a JVM string cannot be overwritten, so "no reference kept"
 * is the claim, and the tests assert exactly that). The screen that shows it is a full-screen overlay with the window flag set.
 *
 * A secret is tagged with the account (and the workspace, for a workspace's) that asked for it, and [offer] refuses a tag that is not the open one
 * ([ShowResult.Stale]): a request that was answered after a sign-out or a switch shows nothing.
 *
 * A trip to the background keeps it for at most [backgroundMs] (an authenticator app is another app, so turning on two-factor on one phone
 * needs the seed to outlive a visit to it). The time counts from the moment the app left, or from the moment the secret was shown if that was
 * later (a secret that arrives while the app is in the background has the same five minutes), on a monotonic clock: a timer that did not run, or a clock that
 * went backwards, never keeps it. A dismissal, an ended account, a switch of workspace and a sign-out wipe at once. The scope is the container's.
 */
class SecretPresenter(
    private val scope: CoroutineScope,
    private val clipboard: SecretClipboard,
    private val clearAfterMs: Long = 60_000,
    private val backgroundMs: Long = BACKGROUND_MS,
    private val clock: () -> Long = MONOTONIC,
    /** The account and workspace that are open now; null means no check (tests). */
    private val open: (() -> Owner?)? = null,
) {
    class Item(val label: String, val value: Secret) {
        override fun toString() = "Item($label, ***)"
    }

    enum class Kind { ApiKey, WebhookSecret, TotpSeed, RecoveryCodes, ClientSecret, InviteLink, WidgetSecret, PhoneWebhookUrl }

    /** Who asked for a secret: the account, and the workspace when it is a workspace's. */
    data class Owner(val accountId: String, val workspaceId: String? = null)

    /** What a secret on screen belongs to, as the session shows it: the open account and workspace, and whether the workspace is the one in use (the picker is not). */
    data class SessionKey(val accountId: String?, val workspaceId: String?, val ready: Boolean)

    /** A code the person types while the secret is still up (the authenticator's six digits that turn two-factor on): [submit] returns an error line, or null when it worked. */
    class CodeEntry(val label: String, val submitFor: suspend (Shown, String) -> String?) {
        /** For a submit that needs nothing of the setup it belongs to. */
        constructor(label: String, submit: suspend (String) -> String?) : this(label, { _, code -> submit(code) })

        /** The setup this entry was offered with (set when it is shown). */
        @Volatile internal var attachedTo: Shown? = null

        suspend fun submit(code: String): String? = submitFor(attachedTo ?: error("not shown"), code)
    }

    /** [qr] is the `otpauth://` address to draw as a code on the device (memory only, never a link or an intent). */
    class Shown(val title: String, val kind: Kind, val items: List<Item>, val qr: Secret? = null, val codeEntry: CodeEntry? = null, val owner: Owner? = null) {
        /** What cannot be read again: Done asks "have you saved it?" first (a seed that is not turned on yet is only abandoned). */
        val needsSavedConfirm: Boolean get() = kind != Kind.TotpSeed && kind != Kind.PhoneWebhookUrl
        override fun toString() = "Shown($title, ${items.size} items)"
    }

    /** The code field of a setup that is up: whether it is being sent and the line the server's answer gave. */
    data class CodeState(val busy: Boolean = false, val problem: String? = null)

    private val mutable = MutableStateFlow<Shown?>(null)
    val shown: StateFlow<Shown?> = mutable.asStateFlow()
    private val codeMutable = MutableStateFlow(CodeState())
    val codeState: StateFlow<CodeState> = codeMutable.asStateFlow()
    private var clearJob: Job? = null
    private var wipeJob: Job? = null
    /** Bumped whenever the background timer is armed or cancelled: a timer that was already waiting for the lock sees it is not the current one. */
    private var wipeToken = 0L
    /** That we copied (never what), when the clip is due to be cleared, and how many times it could not be read when we tried. */
    private var copied = false
    private var clipDeadline = 0L
    private var clipAttempts = 0
    /** Whether the app is in the background now: set by [background], cleared by [foreground], and not touched by a dismissal. */
    private var inBackground = false
    private var leftAt = -1L
    /** When the secret on show arrived while the app was in the background (-1 when it was shown in front). */
    private var shownAt = -1L

    private fun stale(owner: Owner?): Boolean {
        val current = open ?: return false
        if (owner == null) return true // a secret nobody claims is never kept where an account check exists
        val now = current() ?: return true
        return now.accountId != owner.accountId || (owner.workspaceId != null && owner.workspaceId != now.workspaceId)
    }

    /**
     * Shows [items] for [owner]. [ShowResult.Stale] when [owner] is not the open account or workspace, [ShowResult.Busy] when another secret is up.
     * [replacing] swaps that very secret (the seed of a setup by its own recovery codes, compared by identity, not by kind) when it is the one on screen and
     * belongs to the same [owner], in the same step.
     */
    @Synchronized fun offer(
        title: String, kind: Kind, items: List<Item>, qr: Secret? = null, codeEntry: CodeEntry? = null,
        owner: Owner? = null, replacing: Shown? = null,
    ): ShowResult {
        if (stale(owner)) return ShowResult.Stale
        val current = mutable.value
        if (current != null) {
            if (replacing == null || current !== replacing || current.owner != owner) return ShowResult.Busy
            drop()
        }
        codeMutable.value = CodeState()
        val shown = Shown(title, kind, items, qr, codeEntry, owner)
        codeEntry?.attachedTo = shown
        mutable.value = shown
        if (inBackground) {
            // It arrived while the app is away: the same five minutes, from now.
            shownAt = clock()
            armWipe()
        }
        return ShowResult.Shown
    }

    /** [offer] for a caller that only needs to know whether it is up (no owner check unless one is given). */
    @Synchronized fun show(title: String, kind: Kind, items: List<Item>, qr: Secret? = null, codeEntry: CodeEntry? = null, owner: Owner? = null): Boolean =
        offer(title, kind, items, qr, codeEntry, owner) == ShowResult.Shown

    /** Copies item [index] on the person's tap, flagged sensitive, and clears it after a while. */
    @Synchronized fun copy(index: Int) {
        val item = mutable.value?.items?.getOrNull(index) ?: return
        copyText(item.value.reveal())
    }

    /** Recovery codes only: every code, one per line, in one copy. */
    @Synchronized fun copyAll() {
        val current = mutable.value ?: return
        if (current.kind != Kind.RecoveryCodes) return
        copyText(current.items.joinToString("\n") { it.value.reveal() })
    }

    private fun copyText(text: String) {
        clipboard.copy(text)
        copied = true
        clipAttempts = 0
        clipDeadline = clock() + clearAfterMs
        clearJob?.cancel()
        clearJob = scope.launch { delay(clearAfterMs); clipTimerFired() }
    }

    /**
     * Sends the code of a setup that is up (the authenticator's six digits) in the presenter's own scope, so a screen that goes away mid-request
     * cannot lose what the server answers: the recovery codes replace the seed here whatever the screen is doing. The answer only touches the state
     * of the setup it was sent for: a newer setup's busy flag is never overwritten by a stale completion.
     */
    fun submitCode(code: String) {
        val current: Shown
        synchronized(this) {
            current = mutable.value ?: return
            if (current.codeEntry == null || codeMutable.value.busy) return
            codeMutable.value = CodeState(busy = true)
        }
        val entry = current.codeEntry!!
        scope.launch {
            val problem = try {
                entry.submitFor(current, code)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                "That didn't work. Try again."
            }
            synchronized(this@SecretPresenter) { if (mutable.value === current) codeMutable.value = CodeState(problem = problem) }
        }
    }

    @Synchronized fun dismiss() { drop() }

    /** An ended account, a switch of workspace, a sign-out: the same as dismissing. */
    @Synchronized fun wipe() { drop() }

    /** The app left the screen: a secret on show stays for [backgroundMs] at most, and one that arrives while away gets the same. */
    @Synchronized fun background() {
        inBackground = true
        leftAt = clock()
        if (mutable.value != null) armWipe()
    }

    /**
     * The app is back: a secret within its time stays; past it (a timer that did not run, a clock that went back) it is wiped. The time counts from
     * the later of the app leaving and the secret arriving. A clip whose time has come and that could not be cleared is tried again.
     */
    @Synchronized fun foreground() {
        inBackground = false
        wipeToken++
        wipeJob?.cancel(); wipeJob = null
        if (mutable.value != null) {
            val base = maxOf(leftAt, shownAt)
            val elapsed = clock() - base
            if (base >= 0L && (elapsed < 0L || elapsed >= backgroundMs)) { drop(); return }
        }
        shownAt = -1L
        retryClip()
    }

    /** The window has focus (Android 10 and up let it read the clipboard only then): a clip that could not be cleared before is tried again. */
    @Synchronized fun windowFocused() { retryClip() }

    private fun armWipe() {
        val token = ++wipeToken
        wipeJob?.cancel()
        wipeJob = scope.launch { delay(backgroundMs); wipeAfterBackground(token) }
    }

    /**
     * Wipes whatever is on screen when the session's [SessionKey] changes (the first value is only the baseline): a membership event that takes a
     * workspace away and the workspace picker fire neither `onLeave` nor `onReady`, and a secret must not stay over a context it was not made for.
     */
    fun followSession(scope: CoroutineScope, session: kotlinx.coroutines.flow.Flow<de.swovo.opendesk.core.session.SessionState>): Job =
        follow(scope, session.map { SessionKey(it.activeAccountId, it.workspace?.id, it.phase == de.swovo.opendesk.core.session.Phase.Ready) })

    fun follow(scope: CoroutineScope, keys: kotlinx.coroutines.flow.Flow<SessionKey>): Job =
        scope.launch { keys.distinctUntilChanged().drop(1).collect { wipe() } }

    /** The token of the timer that is armed now (for tests of a timer that was already waiting when the app came back). */
    internal val timerToken: Long get() = synchronized(this) { wipeToken }

    /** What a timer does when it runs; see [wipeAfterBackground]. */
    @Synchronized internal fun timerFired(token: Long) { wipeAfterBackground(token) }

    /** The timer drops the secret only if it is still the current timer and the time really is up: a timer that waited on the lock while [foreground] kept the secret does nothing. */
    @Synchronized private fun wipeAfterBackground(token: Long) {
        if (token != wipeToken || !inBackground || mutable.value == null) return
        wipeJob = null
        drop()
    }

    @Synchronized private fun clipTimerFired() { clearClipboard() }

    private fun retryClip() { if (copied && clock() >= clipDeadline) clearClipboard() }

    private fun drop() {
        mutable.value = null
        codeMutable.value = CodeState()
        shownAt = -1L
        wipeToken++
        wipeJob?.cancel(); wipeJob = null
        clearJob?.cancel(); clearJob = null
        clipDeadline = 0L // a dismissed secret's clip goes at once, or as soon as the clipboard can be read
        clearClipboard()
    }

    private fun clearClipboard() {
        if (!copied) return
        when (clipboard.clearIfOurs()) {
            ClearResult.Cleared, ClearResult.NotOurs -> { copied = false; clipDeadline = 0L; clipAttempts = 0 }
            // Never cleared blind: it may be what the person copied since. Kept for the next time the window has focus, a few times at most.
            ClearResult.Unreadable -> if (++clipAttempts >= MAX_CLIP_ATTEMPTS) { copied = false; clipDeadline = 0L; clipAttempts = 0 }
        }
    }

    companion object {
        /** How long a secret survives a trip to the background (to read a code in an authenticator app). */
        const val BACKGROUND_MS = 5 * 60_000L
        /** How many times an unreadable clip is tried before it is left alone. */
        const val MAX_CLIP_ATTEMPTS = 6
        /** Milliseconds on a clock that only moves forward and keeps counting while the phone sleeps (`SystemClock.elapsedRealtime`; the JVM's monotonic clock where Android is absent). */
        val MONOTONIC: () -> Long = { runCatching { android.os.SystemClock.elapsedRealtime() }.getOrElse { System.nanoTime() / 1_000_000 } }
    }
}
