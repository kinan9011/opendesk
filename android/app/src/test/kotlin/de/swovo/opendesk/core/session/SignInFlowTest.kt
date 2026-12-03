package de.swovo.opendesk.core.session

import de.swovo.opendesk.core.instance.InstanceResolver
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.net.testApp
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SignInFlowTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture

    @Before fun start() { f = SessionFixture.start(tmp.root); f.api.user("ada") }
    @After fun stop() { runCatching { f.server.close() } }

    private fun flow(adding: Boolean = false) = SignInFlow(f.store, InstanceResolver(apiHttpClient(), testApp(), true), de.swovo.opendesk.core.session.OAuthSignIn(), f.instance, null, adding)

    @Test fun passwordSignInFilesTheAccountAndOpensIt() = runBlocking {
        f.store.bootstrap()
        val outcome = flow().signIn("ada@acme.com", "pw", null)
        assertEquals(SignInOutcome.SignedIn(false), outcome)
        assertEquals(Phase.Ready, f.store.state.value.phase)
        assertEquals("ada", f.store.state.value.user?.id)
    }

    @Test fun aSignInWithoutARefreshTokenIsRefusedAndFilesNothing() = runBlocking {
        f.api.omitRefresh = true
        f.store.bootstrap()
        val failure = runCatching { flow().signIn("ada@acme.com", "pw", null) }.exceptionOrNull()
        assertTrue("got $failure", failure is SignInException && failure.kind == SignInException.Kind.NoRefreshToken)
        assertEquals(Phase.SignedOut, f.store.state.value.phase)
        assertTrue(f.store.state.value.accounts.isEmpty())
    }

    @Test fun wrongPasswordIsTheSameAnswerAsAnUnknownUser() = runBlocking {
        f.store.bootstrap()
        val a = runCatching { flow().signIn("ada@acme.com", "nope", null) }.exceptionOrNull() as ApiError.Problem
        val b = runCatching { flow().signIn("ghost@acme.com", "nope", null) }.exceptionOrNull() as ApiError.Problem
        assertEquals(a.message, b.message)
        assertEquals("That email and password don't match.", a.message)
        assertEquals(Phase.SignedOut, f.store.state.value.phase)
    }

    @Test fun twoFactorAsksForACodeThenSignsIn() = runBlocking {
        f.api.users.first().totp = "123456"
        f.store.bootstrap()
        val outcome = flow().let { fl ->
            val mfa = fl.signIn("ada@acme.com", "pw", null) as SignInOutcome.Mfa
            assertEquals(Phase.SignedOut, f.store.state.value.phase)
            fl.verifyMfa(mfa.token, " 123 456 ")
            mfa
        }
        assertEquals("mfa-ada", outcome.token.reveal())
        assertEquals(Phase.Ready, f.store.state.value.phase)
        assertEquals("spaces are removed from a 6 digit code", "123456", f.api.bodies["POST /v1/auth/mfa"]!!.last()["code"]!!.jsonPrimitive.content)
    }

    @Test fun aWrongCodeStaysOnTheCodeStep() = runBlocking {
        f.api.users.first().totp = "123456"
        f.store.bootstrap()
        val fl = flow()
        val mfa = fl.signIn("ada@acme.com", "pw", null) as SignInOutcome.Mfa
        val failure = runCatching { fl.verifyMfa(mfa.token, "000000") }.exceptionOrNull() as ApiError.Problem
        assertEquals("That code didn't work. Try a fresh one.", failure.message)
        fl.verifyMfa(mfa.token, "123456")
        assertEquals(Phase.Ready, f.store.state.value.phase)
    }

    @Test fun cleanCodeKeepsRecoveryCodesWithTheirDashes() {
        assertEquals("123456", cleanCode("123 456"))
        assertEquals("abcd-1234-efgh", cleanCode("  ABCD-1234-EFGH "))
        assertEquals("a1b2c3", cleanCode("A1B2C3"))
    }

    @Test fun registerCreatesAndSignsIn() = runBlocking {
        f.store.bootstrap()
        val outcome = flow().register("Grace", "grace@acme.com", "a-long-password", null)
        assertEquals(SignInOutcome.SignedIn(false), outcome)
        assertEquals("Grace", f.store.state.value.user?.name)
        val taken = runCatching { flow().register("Grace", "grace@acme.com", "x", null) }.exceptionOrNull() as ApiError.Problem
        assertEquals("An account with that email already exists.", taken.message)
    }

    @Test fun forgotPasswordPostsOnlyTheEmail() = runBlocking {
        f.store.bootstrap()
        flow().forgotPassword("ada@acme.com", null)
        val body = f.api.bodies["POST /v1/auth/password/forgot"]!!.single()
        assertEquals(setOf("email"), body.keys)
    }

    @Test fun humanCheckSendsTheTurnstileTokenAndNeverAppAttest() = runBlocking {
        f.api.turnstileRequired = true
        f.store.bootstrap()
        val fl = flow()
        fl.useInstance(f.instance, de.swovo.opendesk.core.model.AuthConfig(turnstileSiteKey = "0x4AAA"))
        fl.signIn("ada@acme.com", "pw", "ts-1")
        val body = f.api.bodies["POST /v1/auth/login"]!!.last()
        assertEquals("ts-1", body["turnstile_token"]!!.jsonPrimitive.content)
        assertFalse("app_attest" in body.keys)
        assertFalse(f.api.requests.any { it.url.encodedPath.contains("app-attest") })
    }

    @Test fun neverSendsAppAttestOrATokenWhenTheInstanceHasNoCheck() = runBlocking {
        f.store.bootstrap()
        val fl = flow()
        fl.useInstance(f.instance, de.swovo.opendesk.core.model.AuthConfig(turnstileSiteKey = null))
        fl.signIn("ada@acme.com", "pw", "ignored")
        val body = f.api.bodies["POST /v1/auth/login"]!!.last()
        assertFalse("turnstile_token" in body.keys)
        assertFalse("app_attest" in body.keys)
    }

    @Test fun requiredButNoTokenBlocksTheSubmitBeforeTheNetwork() = runBlocking {
        f.api.turnstileRequired = true
        f.store.bootstrap()
        val fl = flow()
        fl.useInstance(f.instance, de.swovo.opendesk.core.model.AuthConfig(turnstileSiteKey = "0x4AAA"))
        val failure = runCatching { fl.signIn("ada@acme.com", "pw", null) }.exceptionOrNull()
        assertTrue(failure is SignInException && failure.kind == SignInException.Kind.HumanCheckMissing)
        assertNull(f.api.bodies["POST /v1/auth/login"])
    }

    @Test fun aRefusedCheckSurfacesTheCaptchaMessageAndNeedsANewToken() = runBlocking {
        f.api.turnstileRequired = true
        f.store.bootstrap()
        val fl = flow()
        fl.useInstance(f.instance, de.swovo.opendesk.core.model.AuthConfig(turnstileSiteKey = "0x4AAA"))
        fl.signIn("ada@acme.com", "pw", "ts-1")
        f.store.signOut()
        val replay = runCatching { fl.signIn("ada@acme.com", "pw", "ts-1") }.exceptionOrNull() as ApiError.Problem
        assertEquals("captcha_failed", replay.code)
        assertEquals("This device couldn't be verified. Try again, or sign in another way.", replay.message)
    }

    @Test fun changePasswordFlagIsSurfaced() = runBlocking {
        f.api.changePasswordOnLogin = true
        f.store.bootstrap()
        assertEquals(SignInOutcome.SignedIn(changePassword = true), flow().signIn("ada@acme.com", "pw", null))
        assertEquals(Phase.Ready, f.store.state.value.phase)
    }

    @Test fun aPasskeySignInSendsTheTokenAndTheSystemsCredentialAndFilesTheAccount() = runBlocking {
        f.store.bootstrap()
        val fl = flow()
        val begin = fl.beginPasskey()
        val unwrapped = de.swovo.opendesk.core.session.PasskeyJson.requestOptions(begin.options, "fallback")!!
        assertTrue(unwrapped.contains("Y2hhbGxlbmdl"))
        val credential = kotlinx.serialization.json.buildJsonObject { put("id", "cred-1"); put("type", "public-key") }
        assertEquals(SignInOutcome.SignedIn(false), fl.finishPasskey(begin.passkeyToken, credential))
        val body = f.api.bodies["POST /v1/auth/passkey/login/finish"]!!.single()
        assertEquals(begin.passkeyToken.reveal(), body["passkey_token"]!!.jsonPrimitive.content)
        assertEquals("cred-1", body["credential"]!!.let { it as kotlinx.serialization.json.JsonObject }["id"]!!.jsonPrimitive.content)
        assertEquals(Phase.Ready, f.store.state.value.phase)
    }

    @Test fun aPasskeyTokenWorksOnce() = runBlocking {
        f.store.bootstrap()
        val fl = flow()
        val begin = fl.beginPasskey()
        fl.finishPasskey(begin.passkeyToken, kotlinx.serialization.json.JsonObject(emptyMap()))
        f.store.signOut()
        val replay = runCatching { fl.finishPasskey(begin.passkeyToken, kotlinx.serialization.json.JsonObject(emptyMap())) }.exceptionOrNull()
        assertTrue(replay is ApiError.Problem)
        assertEquals(Phase.SignedOut, f.store.state.value.phase)
    }

    @Test fun addingAnAccountKeepsTheOpenOneUntilTheNewOneIsIn() = runBlocking {
        f.api.user("bob")
        f.store.bootstrap()
        flow().signIn("ada@acme.com", "pw", null)
        val adding = flow(adding = true)
        assertEquals("ada", f.store.state.value.user?.id)
        adding.signIn("bob@acme.com", "pw", null)
        assertEquals("bob", f.store.state.value.user?.id)
        assertEquals(2, f.store.state.value.accounts.size)
    }

    @Test fun movingToAnotherServerIsRememberedOnlyWhenNotAdding() = runBlocking {
        f.store.bootstrap()
        val adding = flow(adding = true)
        adding.useInstance(f.instance.copy(selfHosted = false), null)
        assertNull(f.prefsStore.let { de.swovo.opendesk.core.storage.Prefs(it).instance() })
        flow().useInstance(f.instance, null)
        assertEquals(f.instance, de.swovo.opendesk.core.storage.Prefs(f.prefsStore).instance())
    }

    @Test fun mfaAndLinkTokensNeverShowInTheirText() {
        val outcomes = listOf(SignInOutcome.Mfa(Secret("MFA-SECRET")), SignInOutcome.Link(Secret("LINK-SECRET"), "a@b.co"))
        for (o in outcomes) assertFalse(o.toString().contains("SECRET"))
    }
}
