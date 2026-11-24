package de.swovo.opendesk.core.session

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.security.Pkce
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class PkceTest {
    @Test fun rfc7636Vector() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun verifierShapeAndEntropy() {
        val seen = HashSet<String>()
        repeat(200) {
            val v = Pkce.verifier().reveal()
            assertEquals(64, v.length)
            assertTrue(v.all { it.isLetterOrDigit() || it in "-._~" })
            assertTrue(seen.add(v))
        }
        assertEquals("43 characters, unpadded", 43, Pkce.challenge(Pkce.verifier().reveal()).length)
    }

    @Test fun stateIsBase64UrlOfRandomBytes() {
        val s = Pkce.state()
        assertEquals(32, s.length)
        assertTrue(Regex("^[A-Za-z0-9_-]{32}$").matches(s))
        assertNotEquals(Pkce.state(), Pkce.state())
    }
}

class OAuthSignInTest {
    private val instance = Instance.CLOUD
    private fun start(oauth: OAuthSignIn, provider: String = "github"): HttpUrl = oauth.begin(instance, provider)
    private fun stateOf(url: HttpUrl) = url.queryParameter("state")!!
    private fun cb(query: String) = "opendesk://auth/callback?$query"

    @Test fun startUrlCarriesTheChallengeNotTheVerifier() {
        val oauth = OAuthSignIn()
        val url = start(oauth)
        assertEquals("https://api.opendesk.sh/v1/auth/oauth/github/start", url.toString().substringBefore('?'))
        assertEquals("native", url.queryParameter("client"))
        assertEquals("/inbox", url.queryParameter("redirect_to"))
        assertEquals(43, url.queryParameter("code_challenge")!!.length)
        assertEquals(32, stateOf(url).length)
        val outcome = oauth.complete(cb("code=abc&state=${stateOf(url)}")) as OAuthOutcome.Code
        assertEquals("the challenge is the verifier's S256", url.queryParameter("code_challenge"), Pkce.challenge(outcome.verifier.reveal()))
        assertFalse(url.toString().contains(outcome.verifier.reveal()))
        assertEquals("abc", outcome.code.reveal())
    }

    @Test fun stateMismatchRefused() {
        val oauth = OAuthSignIn()
        start(oauth)
        val outcome = oauth.complete(cb("code=abc&state=${"x".repeat(32)}")) as OAuthOutcome.Failure
        assertEquals(OAuthOutcome.Reason.StateMismatch, outcome.reason)
        assertEquals("The sign-in didn't finish. Try again.", outcome.message)
    }

    @Test fun missingStateRefused() {
        val oauth = OAuthSignIn()
        start(oauth)
        assertEquals(OAuthOutcome.Reason.StateMismatch, (oauth.complete(cb("code=abc")) as OAuthOutcome.Failure).reason)
        start(oauth)
        assertEquals("an empty state", OAuthOutcome.Reason.StateMismatch, (oauth.complete(cb("code=abc&state=")) as OAuthOutcome.Failure).reason)
    }

    @Test fun anErrorCallbackNeedsTheStateToo() {
        val oauth = OAuthSignIn()
        var url = start(oauth)
        assertEquals(OAuthOutcome.Reason.StateMismatch, (oauth.complete(cb("error=access_denied")) as OAuthOutcome.Failure).reason)
        url = start(oauth)
        val failure = oauth.complete(cb("error=access_denied&state=${stateOf(url)}")) as OAuthOutcome.Failure
        assertEquals(OAuthOutcome.Reason.Provider, failure.reason)
        assertEquals("Sign-in was cancelled at the provider.", failure.message)
    }

    @Test fun errorCodesMapToMessages() {
        val oauth = OAuthSignIn()
        for ((code, text) in mapOf(
            "email_unverified" to "That account's email isn't verified with the provider.",
            "signup_disabled" to "This server only accepts invited people.",
            "account_disabled" to "That account can't sign in.",
            "weird" to "The provider didn't complete the sign-in. Try again.",
        )) {
            val url = start(oauth)
            assertEquals(text, (oauth.complete(cb("error=$code&state=${stateOf(url)}")) as OAuthOutcome.Failure).message)
        }
        assertNull(OAuthOutcome.Failure(OAuthOutcome.Reason.Cancelled).message)
    }

    @Test fun callbackWithoutPendingAttemptIgnored() {
        val oauth = OAuthSignIn()
        assertNull(oauth.complete(cb("code=abc&state=${"x".repeat(32)}")))
        assertFalse(oauth.onCallback(cb("code=abc&state=${"x".repeat(32)}")))
    }

    @Test fun verifierIsOneShot() {
        val oauth = OAuthSignIn()
        val url = start(oauth)
        assertTrue(oauth.complete(cb("code=abc&state=${stateOf(url)}")) is OAuthOutcome.Code)
        assertFalse(oauth.isPending)
        assertNull("a replay of the same callback", oauth.complete(cb("code=abc&state=${stateOf(url)}")))
    }

