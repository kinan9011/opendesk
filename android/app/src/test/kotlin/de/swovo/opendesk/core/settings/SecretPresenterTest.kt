package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.model.RecoveryCodes
import de.swovo.opendesk.core.model.TotpSetup
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeClipboard : SecretClipboard {
    var text: String? = null
    var ours = false
    /** False models an app without window focus on Android 10 and up: the clip cannot be read back, so it cannot be told from one the person copied. */
    var readable = true
    val cleared = mutableListOf<ClearResult>()
    override fun copy(text: String) { this.text = text; ours = true }
    override fun clearIfOurs(): ClearResult {
        // What the real adapter does: clear only a clip that can be read and is ours; an unreadable one is left alone.
        val result = when {
            !readable -> ClearResult.Unreadable
            ours -> { text = null; ours = false; ClearResult.Cleared }
            else -> ClearResult.NotOurs
        }
        cleared += result
        return result
    }
    /** The person copied something else afterwards. */
    fun userCopies(other: String) { text = other; ours = false }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SecretPresenterTest {
    private val scope = TestScope(StandardTestDispatcher())
    private val clip = FakeClipboard()
    private val presenter = SecretPresenter(scope, clip, clearAfterMs = 60_000, clock = { scope.testScheduler.currentTime })
    private fun items(vararg v: String) = v.mapIndexed { i, s -> SecretPresenter.Item("Item $i", Secret(s)) }

    @Test fun dismissWipesAndAStoreKeepsNothing() {
        assertTrue(presenter.show("Your API key", SecretPresenter.Kind.ApiKey, items("od_live_SECRET")))
        assertEquals("od_live_SECRET", presenter.shown.value!!.items.single().value.reveal())
        presenter.dismiss()
        assertNull(presenter.shown.value)
        assertFalse("nothing printable keeps it", presenter.toString().contains("SECRET"))
    }

    @Test fun theShownStateAndItsItemsPrintNothingSecret() {
        presenter.show("T", SecretPresenter.Kind.RecoveryCodes, items("aaaa-1111", "bbbb-2222"))
        val shown = presenter.shown.value!!
        assertFalse(shown.toString().contains("aaaa"))
        assertFalse(shown.items.toString().contains("aaaa"))
        assertFalse(shown.items.first().toString().contains("1111"))
    }

    @Test fun aSecondSecretIsRefusedWhileOneIsUp() {
        assertTrue(presenter.show("A", SecretPresenter.Kind.ApiKey, items("one")))
        assertFalse(presenter.show("B", SecretPresenter.Kind.ApiKey, items("two")))
        assertEquals("one", presenter.shown.value!!.items.single().value.reveal())
    }

    @Test fun wipeDropsTheSecretAndClearsTheClipboard() {
        presenter.show("A", SecretPresenter.Kind.WebhookSecret, items("whsec"))
        presenter.copy(0)
        presenter.wipe()
        assertNull(presenter.shown.value)
        assertNull("the clipboard is cleared with it", clip.text)
    }

    @Test fun copyIsOnTapAndClearedLaterOnlyIfStillOurs() {
        presenter.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        assertNull("nothing is copied by showing", clip.text)
        presenter.copy(0)
        assertEquals("k1", clip.text)
        scope.advanceTimeBy(59_000); scope.runCurrent()
        assertEquals("not yet", "k1", clip.text)
        scope.advanceTimeBy(2_000); scope.runCurrent()
        assertNull(clip.text)
    }

    @Test fun aClipTheUserCopiedLaterIsNeverCleared() {
        presenter.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.copy(0)
        clip.userCopies("my own text")
        scope.advanceTimeBy(61_000); scope.runCurrent()
        assertEquals("my own text", clip.text)
    }

    // A trip to the background (an authenticator app is another app) keeps the secret for five minutes at most.
    @Test fun survivesFourMinutesInTheBackground() {
        presenter.show("Your recovery codes", SecretPresenter.Kind.RecoveryCodes, items("aaaa", "bbbb"))
        presenter.background()
        scope.advanceTimeBy(240_000); scope.runCurrent()
        assertEquals("aaaa", presenter.shown.value!!.items.first().value.reveal())
        presenter.foreground()
        scope.advanceTimeBy(600_000); scope.runCurrent()
        assertTrue("back in the foreground the timer is cancelled", presenter.shown.value != null)
    }

    @Test fun isWipedFiveMinutesAfterTheBackground() {
        presenter.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.copy(0)
        presenter.background()
        scope.advanceTimeBy(299_000); scope.runCurrent()
        assertTrue("not yet", presenter.shown.value != null)
        scope.advanceTimeBy(2_000); scope.runCurrent()
        assertNull(presenter.shown.value)
        assertNull("the clipboard went with it", clip.text)
    }

    @Test fun aMissedWipeTimerIsCaughtAtTheNextForeground() {
        var now = 0L
        val p = SecretPresenter(scope, clip, clearAfterMs = 60_000, clock = { now })
        p.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        p.background()
        now = 301_000 // the process was frozen: no timer ran
        p.foreground()
        assertNull(p.shown.value)
    }

    @Test fun aWorkspaceSwitchWipesAtOnceEvenInTheBackground() {
        presenter.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.background()
        presenter.wipe()
        assertNull(presenter.shown.value)
        scope.advanceTimeBy(400_000); scope.runCurrent()
        assertNull(presenter.shown.value)
    }

    @Test fun nothingShownMeansNothingToTimeOut() {
        presenter.background()
        presenter.foreground()
        assertNull(presenter.shown.value)
        assertTrue(clip.cleared.isEmpty())
    }

    // Android 10 and up give the clipboard only to the window with focus: from a timer in the background a clip cannot be read, so it must not be cleared
    // blind (it may be what the person copied since, such as the code from an authenticator app).
    @Test fun anUnreadableClipIsNeverClearedByATimerAndIsClearedWhenTheWindowHasFocus() {
        clip.readable = false
        presenter.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.copy(0)
        scope.advanceTimeBy(61_000); scope.runCurrent()
        assertEquals("not cleared blind", "k1", clip.text)
        assertEquals(listOf(ClearResult.Unreadable), clip.cleared)
        clip.readable = true // the window has focus again
        presenter.windowFocused()
        assertNull(clip.text)
    }

    @Test fun theCodeCopiedFromAnAuthenticatorAppIsNeverCleared() {
        presenter.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.copy(0)
        clip.readable = false
        scope.advanceTimeBy(61_000); scope.runCurrent() // the timer fires in the background: unreadable, nothing cleared
        clip.userCopies("123456") // the person copies the six digits in the authenticator app
        clip.readable = true
        presenter.foreground(); presenter.windowFocused()
        assertEquals("123456", clip.text)
        presenter.windowFocused()
        assertEquals("it stopped tracking a clip that is not ours", 2, clip.cleared.size)
    }

    @Test fun aDismissedSecretsUnreadableClipIsClearedAtTheNextFocus() {
        presenter.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.copy(0)
        clip.readable = false
        presenter.dismiss()
        assertEquals("k1", clip.text)
        clip.readable = true
        presenter.windowFocused()
        assertNull(clip.text)
    }

    @Test fun anUnreadableClipIsTriedAFewTimesAndThenLeftAlone() {
        clip.readable = false
        presenter.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.copy(0)
        presenter.dismiss()
        repeat(20) { presenter.windowFocused() }
        assertEquals(SecretPresenter.MAX_CLIP_ATTEMPTS, clip.cleared.size)
    }

    @Test fun aMissedClipClearHappensOnceAtTheNextForeground() {
        var now = 0L
        val p = SecretPresenter(scope, clip, clearAfterMs = 60_000, clock = { now })
        p.show("A", SecretPresenter.Kind.RecoveryCodes, items("k1", "k2"))
        p.copy(0)
        p.background()
        now = 61_000 // the timer did not run
        p.foreground()
        assertNull(clip.text)
        p.foreground(); p.foreground()
        assertEquals("cleared at most once", listOf(ClearResult.Cleared), clip.cleared)
        assertTrue("within the five minutes the secret itself is still up", p.shown.value != null)
    }

    @Test fun copyAllPutsEveryRecoveryCodeOnTheClipboardOnePerLine() {
        presenter.show("Your recovery codes", SecretPresenter.Kind.RecoveryCodes, items("aaaa-1111", "bbbb-2222", "cccc-3333"))
        presenter.copyAll()
        assertEquals("aaaa-1111\nbbbb-2222\ncccc-3333", clip.text)
        scope.advanceTimeBy(61_000); scope.runCurrent()
        assertNull("the same timer clears it", clip.text)
    }

    @Test fun copyAllIsForRecoveryCodesOnly() {
        presenter.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.copyAll()
        assertNull(clip.text)
    }

    // The code that turns two-factor on is sent from the presenter's (container's) scope: a screen that goes away mid-request cannot lose the answer.
    @Test fun aSubmitOutlivesTheScreenAndTheRecoveryCodesAreShown() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        presenter.show("Turn on", SecretPresenter.Kind.TotpSeed, items("SEED"), codeEntry = SecretPresenter.CodeEntry("Code") { _ ->
            gate.await()
            presenter.dismiss()
            presenter.show("Your recovery codes", SecretPresenter.Kind.RecoveryCodes, items("aaaa", "bbbb"))
            null
        })
        presenter.submitCode("123456")
        scope.runCurrent()
        assertTrue(presenter.codeState.value.busy)
        gate.complete(Unit); scope.runCurrent()
        assertEquals(SecretPresenter.Kind.RecoveryCodes, presenter.shown.value!!.kind)
        assertEquals(listOf("aaaa", "bbbb"), presenter.shown.value!!.items.map { it.value.reveal() })
        assertFalse(presenter.codeState.value.busy)
    }

    @Test fun aRefusedCodeStaysOnTheSeedWithItsLineAndASecondTapWhileBusySendsOnce() {
        var calls = 0
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        presenter.show("Turn on", SecretPresenter.Kind.TotpSeed, items("SEED"), codeEntry = SecretPresenter.CodeEntry("Code") { _ -> calls++; gate.await(); "That code is not right." })
        presenter.submitCode("111111"); presenter.submitCode("111111")
        scope.runCurrent()
        assertEquals(1, calls)
        gate.complete(Unit); scope.runCurrent()
        assertEquals("That code is not right.", presenter.codeState.value.problem)
        assertEquals(SecretPresenter.Kind.TotpSeed, presenter.shown.value!!.kind)
        assertFalse(presenter.codeState.value.busy)
    }

    @Test fun aCodeEntryThatThrowsGivesAFixedLineNotItsText() {
        presenter.show("Turn on", SecretPresenter.Kind.TotpSeed, items("SEED"), codeEntry = SecretPresenter.CodeEntry("Code") { code -> error("boom $code") })
        presenter.submitCode("987654")
        scope.runCurrent()
        assertEquals("That didn't work. Try again.", presenter.codeState.value.problem)
    }

    // M2: a secret that arrives while the app is in the background has the same five minutes.
    @Test fun aSecretShownWhileInTheBackgroundIsWipedFiveMinutesLater() {
        presenter.background() // nothing is up yet
        assertEquals(ShowResult.Shown, presenter.offer("Your key", SecretPresenter.Kind.ApiKey, items("k1")))
        scope.advanceTimeBy(299_000); scope.runCurrent()
        assertTrue("not yet", presenter.shown.value != null)
        scope.advanceTimeBy(2_000); scope.runCurrent()
        assertNull(presenter.shown.value)
    }

    @Test fun theTimeCountsFromTheLaterOfLeavingAndShowing() {
        var now = 0L
        val p = SecretPresenter(scope, clip, clearAfterMs = 60_000, clock = { now })
        p.background() // left at 0
        now = 200_000
        p.offer("Your key", SecretPresenter.Kind.ApiKey, items("k1")) // shown at 200 000
        now = 450_000 // 450 s after leaving, but 250 s after the secret arrived: the timer did not run
        p.foreground()
        assertTrue(p.shown.value != null)
        p.background(); now = 450_000
        p.foreground() // a new trip: counted from this leave
        assertTrue(p.shown.value != null)
        p.background(); now += 301_000
        p.foreground()
        assertNull(p.shown.value)
    }

    @Test fun aMissedTimerForASecretShownInTheBackgroundIsCaughtAtTheNextForeground() {
        var now = 0L
        val p = SecretPresenter(scope, clip, clearAfterMs = 60_000, clock = { now })
        p.background()
        p.offer("Your key", SecretPresenter.Kind.ApiKey, items("k1"))
        now = 301_000
        p.foreground()
        assertNull(p.shown.value)
    }

    @Test fun aClockThatWentBackwardsNeverKeepsTheSecret() {
        var now = 1_000_000L
        val p = SecretPresenter(scope, clip, clearAfterMs = 60_000, clock = { now })
        p.offer("Your key", SecretPresenter.Kind.ApiKey, items("k1"))
        p.background()
        now = 500_000L // the clock was set back: the time away cannot be known
        p.foreground()
        assertNull(p.shown.value)
    }

    @Test fun theDefaultClockIsMonotonicNotTheWallClock() {
        // The wall clock moves when the person or the network changes it; a secret's time must not depend on it.
        val source = java.io.File("src/main/kotlin/de/swovo/opendesk/core/settings/SecretPresenter.kt").takeIf { it.isFile } ?: java.io.File("app/src/main/kotlin/de/swovo/opendesk/core/settings/SecretPresenter.kt")
        val code = source.readText()
        assertTrue("elapsedRealtime" in code)
        assertFalse("currentTimeMillis" in code)
    }

    @Test fun aDismissalInTheBackgroundDoesNotForgetThatTheAppIsAway() {
        presenter.background()
        presenter.offer("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.dismiss()
        presenter.offer("B", SecretPresenter.Kind.ApiKey, items("k2"))
        scope.advanceTimeBy(301_000); scope.runCurrent()
        assertNull("the second secret was shown away too and has its own five minutes", presenter.shown.value)
    }

    @Test fun aTimerThatWasAlreadyWaitingWhenTheAppCameBackDoesNotDropWhatForegroundKept() {
        presenter.offer("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.background()
        val stale = presenter.timerToken
        presenter.foreground() // within the time: kept
        presenter.timerFired(stale) // the timer that was blocked on the lock runs now
        assertTrue(presenter.shown.value != null)
    }

    @Test fun aStaleSubmitNeverOverwritesANewerSetupsBusyFlag() {
        val first = kotlinx.coroutines.CompletableDeferred<Unit>()
        val second = kotlinx.coroutines.CompletableDeferred<Unit>()
        presenter.show("Setup 1", SecretPresenter.Kind.TotpSeed, items("SEED1"), codeEntry = SecretPresenter.CodeEntry("Code") { _ -> first.await(); "late answer of setup 1" })
        presenter.submitCode("111111")
        scope.runCurrent()
        presenter.dismiss()
        presenter.show("Setup 2", SecretPresenter.Kind.TotpSeed, items("SEED2"), codeEntry = SecretPresenter.CodeEntry("Code") { _ -> second.await(); null })
        presenter.submitCode("222222")
        scope.runCurrent()
        assertTrue(presenter.codeState.value.busy)
        first.complete(Unit); scope.runCurrent()
        assertTrue("the first setup's answer did not clear the second's busy flag", presenter.codeState.value.busy)
        assertNull("nor write its line onto it", presenter.codeState.value.problem)
    }

    // M1: a secret is shown only to the account (and workspace) that asked for it.
    @Test fun aSecretOfAnAccountThatLeftIsRefusedAndNothingIsKept() {
        var open: SecretPresenter.Owner? = SecretPresenter.Owner("a1", "w1")
        val p = SecretPresenter(scope, clip, open = { open })
        assertEquals(ShowResult.Shown, p.offer("A", SecretPresenter.Kind.ApiKey, items("k1"), owner = SecretPresenter.Owner("a1", "w1")))
        p.dismiss()
        open = SecretPresenter.Owner("a2", "w1") // another account is open now
        assertEquals(ShowResult.Stale, p.offer("A", SecretPresenter.Kind.RecoveryCodes, items("aaaa"), owner = SecretPresenter.Owner("a1", null)))
        assertNull(p.shown.value)
        open = null // signed out
        assertEquals(ShowResult.Stale, p.offer("A", SecretPresenter.Kind.ApiKey, items("k1"), owner = SecretPresenter.Owner("a1", "w1")))
        assertNull(p.shown.value)
    }

    @Test fun aWorkspaceSecretOfAWorkspaceThatWasLeftIsRefusedButAnAccountSecretIsNot() {
        val p = SecretPresenter(scope, clip, open = { SecretPresenter.Owner("a1", "w2") })
        assertEquals(ShowResult.Stale, p.offer("Key", SecretPresenter.Kind.ApiKey, items("k1"), owner = SecretPresenter.Owner("a1", "w1")))
        assertEquals(ShowResult.Shown, p.offer("Codes", SecretPresenter.Kind.RecoveryCodes, items("aaaa"), owner = SecretPresenter.Owner("a1", null)))
    }

    @Test fun aSecretNobodyClaimsIsNeverKeptWhereTheAccountCheckExists() {
        val p = SecretPresenter(scope, clip, open = { SecretPresenter.Owner("a1", "w1") })
        assertEquals(ShowResult.Stale, p.offer("Key", SecretPresenter.Kind.ApiKey, items("k1")))
    }

    @Test fun theRecoveryCodesReplaceTheSeedOfTheSameOwnerOnly() {
        val me = SecretPresenter.Owner("a1", null)
        val p = SecretPresenter(scope, clip, open = { SecretPresenter.Owner("a1", "w1") })
        p.offer("Seed", SecretPresenter.Kind.TotpSeed, items("SEED"), owner = me)
        val seed = p.shown.value!!
        assertEquals(ShowResult.Shown, p.offer("Codes", SecretPresenter.Kind.RecoveryCodes, items("aaaa"), owner = me, replacing = seed))
        assertEquals(SecretPresenter.Kind.RecoveryCodes, p.shown.value!!.kind)
        // Something else of this owner is up: a replacement of another kind is not allowed.
        // The seed was replaced: naming it again replaces nothing.
        assertEquals(ShowResult.Busy, p.offer("Key", SecretPresenter.Kind.ApiKey, items("k"), owner = me, replacing = seed))
        assertEquals("aaaa", p.shown.value!!.items.single().value.reveal())
    }

    @Test fun aReplacementOfAnotherOwnerIsBusyNotAReplacement() {
        val p = SecretPresenter(scope, clip, open = { SecretPresenter.Owner("a1", "w1") })
        p.offer("Seed", SecretPresenter.Kind.TotpSeed, items("SEED"), owner = SecretPresenter.Owner("a1", null))
        val seed = p.shown.value!!
        assertEquals(ShowResult.Busy, p.offer("Codes", SecretPresenter.Kind.RecoveryCodes, items("aaaa"), owner = SecretPresenter.Owner("a1", "w1"), replacing = seed))
        assertEquals(SecretPresenter.Kind.TotpSeed, p.shown.value!!.kind)
    }

    // W5b-0 (e): the codes replace exactly the setup they belong to, not any seed of the same kind and owner.
    @Test fun recoveryCodesNeverReplaceAnotherSetupsSeedOfTheSameOwner() {
        val me = SecretPresenter.Owner("a1", null)
        val p = SecretPresenter(scope, clip, open = { SecretPresenter.Owner("a1", "w1") })
        p.offer("Setup 1", SecretPresenter.Kind.TotpSeed, items("SEED1"), owner = me)
        val first = p.shown.value!!
        p.dismiss()
        p.offer("Setup 2", SecretPresenter.Kind.TotpSeed, items("SEED2"), owner = me)
        // The answer of setup 1 arrives late: same kind, same owner, but not the seed on screen.
        assertEquals(ShowResult.Busy, p.offer("Codes", SecretPresenter.Kind.RecoveryCodes, items("late-codes"), owner = me, replacing = first))
        assertEquals("setup 2 stays", "SEED2", p.shown.value!!.items.single().value.reveal())
        // The seed that is up is replaced by its own codes.
        assertEquals(ShowResult.Shown, p.offer("Codes", SecretPresenter.Kind.RecoveryCodes, items("own-codes"), owner = me, replacing = p.shown.value))
    }

    // W5b-0 (a): the session moved on without onLeave or onReady (a membership event, the workspace picker).
    private fun keyFlow(key: SecretPresenter.SessionKey) = kotlinx.coroutines.flow.MutableStateFlow(key)

    @Test fun aSecretOfAWorkspaceLeftByAMembershipChangeIsDropped() {
        val keys = keyFlow(SecretPresenter.SessionKey("a1", "w1", true))
        presenter.follow(scope, keys)
        scope.testScheduler.runCurrent()
        presenter.show("Key", SecretPresenter.Kind.ApiKey, items("od_live_SECRET"))
        keys.value = SecretPresenter.SessionKey("a1", "w2", true)
        scope.testScheduler.runCurrent()
        assertNull(presenter.shown.value)
    }

    @Test fun chooseWorkspaceDropsAShownSecret() {
        val keys = keyFlow(SecretPresenter.SessionKey("a1", "w1", true))
        presenter.follow(scope, keys)
        scope.testScheduler.runCurrent()
        presenter.show("Key", SecretPresenter.Kind.ApiKey, items("k"))
        keys.value = SecretPresenter.SessionKey("a1", "w1", false) // the picker is up, the workspace id is the same
        scope.testScheduler.runCurrent()
        assertNull(presenter.shown.value)
    }

    @Test fun anAccountSwitchAndALeftWorkspaceDropIt() {
        val keys = keyFlow(SecretPresenter.SessionKey("a1", "w1", true))
        presenter.follow(scope, keys)
        scope.testScheduler.runCurrent()
        presenter.show("Seed", SecretPresenter.Kind.TotpSeed, items("s"))
        keys.value = SecretPresenter.SessionKey("a2", "w1", true)
        scope.testScheduler.runCurrent()
        assertNull(presenter.shown.value)
        presenter.show("Key", SecretPresenter.Kind.ApiKey, items("k"))
        keys.value = SecretPresenter.SessionKey("a2", null, true) // access to the workspace is gone (membershipChanged)
        scope.testScheduler.runCurrent()
        assertNull(presenter.shown.value)
    }

    @Test fun anUnchangedSessionKeepsTheSecretAndTheFirstValueIsOnlyTheBaseline() {
        val keys = keyFlow(SecretPresenter.SessionKey("a1", "w1", true))
        presenter.show("Key", SecretPresenter.Kind.ApiKey, items("k"))
        presenter.follow(scope, keys)
        scope.testScheduler.runCurrent()
        assertTrue("watching starts at the current state: that is not a change", presenter.shown.value != null)
        keys.value = SecretPresenter.SessionKey("a1", "w1", true)
        scope.testScheduler.runCurrent()
        assertTrue(presenter.shown.value != null)
    }

    @Test fun nothingIsCopiedForABadIndexOrWhenNothingIsShown() {
        presenter.copy(0)
        presenter.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.copy(5)
        assertNull(clip.text)
    }

    @Test fun aWipeWithNothingCopiedTouchesNoClipboard() {
        presenter.show("A", SecretPresenter.Kind.ApiKey, items("k1"))
        presenter.wipe()
        assertTrue("it never asked the clipboard to clear: it never copied", clip.cleared.isEmpty())
    }

    // D: the behaviour behind the container's watcher: the session as the container has it.
    private fun session(phase: de.swovo.opendesk.core.session.Phase, account: String?) = de.swovo.opendesk.core.session.SessionState(phase = phase, activeAccountId = account)

    @Test fun aSessionThatIsNotReadyAnyMoreDropsTheSecretWithTheSameWorkspace() {
        val state = kotlinx.coroutines.flow.MutableStateFlow(session(de.swovo.opendesk.core.session.Phase.Ready, "a1"))
        presenter.followSession(scope, state)
        scope.testScheduler.runCurrent()
        presenter.show("Key", SecretPresenter.Kind.ApiKey, items("k"))
        state.value = session(de.swovo.opendesk.core.session.Phase.NeedsWorkspace, "a1") // the picker: no id changed
        scope.testScheduler.runCurrent()
        assertNull(presenter.shown.value)
    }

    @Test fun anotherAccountOfTheSessionDropsTheSecretAndAnUnchangedOneKeepsIt() {
        val state = kotlinx.coroutines.flow.MutableStateFlow(session(de.swovo.opendesk.core.session.Phase.Ready, "a1"))
        presenter.followSession(scope, state)
        scope.testScheduler.runCurrent()
        presenter.show("Key", SecretPresenter.Kind.ApiKey, items("k"))
        state.value = session(de.swovo.opendesk.core.session.Phase.Ready, "a1").copy(passwordChangeRequested = true) // something else changed
        scope.testScheduler.runCurrent()
        assertTrue(presenter.shown.value != null)
        state.value = session(de.swovo.opendesk.core.session.Phase.Ready, "a2")
        scope.testScheduler.runCurrent()
        assertNull(presenter.shown.value)
    }
}

class SecretModelsTest {
    @Test fun toStringIsRedacted() {
        val setup = TotpSetup(Secret("JBSWY3DPEHPK3PXP"), Secret("otpauth://totp/x?secret=JBSWY3DPEHPK3PXP"))
        assertFalse(setup.toString().contains("JBSWY3"))
        assertFalse(setup.toString().contains("otpauth://"))
        val codes = RecoveryCodes(listOf(Secret("aaaa-1111-bbbb-2222")))
        assertFalse(codes.toString().contains("aaaa"))
    }
}
