package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.session.SessionFixture
import de.swovo.opendesk.core.settings.StepUp.Outcome
import de.swovo.opendesk.core.stores.AccountStore
import de.swovo.opendesk.core.stores.settings.SettingsText
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import de.swovo.opendesk.core.stores.ReauthStep
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StepUpTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private lateinit var accounts: AccountStore
    private lateinit var stepUp: StepUp
    private val results = mutableListOf<Outcome<String>>()

    @Before fun start() = runBlocking {
        f = SessionFixture.start(tmp.root)
        f.api.user("ada")
        f.store.bootstrap()
        f.signIn("ada")
        accounts = AccountStore(f.store)
        stepUp = StepUp(accounts)
    }

    @After fun stop() { runCatching { f.server.close() } }

    private suspend fun protectedAction(): String = accounts.beginTotp().secret.reveal()

    @Test fun anActionThatNeedsNoStepUpJustRuns() = runBlocking {
        stepUp.run({ protectedAction() }) { results += it }
        assertEquals(listOf<Outcome<String>>(Outcome.Done("JBSWY3DPEHPK3PXP")), results)
        assertNull(accounts.reauthPrompt.value)
    }

    @Test fun onlyTheApisAnswerAsksAndTheSameActionThenRuns() = runBlocking {
        f.api.requireRecentLogin = true
        var runs = 0
        val action: suspend () -> String = { runs++; protectedAction() }
        stepUp.run(action) { results += it }
        assertEquals("asked once, nothing else yet", listOf<Outcome<String>>(Outcome.Asked), results)
        assertNotNull(accounts.reauthPrompt.value)
        assertEquals(ReauthStep.Done, accounts.reauthenticate("pw", null))
        accounts.retryAfterReauth()
        assertEquals(2, runs)
        assertEquals(Outcome.Done("JBSWY3DPEHPK3PXP"), results.last())
        assertEquals("exactly one final result", 2, results.size)
        assertNull(accounts.reauthPrompt.value)
    }

    @Test fun aDeniedStepUpLeavesTheOldState() = runBlocking {
        f.api.requireRecentLogin = true
        var changed = false
        stepUp.run({ val s = protectedAction(); changed = true; s }) { results += it }
        accounts.dismissReauth()
        assertEquals(listOf(Outcome.Asked, Outcome.Denied), results)
        assertFalse("the action's effect never happened", changed)
        assertNull(accounts.reauthPrompt.value)
    }

    @Test fun aRetryThatFailsIsReportedAndNeverThrown() = runBlocking {
        f.api.requireRecentLogin = true
        var calls = 0
        stepUp.run({ if (calls++ == 0) protectedAction() else throw ApiError.Problem(409, "conflict", null, "Someone changed this") }) { results += it }
        accounts.reauthenticate("pw", null)
        accounts.retryAfterReauth() // does not throw
        val last = results.last() as Outcome.Failed
        assertEquals("Someone changed this", last.message)
    }

    @Test fun aFailureOtherThanAStepUpAnswerIsReportedAtOnce() = runBlocking {
        stepUp.run<String>({ throw ApiError.Problem(403, "forbidden", null, null) }) { results += it }
        assertEquals(1, results.size)
        assertTrue(results.single() is Outcome.Failed)
        assertNull("no prompt for a plain 403", accounts.reauthPrompt.value)
    }

    @Test fun aPromptOfAnotherAccountIsDroppedNotRetried() = runBlocking {
        f.api.requireRecentLogin = true
        var ran = 0
        stepUp.run({ ran++; protectedAction() }) { results += it }
        assertEquals(1, ran)
        f.api.user("bob"); f.signIn("bob") // the open account changes under the prompt
        accounts.retryAfterReauth()
        assertEquals("the action of the first account never ran again", 1, ran)
        assertEquals(listOf(Outcome.Asked, Outcome.Denied), results)
        assertNull(accounts.reauthPrompt.value)
    }

    @Test fun aStalePromptIsDroppedWhenTheAccountChanges() = runBlocking {
        f.api.requireRecentLogin = true
        stepUp.run({ protectedAction() }) { results += it }
        assertNotNull(accounts.reauthPrompt.value)
        f.api.user("bob"); f.signIn("bob")
        accounts.dropStalePrompt()
        assertNull(accounts.reauthPrompt.value)
        assertEquals(Outcome.Denied, results.last())
    }

    // S4: a prompt raised in workspace A dies when the workspace changes; the action of A never runs in B.
    private fun twoWorkspaces() = runBlocking {
        f.api.users.first { it.id == "ada" }.workspaces = listOf("w1", "w2")
        f.store.loadMe()
        f.store.select(f.store.state.value.memberships.first { it.id == "w1" })
    }

    private fun switchTo(id: String) = runBlocking { f.store.select(f.store.state.value.memberships.first { it.id == id }) }

    @Test fun aSwitchOfWorkspaceDeniesThePromptAndTheActionNeverRuns() = runBlocking {
        twoWorkspaces()
        f.api.requireRecentLogin = true
        var ran = 0
        stepUp.run({ ran++; protectedAction() }) { results += it }
        assertEquals(1, ran)
        assertNotNull(accounts.reauthPrompt.value)
        switchTo("w2")
        accounts.dropStalePrompt() // what the container does when the workspace is ready
        assertNull(accounts.reauthPrompt.value)
        assertEquals(listOf(Outcome.Asked, Outcome.Denied), results)
        accounts.retryAfterReauth()
        assertEquals("the action of workspace A never ran again", 1, ran)
    }

    @Test fun aPromptOfAnotherWorkspaceIsNeverRetriedEvenWithoutTheDrop() = runBlocking {
        twoWorkspaces()
        f.api.requireRecentLogin = true
        var ran = 0
        stepUp.run({ ran++; protectedAction() }) { results += it }
        accounts.reauthenticate("pw", null)
        switchTo("w2") // the drop did not run: the retry itself asks
        accounts.retryAfterReauth()
        assertEquals(1, ran)
        assertEquals(Outcome.Denied, results.last())
    }

    @Test fun theRetryAsksTheBindingAgainBeforeItSends() = runBlocking {
        f.api.requireRecentLogin = true
        var ran = 0
        var open = true
        stepUp.run({ ran++; protectedAction() }, live = { open }) { results += it }
        accounts.reauthenticate("pw", null)
        open = false // the account or workspace the store was made for left
        accounts.retryAfterReauth()
        assertEquals("the action did not run a second time", 1, ran)
        assertEquals(SettingsText.ENDED, (results.last() as Outcome.Failed).message)
    }

    @Test fun theRetryRunsInTheContainersScopeAndSurvivesTheCaller() = runBlocking {
        f.api.requireRecentLogin = true
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var runs = 0
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        stepUp.run({ runs++; if (runs >= 2) gate.await(); protectedAction() }) { results += it; if (it is Outcome.Done) done.complete(Unit) }
        accounts.reauthenticate("pw", null)
        // The screen that confirmed the sign-in asks for the retry and is gone while the retry is still running.
        val screen = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Job())
        screen.launch { accounts.finishReauth() }.join()
        kotlinx.coroutines.withTimeout(5000) { while (runs < 2) kotlinx.coroutines.delay(10) }
        screen.cancel()
        gate.complete(Unit)
        kotlinx.coroutines.withTimeout(5000) { done.await() }
        assertEquals(2, runs)
        assertEquals(Outcome.Done("JBSWY3DPEHPK3PXP"), results.last())
    }

    // S2: a step-up answer resets the keys so the retry is a new request (the server replays an answer stored under a key).
    @Test fun aStepUpAnswerResetsTheKeysAndAFailureThatIsNotOneKeepsThem() = runBlocking {
        f.api.requireRecentLogin = true
        val key = de.swovo.opendesk.core.stores.AttemptKey()
        val first = key.forBody("body")
        stepUp.run({ protectedAction() }, keys = listOf(key)) { results += it }
        assertTrue("the step-up answer reset the key", key.forBody("body") != first)
        val kept = key.forBody("body")
        stepUp.run<String>({ throw ApiError.Problem(500, "server_error", null, null) }, keys = listOf(key)) { results += it }
        assertEquals("a genuine failure keeps its key", kept, key.forBody("body"))
    }

    // H10: an action that needs a second factor the account does not have cannot be answered with a prompt.
    @Test fun mfaRequiredWithoutTwoFactorAsksToTurnItOnAndRaisesNoPrompt() = runBlocking {
        f.store.loadMe()
        assertEquals(false, f.store.state.value.user?.totpEnabled)
        stepUp.run<String>({ throw ApiError.Problem(403, "mfa_required", null, null) }) { results += it }
        assertEquals(1, results.size)
        assertEquals(de.swovo.opendesk.core.stores.TwoFactorNeeded.MESSAGE, (results.single() as Outcome.Failed).message)
        assertNull("no prompt it cannot complete", accounts.reauthPrompt.value)
    }

    @Test fun aStaleLocalFlagIsReadAgainBeforeTheAccountIsToldToTurnTwoFactorOn() = runBlocking {
        f.store.loadMe()
        assertEquals("the app thinks two-factor is off", false, f.store.state.value.user?.totpEnabled)
        f.api.users.first { it.id == "ada" }.totp = "123456" // it was turned on on another device; the server answers mfa_required
        stepUp.run<String>({ throw ApiError.Problem(403, "mfa_required", null, null) }) { results += it }
        assertEquals("asked for the code, not told to turn it on", listOf<Outcome<String>>(Outcome.Asked), results)
        assertTrue(accounts.reauthPrompt.value!!.needsMfa)
        assertEquals(true, f.store.state.value.user?.totpEnabled)
    }

    // S5': a prompt without a screen, or nobody answering, does not stay up.
    @Test fun aPromptIsDeniedWhenTheLastScreenThatCouldShowItLeaves() = runBlocking {
        val short = AccountStore(f.store, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), promptTtlMs = 60_000, hostGraceMs = 100)
        f.api.requireRecentLogin = true
        short.hostAttached()
        val local = mutableListOf<Outcome<String>>()
        StepUp(short).run({ protectedAction() }) { local += it }
        assertNotNull(short.reauthPrompt.value)
        short.hostDetached()
        kotlinx.coroutines.withTimeout(5000) { while (short.reauthPrompt.value != null) kotlinx.coroutines.delay(20) }
        assertEquals(Outcome.Denied, local.last())
    }

    @Test fun aPromptSurvivesOneScreenLeavingWhenAnotherTakesOver() = runBlocking {
        val short = AccountStore(f.store, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), promptTtlMs = 60_000, hostGraceMs = 100)
        f.api.requireRecentLogin = true
        short.hostAttached()
        StepUp(short).run({ protectedAction() }) { }
        short.hostDetached(); short.hostAttached() // Settings leaves, Account takes over
        kotlinx.coroutines.delay(400)
        assertNotNull(short.reauthPrompt.value)
        short.dismissReauth()
    }

    @Test fun aPromptNobodyAnswersExpires() = runBlocking {
        val short = AccountStore(f.store, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), promptTtlMs = 200)
        f.api.requireRecentLogin = true
        val local = mutableListOf<Outcome<String>>()
        StepUp(short).run({ protectedAction() }) { local += it }
        kotlinx.coroutines.withTimeout(5000) { while (short.reauthPrompt.value != null) kotlinx.coroutines.delay(20) }
        assertEquals(listOf(Outcome.Asked, Outcome.Denied), local)
    }

    @Test fun theDefaultTimeIsThreeMinutes() { assertEquals(180_000L, AccountStore.PROMPT_TTL_MS) }

    // S6': of a retry and a dismissal that race for the same prompt exactly one wins.
    @Test fun exactlyOneOfTheRetryAndADismissalHappens() {
        val rounds = 1500
        repeat(rounds) { round ->
            val ran = java.util.concurrent.atomic.AtomicInteger(); val denied = java.util.concurrent.atomic.AtomicInteger(); val calls = java.util.concurrent.atomic.AtomicInteger()
            runBlocking {
                accounts.withReauth(onDenied = { denied.incrementAndGet() }) { if (calls.incrementAndGet() == 1) throw ApiError.Problem(403, "reauth_required", null, null) else ran.incrementAndGet() }
            }
            assertNotNull(accounts.reauthPrompt.value)
            val start = java.util.concurrent.CyclicBarrier(4)
            val threads = listOf(
                Thread { start.await(); runBlocking { accounts.retryAfterReauth() } }, Thread { start.await(); runBlocking { accounts.retryAfterReauth() } },
                Thread { start.await(); accounts.dismissReauth() }, Thread { start.await(); accounts.dismissReauth() },
            )
            threads.forEach { it.start() }; threads.forEach { it.join() }
            assertEquals("round $round: the action ran or was denied, never both and never neither", 1, ran.get() + denied.get())
            assertNull(accounts.reauthPrompt.value)
        }
    }

    @Test fun aDropAndADismissalDenyThePromptOnce() {
        val denied = java.util.concurrent.atomic.AtomicInteger()
        runBlocking { accounts.withReauth(onDenied = { denied.incrementAndGet() }) { throw ApiError.Problem(403, "reauth_required", null, null) } }
        val a = Thread { accounts.dismissReauth() }; val b = Thread { accounts.dismissReauth() }
        a.start(); b.start(); a.join(); b.join()
        assertEquals(1, denied.get())
    }

    @Test fun mfaRequiredWithTwoFactorOnStillAsksForTheCode() = runBlocking {
        f.api.users.first { it.id == "ada" }.totp = "123456"
        f.store.loadMe()
        stepUp.run<String>({ throw ApiError.Problem(403, "mfa_required", null, null) }) { results += it }
        assertEquals(listOf<Outcome<String>>(Outcome.Asked), results)
        assertTrue(accounts.reauthPrompt.value!!.needsMfa)
    }

    @Test fun aSecondPromptDeniesTheFirst() = runBlocking {
        f.api.requireRecentLogin = true
        val first = mutableListOf<Outcome<String>>()
        stepUp.run({ protectedAction() }) { first += it }
        stepUp.run({ protectedAction() }) { results += it }
        assertEquals(Outcome.Denied, first.last())
        assertEquals(listOf<Outcome<String>>(Outcome.Asked), results)
    }

    @Test fun reauthWithAPasskeyAdoptsTheNewSessionAndEndsTheOld() = runBlocking {
        f.api.requireRecentLogin = true
        stepUp.run({ protectedAction() }) { results += it }
        val before = f.api.live().single()
        val begin = accounts.beginPasskeyReauth()
        val step = accounts.reauthenticateWithPasskey(begin.passkeyToken, buildJsonObject { put("id", "cred") })
        assertEquals(ReauthStep.Done, step)
        accounts.retryAfterReauth()
        assertTrue(before.revoked)
        assertEquals(1, f.api.live().size)
        assertEquals(Outcome.Done("JBSWY3DPEHPK3PXP"), results.last())
        val body: JsonObject = f.api.bodies["POST /v1/auth/passkey/login/finish"]!!.single()
        assertEquals("cred", (body["credential"] as JsonObject)["id"].toString().trim('"'))
    }

    @Test fun theFailureTextForAStepUpAnswerIsFixed() {
        assertEquals("Couldn't confirm it's you. Try again.", StepUp.failureText(ApiError.Problem(403, "reauth_required", null, "secret detail")))
        assertFalse(Outcome.Failed("x").toString().contains("Secret"))
        assertEquals("Secret(***)", Secret("abc").toString())
    }
}