    @Test fun aMismatchBurnsTheAttempt() {
        val oauth = OAuthSignIn()
        val url = start(oauth)
        oauth.complete(cb("code=evil&state=bad"))
        assertNull("the right state afterwards finds nothing pending", oauth.complete(cb("code=abc&state=${stateOf(url)}")))
    }

    @Test fun aNewAttemptReplacesTheOldOne() {
        val oauth = OAuthSignIn()
        val first = start(oauth)
        val second = start(oauth)
        assertNotEquals(stateOf(first), stateOf(second))
        val outcome = oauth.complete(cb("code=abc&state=${stateOf(first)}"))
        assertTrue("the earlier state is dead", outcome is OAuthOutcome.Failure)
    }

    @Test fun onlyTheExactCallbackShapeCountsAndNothingIsConsumedByOthers() {
        val oauth = OAuthSignIn()
        val url = start(oauth)
        val state = stateOf(url)
        for (bad in listOf(
            "opendesk://auth/callback/extra?code=a&state=$state", "opendesk://auth/other?code=a&state=$state", "opendesk://evil/callback?code=a&state=$state",
            "opendesk://user@auth/callback?code=a&state=$state", "opendesk://auth:8080/callback?code=a&state=$state", "opendesk://auth/callback?code=a&state=$state#frag",
            "https://auth/callback?code=a&state=$state", "opendesk:auth/callback?code=a&state=$state", "http://localhost/?code=a", "not a url", "",
        )) {
            assertNull(bad, oauth.complete(bad))
            assertTrue("$bad must not consume the pending attempt", oauth.isPending)
        }
        assertTrue(oauth.complete(cb("code=a&state=$state")) is OAuthOutcome.Code)
    }

    @Test fun theFirstOfARepeatedParameterWins() {
        val oauth = OAuthSignIn()
        val url = start(oauth)
        val outcome = oauth.complete(cb("code=first&code=second&state=${stateOf(url)}&state=forged")) as OAuthOutcome.Code
        assertEquals("first", outcome.code.reveal())
    }

    @Test fun missingOrHugeCodesAreRefused() {
        val oauth = OAuthSignIn()
        var url = start(oauth)
        assertEquals(OAuthOutcome.Reason.NoCode, (oauth.complete(cb("state=${stateOf(url)}")) as OAuthOutcome.Failure).reason)
        url = start(oauth)
        assertEquals(OAuthOutcome.Reason.NoCode, (oauth.complete(cb("code=&state=${stateOf(url)}")) as OAuthOutcome.Failure).reason)
        url = start(oauth)
        assertEquals(OAuthOutcome.Reason.NoCode, (oauth.complete(cb("code=${"a".repeat(4097)}&state=${stateOf(url)}")) as OAuthOutcome.Failure).reason)
    }

    @Test fun percentEncodedValuesAreDecoded() {
        val oauth = OAuthSignIn()
        val url = start(oauth)
        val outcome = oauth.complete(cb("code=a%2Bb%3D&state=${stateOf(url)}")) as OAuthOutcome.Code
        assertEquals("a+b=", outcome.code.reveal())
    }

    @Test fun anInvalidProviderIdIsRefused() {
        val oauth = OAuthSignIn()
        for (bad in listOf("", "Git Hub", "../x", "a".repeat(33), "git/hub")) {
            assertTrue(bad, runCatching { oauth.begin(instance, bad) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertFalse(oauth.isPending)
    }

    @Test fun cancelDropsTheAttempt() {
        val oauth = OAuthSignIn()
        val url = start(oauth)
        oauth.cancel()
        assertNull(oauth.complete(cb("code=a&state=${stateOf(url)}")))
    }

    @Test fun onCallbackTellsListenersTheOutcome() = runBlocking {
        val oauth = OAuthSignIn()
        val url = start(oauth)
        val first = this.async(kotlinx.coroutines.Dispatchers.Unconfined) { withTimeout(3000) { oauth.results.first() } }
        assertTrue(oauth.onCallback(cb("code=abc&state=${stateOf(url)}")))
        assertTrue(first.await() is OAuthOutcome.Code)
    }

    @Test fun outcomesNeverPrintTheirSecrets() {
        val oauth = OAuthSignIn(SecureRandom())
        val url = start(oauth)
        val outcome = oauth.complete(cb("code=SECRET-CODE&state=${stateOf(url)}")) as OAuthOutcome.Code
        assertFalse(outcome.toString().contains("SECRET"))
        assertFalse(outcome.code.toString().contains("SECRET"))
        assertTrue(ApiError.SignedOut().message!!.isNotEmpty())
    }
}
