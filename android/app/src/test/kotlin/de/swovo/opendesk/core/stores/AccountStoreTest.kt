package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.session.SessionFixture
import de.swovo.opendesk.core.session.SignInException
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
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

class AccountStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private lateinit var accounts: AccountStore

    @Before fun start() = runBlocking {
        f = SessionFixture.start(tmp.root)
        f.api.user("ada")
        f.store.bootstrap()
        f.signIn("ada")
        accounts = AccountStore(f.store)
    }

    @After fun stop() { runCatching { f.server.close() } }

    @Test fun changePasswordSendsBothPasswordsAndEndsOtherSessions() = runBlocking {
        f.api.newSession(f.api.users.first())
        accounts.changePassword("pw", "a-brand-new-password")
        val body = f.api.bodies["POST /v1/me/password"]!!.single()
        assertEquals("pw", body["current_password"]!!.jsonPrimitive.content)
        assertEquals("a-brand-new-password", body["new_password"]!!.jsonPrimitive.content)
        assertEquals("the server signed out the other session", 1, f.api.live().size)
    }

    @Test fun aWrongCurrentPasswordIsRefused() = runBlocking {
        val failure = runCatching { accounts.changePassword("nope", "a-brand-new-password") }.exceptionOrNull() as ApiError.Problem
        assertEquals("That email and password don't match.", failure.message)
    }

    @Test fun aWeakPasswordShowsTheServersWords() = runBlocking {
        val failure = runCatching { accounts.changePassword("pw", "short") }.exceptionOrNull() as ApiError.Problem
        assertEquals("Use at least 12 characters.", failure.message)
    }

    @Test fun changingThePasswordClearsTheRequest() = runBlocking {
        f.store.requirePasswordChange()
        assertTrue(f.store.state.value.passwordChangeRequested)
        accounts.changePassword("pw", "a-brand-new-password")
        assertFalse(f.store.state.value.passwordChangeRequested)
    }

    @Test fun aProtectedChangeAsksToSignInAgainThenRetries() = runBlocking {
        f.api.requireRecentLogin = true
        var done: String? = null
        accounts.withReauth { done = accounts.beginTotp().secret.reveal() }
        assertNull(done)
        val prompt = accounts.reauthPrompt.value
        assertNotNull(prompt)
        assertFalse(prompt!!.needsMfa)
        val before = f.api.live().single()
        assertEquals(ReauthStep.Done, accounts.reauthenticate("pw", null))
        accounts.retryAfterReauth()
        assertEquals("JBSWY3DPEHPK3PXP", done)
        assertNull(accounts.reauthPrompt.value)
        assertTrue("the earlier session was ended", before.revoked)
        assertEquals(1, f.api.live().size)
        assertEquals("the account is still open on the new session", Phase.Ready, f.store.state.value.phase)
    }

    @Test fun reauthenticationWithTwoFactorNeedsTheCodeThenEndsTheOldSession() = runBlocking {
        f.api.users.first().totp = "654321"
        val before = f.api.live().single()
        val step = accounts.reauthenticate("pw", null) as ReauthStep.Code
        assertEquals(1, f.api.live().size)
        accounts.reauthenticateWithCode(step.token, "654 321")
        assertTrue(before.revoked)
        assertEquals(1, f.api.live().size)
        assertEquals("654321", f.api.bodies["POST /v1/auth/mfa"]!!.last()["code"]!!.jsonPrimitive.content)
    }

    @Test fun aWrongPasswordOnReauthKeepsTheSession() = runBlocking {
        val failure = runCatching { accounts.reauthenticate("nope", null) }.exceptionOrNull()
        assertTrue(failure is ApiError.Problem)
        assertEquals(1, f.api.live().size)
    }

    @Test fun reauthNeedsTheHumanTokenWhenTheInstanceHasACheck() = runBlocking {
        f.until { it.authConfig != null } // the open account's own config load has landed
        f.api.turnstileRequired = true
        f.store.rememberInstance(f.instance, de.swovo.opendesk.core.model.AuthConfig(turnstileSiteKey = "0x4AAA"))
        f.store.signOutAll()
        f.signIn("ada")
        f.until { it.authConfig?.humanCheckRequired == true }
        val missing = runCatching { accounts.reauthenticate("pw", null) }.exceptionOrNull()
        assertTrue(missing is SignInException && missing.kind == SignInException.Kind.HumanCheckMissing)
        assertEquals(ReauthStep.Done, accounts.reauthenticate("pw", "ts-1"))
        assertEquals("ts-1", f.api.bodies["POST /v1/auth/login"]!!.last()["turnstile_token"]!!.jsonPrimitive.content)
    }

    @Test fun totpCodesAreCleanedAndRecoveryCodesReturned() = runBlocking {
        val codes = accounts.enableTotp("123 456")
        assertEquals(listOf("aaaa-1111", "bbbb-2222"), codes.map { it.reveal() })
        assertEquals("123456", f.api.bodies["POST /v1/auth/totp/enable"]!!.single()["code"]!!.jsonPrimitive.content)
        assertFalse(codes.toString().contains("aaaa"))
    }

    @Test fun addingAPasskeyBeginsThenFinishesWithTheSystemsCredential() = runBlocking {
        val begin = accounts.beginPasskey()
        assertEquals("reg-1", begin.passkeyToken.reveal())
        val added = accounts.finishPasskey(begin.passkeyToken, kotlinx.serialization.json.buildJsonObject { put("id", "cred") }, "Pixel")
        assertEquals("pk", added.id)
        val body = f.api.bodies["POST /v1/me/passkeys/register/finish"]!!.single()
        assertEquals("reg-1", body["passkey_token"]!!.jsonPrimitive.content)
        assertEquals("cred", body["credential"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("Pixel", body["name"]!!.jsonPrimitive.content)
        assertFalse(begin.toString().contains("reg-1"))
    }

    @Test fun turningTwoFactorOffSendsTheCleanedCode() = runBlocking {
        accounts.disableTotp("A1B2-C3D4")
        assertEquals("a1b2-c3d4", f.api.bodies["POST /v1/auth/totp/disable"]!!.single()["code"]!!.jsonPrimitive.content)
    }

    @Test fun sessionsListAndRevoke() = runBlocking {
        val other = f.api.newSession(f.api.users.first())
        val list = accounts.sessions()
        assertEquals(2, list.size)
        assertEquals(1, list.count { it.current == true })
        accounts.revoke(other.id)
        assertTrue(other.revoked)
    }

    @Test fun aSecretIsNeverInAPromptsText() {
        assertFalse(ReauthPrompt(true) {}.toString().contains("pw"))
        assertFalse(ReauthStep.Code(Secret("TOKEN-VALUE")).toString().contains("TOKEN-VALUE"))
    }
}
