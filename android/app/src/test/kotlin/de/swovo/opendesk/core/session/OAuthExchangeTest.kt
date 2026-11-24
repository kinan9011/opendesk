package de.swovo.opendesk.core.session

import de.swovo.opendesk.core.instance.InstanceResolver
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.net.testApp
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OAuthExchangeTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private val oauth = OAuthSignIn()

    @Before fun start() { f = SessionFixture.start(tmp.root); f.api.user("ada") }
    @After fun stop() { runCatching { f.server.close() } }

    private fun flow() = SignInFlow(f.store, InstanceResolver(apiHttpClient(), testApp(), true), oauth, f.instance, null, false)

    @Test fun theWholeNativeFlowSignsIn() = runBlocking {
        f.store.bootstrap()
        val flow = flow()
        val url = flow.oauthStartUrl("github").toHttpUrl()
        f.api.oauthCodes["one-time"] = url.queryParameter("code_challenge")!!
        assertTrue(oauth.isPending)
        val outcome = oauth.complete("opendesk://auth/callback?code=one-time&state=${url.queryParameter("state")}") as OAuthOutcome.Code
        assertEquals(SignInOutcome.SignedIn(false), flow.exchangeOAuth(outcome.code, outcome.verifier))
        assertEquals(Phase.Ready, f.store.state.value.phase)
        val body = f.api.bodies["POST /v1/auth/oauth/exchange"]!!.single()
        assertEquals(setOf("code", "code_verifier"), body.keys)
        assertEquals("the verifier is sent in the body only", outcome.verifier.reveal(), body["code_verifier"]!!.jsonPrimitive.content)
        assertTrue(f.api.requests.none { it.url.toString().contains(outcome.verifier.reveal()) })
    }

    @Test fun aCodeMadeForAnotherVerifierIsRefusedAndSpent() = runBlocking {
        f.store.bootstrap()
        val flow = flow()
        val url = flow.oauthStartUrl("github").toHttpUrl()
        // An attacker's code, started with the attacker's challenge.
        f.api.oauthCodes["attacker-code"] = de.swovo.opendesk.core.security.Pkce.challenge("attacker-verifier-attacker-verifier-attacker-verifier")
        val outcome = oauth.complete("opendesk://auth/callback?code=attacker-code&state=${url.queryParameter("state")}") as OAuthOutcome.Code
        val failure = runCatching { flow.exchangeOAuth(outcome.code, outcome.verifier) }.exceptionOrNull() as ApiError.Problem
        assertEquals("invalid_code", failure.code)
        assertEquals(Phase.SignedOut, f.store.state.value.phase)
        assertTrue("spent", f.api.oauthCodes.isEmpty())
    }
}
