package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.session.PasskeyResult
import de.swovo.opendesk.core.session.SessionFixture
import de.swovo.opendesk.core.settings.FakeClipboard
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.AccountStore
import de.swovo.opendesk.core.stores.Bound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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

class SecurityStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private lateinit var accounts: AccountStore
    private lateinit var presenter: SecretPresenter
    private lateinit var store: SecurityStore
    private lateinit var api: ApiClient
    private var openAccount: DeviceAccount? = null

    @Before fun start() = runBlocking {
        f = SessionFixture.start(tmp.newFolder())
        f.api.user("ada")
        f.store.bootstrap()
        f.signIn("ada")
        accounts = AccountStore(f.store)
        presenter = SecretPresenter(CoroutineScope(Dispatchers.Unconfined), FakeClipboard())
        api = f.store.api
        openAccount = f.store.state.value.activeAccount
        store = SecurityStore(api, Bound(openAccount!!, "w1", { openAccount }, { "w1" }), StepUp(accounts), presenter, f.store)
    }

    @After fun stop() { runCatching { f.server.close() } }

    private fun asked() = runBlocking { withTimeout(5000) { while (accounts.reauthPrompt.value == null) delay(10) } }

    @Test fun sessionsLoadWithTheCurrentOneFirst() = runBlocking {
        f.api.newSession(f.api.users.first())
        store.loadSessions()
        val s = store.state.value
        assertTrue(s.sessionsLoaded)
        assertEquals(2, s.sessions.size)
        assertTrue(s.sessions.first().current == true)
    }

    @Test fun revokeIsPlainAndANotFoundIsSuccess() = runBlocking {
        val other = f.api.newSession(f.api.users.first())
        store.loadSessions()
        assertNull(store.revoke(other.id))
        assertTrue(other.revoked)
        assertEquals(1, store.state.value.sessions.size)
        assertNull("a second revoke of the same id: it is gone, so it is success", store.revoke(other.id))
    }

    @Test fun theCurrentSessionIsNeverRevokedHere() = runBlocking {
        store.loadSessions()
        val current = store.state.value.sessions.single { it.current == true }
        assertNotNull(store.revoke(current.id))
        assertEquals(1, f.api.live().size)
    }

    @Test fun badIdsNeverReachTheNetwork() = runBlocking {
        for (id in listOf("..", "a/b", "a b", "")) {
            val r = runCatching { store.revoke(id) }
            assertTrue("$id: refused before sending", r.isFailure || r.getOrNull() != null)
        }
        assertTrue("no session was revoked", f.api.live().size == 1)
    }

    @Test fun revokeOthersEndsEveryOtherSessionAndReloads() = runBlocking {
        f.api.newSession(f.api.users.first()); f.api.newSession(f.api.users.first())
        store.loadSessions()
        assertNull(store.revokeOthers())
        assertEquals(1, f.api.live().size)
        assertEquals(1, store.state.value.sessions.size)
    }

    @Test fun twoFactorSeedAndRecoveryCodesGoToThePresenterAndNoStateHoldsThem() = runBlocking {
        assertNull(store.beginTotp())
        val shown = presenter.shown.value!!
        assertEquals(SecretPresenter.Kind.TotpSeed, shown.kind)
        assertEquals("JBSWY3DPEHPK3PXP", shown.items.single().value.reveal())
        assertEquals("otpauth://totp/x", shown.qr!!.reveal())
        assertFalse(store.state.value.toString().contains("JBSWY3"))
        assertNull(shown.codeEntry!!.submit("123 456"))
        assertEquals("the recovery codes replace the seed", SecretPresenter.Kind.RecoveryCodes, presenter.shown.value!!.kind)
        assertEquals(listOf("aaaa-1111", "bbbb-2222"), presenter.shown.value!!.items.map { it.value.reveal() })
        assertEquals("123456", f.api.bodies["POST /v1/auth/totp/enable"]!!.single()["code"]!!.jsonPrimitive.content)
        assertFalse(store.state.value.toString().contains("aaaa"))
        presenter.dismiss()
        assertNull(presenter.shown.value)
    }

    @Test fun anEmptyCodeIsRefusedBeforeTheNetwork() = runBlocking {
        assertEquals("Enter the code from your authenticator app.", store.enableTotp("  "))
        assertEquals("Enter a code.", store.disableTotp(""))
        assertNull(f.api.bodies["POST /v1/auth/totp/enable"])
        assertNull(f.api.bodies["POST /v1/auth/totp/disable"])
    }

    @Test fun aDeniedStepUpLeavesTheOldState() = runBlocking {
        f.api.requireRecentLogin = true
        val job = CoroutineScope(Dispatchers.IO).async { store.beginTotp() }
        asked()
        accounts.dismissReauth()
        assertEquals("Cancelled. Nothing was changed.", job.await())
        assertNull("no seed was shown", presenter.shown.value)
    }

    @Test fun aSignInAgainRunsTheSameActionOnce() = runBlocking {
        f.api.requireRecentLogin = true
        val job = CoroutineScope(Dispatchers.IO).async { store.disableTotp("123456") }
        asked()
        accounts.reauthenticate("pw", null)
        accounts.retryAfterReauth()
        assertNull(job.await())
        assertEquals("the first try was refused for a sign-in, the retry went through: two requests, one change", 2, f.api.bodies["POST /v1/auth/totp/disable"]?.size ?: 0)
    }

    private val ok = suspend { _: JsonElement, _: String -> PasskeyResult.Ok(buildJsonObject { put("id", "cred") }) }

    @Test fun addingAPasskeyListsItAndASystemCancelChangesNothing() = runBlocking {
        assertNull(store.addPasskey("Pixel", "app.opendesk.sh") { _, _ -> PasskeyResult.Cancelled })
        assertTrue(store.state.value.passkeys.isEmpty())
        assertNull(store.addPasskey(" Pixel ", "app.opendesk.sh") { o, h -> ok(o, h) })
        assertEquals("Pixel", store.state.value.passkeys.single().name)
        assertEquals("Pixel", f.api.bodies["POST /v1/me/passkeys/register/finish"]!!.single()["name"]!!.jsonPrimitive.content)
    }

    @Test fun aFailedSystemSheetShowsItsFixedReason() = runBlocking {
        val message = store.addPasskey(null, "app.opendesk.sh") { _, _ -> PasskeyResult.Failed(PasskeyResult.Reason.entries.first()) }
        assertEquals(PasskeyResult.Reason.entries.first().message, message)
        assertTrue(store.state.value.passkeys.isEmpty())
    }

    @Test fun renameAndDeleteAPasskeyWithAStepUp() = runBlocking {
        f.api.passkeys["pk"] = "Old"
        store.loadPasskeys()
        assertEquals("Old", store.state.value.passkeys.single().name)
        assertNull(store.renamePasskey("pk", " New "))
        assertEquals("New", store.state.value.passkeys.single().name)
        f.api.requireRecentLogin = true
        val job = CoroutineScope(Dispatchers.IO).async { store.deletePasskey("pk") }
        asked()
        accounts.dismissReauth()
        assertEquals("Cancelled. Nothing was changed.", job.await())
        assertEquals("a denied step-up kept the passkey", 1, store.state.value.passkeys.size)
        f.api.requireRecentLogin = false
        assertNull(store.deletePasskey("pk"))
        assertTrue(store.state.value.passkeys.isEmpty())
        assertNull("it is already gone: success", store.deletePasskey("pk"))
    }

    @Test fun changingThePasswordSendsBothAndReloadsSessions() = runBlocking {
        f.api.newSession(f.api.users.first())
        assertNull(store.changePassword("pw", "a-brand-new-password"))
        assertEquals(1, f.api.live().size)
        assertEquals("a-brand-new-password", f.api.bodies["POST /v1/me/password"]!!.single()["new_password"]!!.jsonPrimitive.content)
        assertEquals("the weak password's words are the server's", "Use at least 12 characters.", store.changePassword("a-brand-new-password", "short"))
        assertEquals("That email and password don't match.", store.changePassword("wrong", "another-long-password"))
    }

    @Test fun leavingTheScreenDoesNotStrandTheSender() = runBlocking {
        // The sign-in is confirmed on a screen that is gone the moment it asks for the retry: the retry still runs (container scope), the waiting call
        // completes and its claim is released, so the next tap is not "Hold on".
        f.api.requireRecentLogin = true
        val job = CoroutineScope(Dispatchers.IO).async { store.disableTotp("123456") }
        asked()
        accounts.reauthenticate("pw", null)
        val screen = CoroutineScope(kotlinx.coroutines.Job())
        screen.launch { accounts.finishReauth() }.join()
        screen.cancel()
        assertNull(withTimeout(5000) { job.await() })
        assertNull("not Hold on", store.disableTotp("123456"))
    }

    // M1: the answer of a request that was out while the account ended is never shown (the container's scope outlives the screen).
    private fun guardedStore(): Pair<SecurityStore, SecretPresenter> {
        val p = SecretPresenter(CoroutineScope(Dispatchers.Unconfined), FakeClipboard(), open = { openAccount?.let { SecretPresenter.Owner(it.id) } })
        return SecurityStore(api, Bound(openAccount!!, "w1", { openAccount }, { "w1" }), StepUp(accounts), p, f.store) to p
    }

    @Test fun theSeedAnsweredAfterTheAccountEndedIsNeverShown() = runBlocking {
        val (s, p) = guardedStore()
        val latch = java.util.concurrent.CountDownLatch(1)
        f.api.hold = latch
        val job = CoroutineScope(Dispatchers.IO).async { s.beginTotp() }
        withTimeout(5000) { while (f.api.requests.none { it.url.encodedPath == "/v1/auth/totp/setup" }) delay(10) }
        openAccount = null
        latch.countDown()
        assertEquals(SettingsText.ENDED, job.await())
        assertNull(p.shown.value)
    }

    @Test fun recoveryCodesAnsweredAfterTheAccountEndedAreNeverShown() = runBlocking {
        // No presenter check here: the store's own check after the wait must hold by itself.
        val bound = Bound(openAccount!!, "w1", { openAccount }, { "w1" })
        val p = SecretPresenter(CoroutineScope(Dispatchers.Unconfined), FakeClipboard())
        val s = SecurityStore(api, bound, StepUp(accounts), p, f.store)
        assertNull(s.beginTotp())
        val entry = p.shown.value!!.codeEntry!!
        val latch = java.util.concurrent.CountDownLatch(1)
        f.api.hold = latch
        val job = CoroutineScope(Dispatchers.IO).async { entry.submit("123456") }
        withTimeout(5000) { while (f.api.bodies["POST /v1/auth/totp/enable"] == null) delay(10) }
        openAccount = null // signed out while the code was out
        latch.countDown()
        assertEquals(SettingsText.CODES_LOST, job.await())
        assertTrue("no recovery code is up", p.shown.value?.kind != SecretPresenter.Kind.RecoveryCodes)
    }

    @Test fun theRecoveryCodesOfAnAccountThatStayedOpenReplaceTheSeedInOneStep() = runBlocking {
        val (s, p) = guardedStore()
        assertNull(s.beginTotp())
        assertNull(p.shown.value!!.codeEntry!!.submit("123456"))
        assertEquals(SecretPresenter.Kind.RecoveryCodes, p.shown.value!!.kind)
        assertEquals(SecretPresenter.Owner(openAccount!!.id), p.shown.value!!.owner)
    }

    // S5': a prompt nobody answers does not hold the store forever.
    @Test fun aPromptNobodyAnswersIsDeniedAfterItsTimeAndTheStoreIsReleased() = runBlocking {
        val short = AccountStore(f.store, CoroutineScope(Dispatchers.Default), promptTtlMs = 300)
        val s = SecurityStore(api, Bound(openAccount!!, "w1", { openAccount }, { "w1" }), StepUp(short), presenter, f.store)
        f.api.requireRecentLogin = true
        val first = CoroutineScope(Dispatchers.IO).async { s.beginTotp() }
        withTimeout(5000) { while (short.reauthPrompt.value == null) delay(10) }
        assertEquals("Cancelled. Nothing was changed.", withTimeout(5000) { first.await() })
        assertNull(short.reauthPrompt.value)
        val second = CoroutineScope(Dispatchers.IO).async { s.beginTotp() }
        withTimeout(5000) { while (short.reauthPrompt.value == null) delay(10) }
        assertTrue("the claim was released: a new tap is not told to hold on", second.isActive)
        short.dismissReauth()
        assertEquals("Cancelled. Nothing was changed.", second.await())
    }

    @Test fun twoTapsWhileOneIsWaitingForASignInSendOnce() = runBlocking {
        f.api.requireRecentLogin = true
        val first = CoroutineScope(Dispatchers.IO).async { store.beginTotp() }
        asked()
        assertEquals(SettingsText.BUSY, store.beginTotp())
        accounts.dismissReauth()
        first.await()
        Unit
    }

    @Test fun anEndedAccountSendsNothing() = runBlocking {
        openAccount = null
        assertEquals(SettingsText.ENDED, store.changePassword("pw", "a-brand-new-password"))
        assertEquals(SettingsText.ENDED, store.revokeOthers())
        assertNull(f.api.bodies["POST /v1/me/password"])
    }

    @Test fun failureMessagesNeverContainInput() = runBlocking {
        val m = store.changePassword("TypedSecret-123", "another-long-password") ?: ""
        assertFalse(m.contains("TypedSecret"))
        assertFalse(m.contains("another-long"))
    }

    @Test fun deletingTheAccountNeedsTheStepUpAndEndsTheSession() = runBlocking {
        assertNull(store.deleteAccount("pw", ""))
        assertTrue(f.api.live().isEmpty())
    }
}
