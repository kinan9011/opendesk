package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.session.SessionFixture
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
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

/** A sign-in for the recent-sign-in check is for the person who is signed in, or it is refused and the other session is ended (S1). */
class AccountReauthTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private lateinit var accounts: AccountStore
    private val credential: JsonObject = buildJsonObject { put("id", "cred") }

    @Before fun start() = runBlocking {
        f = SessionFixture.start(tmp.root)
        f.api.user("ada"); f.api.user("bob")
        f.store.bootstrap()
        f.signIn("ada")
        accounts = AccountStore(f.store)
    }

    @After fun stop() { runCatching { f.server.close() } }

    @Test fun aPasskeyOfAnotherAccountIsRefusedAndTheOldSessionStays() = runBlocking {
        val before = f.api.live().single()
        f.api.passkeyUserId = "bob" // a discoverable passkey: the person picked someone else's
        val begin = accounts.beginPasskeyReauth()
        val failure = runCatching { accounts.reauthenticateWithPasskey(begin.passkeyToken, credential) }.exceptionOrNull()
        assertTrue("refused: $failure", failure is ReauthMismatch)
        assertTrue("the other account's new session was ended on the server", (failure as ReauthMismatch).ended)
        assertEquals("one logout call for the new session", 1, f.api.logoutCount.get())
        assertFalse("the open session is untouched", before.revoked)
        assertEquals("only the open session is live", listOf(before.id), f.api.live().map { it.id })
        // The open client still works with its own token and the open user did not change.
        assertEquals("ada", f.store.state.value.user?.id)
        assertEquals(ReauthStep.Done, accounts.reauthenticate("pw", null))
    }

    @Test fun theRefusalIsPlainWordsAndNamesNothingOfTheOtherAccount() = runBlocking {
        f.api.passkeyUserId = "bob"
        val begin = accounts.beginPasskeyReauth()
        val failure = runCatching { accounts.reauthenticateWithPasskey(begin.passkeyToken, credential) }.exceptionOrNull()!!
        assertEquals("That sign-in was for another account, so it was refused and signed out again. Nothing was changed.", failure.userMessage)
        assertFalse(failure.message!!.contains("bob"))
    }

    @Test fun aPasskeyOfTheSameAccountIsAdopted() = runBlocking {
        val before = f.api.live().single()
        f.api.passkeyUserId = "ada"
        val begin = accounts.beginPasskeyReauth()
        assertEquals(ReauthStep.Done, accounts.reauthenticateWithPasskey(begin.passkeyToken, credential))
        assertTrue("the old session was ended", before.revoked)
        assertEquals("one session is live: the new one", 1, f.api.live().size)
        assertEquals("ada", f.api.live().single().userId)
    }

    @Test fun aCodeSignInForAnotherAccountIsRefusedToo() = runBlocking {
        // The second-factor step makes a session from the code: the person it is for must be the open one here as well.
        f.api.users.first { it.id == "bob" }.totp = "123456"
        val failure = runCatching { accounts.reauthenticateWithCode(de.swovo.opendesk.core.support.Secret("mfa-bob"), "123456") }.exceptionOrNull()
        assertTrue("refused: $failure", failure is ReauthMismatch)
        assertEquals("ada", f.store.state.value.user?.id)
        assertEquals("the new session was ended", listOf("ada"), f.api.live().map { it.userId })
    }

    @Test fun aSignInAnswerThatNamesNoUserIsRefusedInNeutralWordsNotAsAnotherAccount() = runBlocking {
        f.api.passkeyUserId = "ada"
        f.api.omitUser = true
        val begin = accounts.beginPasskeyReauth()
        val failure = runCatching { accounts.reauthenticateWithPasskey(begin.passkeyToken, credential) }.exceptionOrNull() as ReauthMismatch
        assertTrue(failure.unknown)
        assertFalse(failure.message!!.contains("another account"))
    }

    @Test fun aLegitimateSignInIsNotRefusedBecauseWhoIsSignedInWasNotLoadedYet() = runBlocking {
        // The app was restarted while the server could not answer /v1/me: an account is open and its profile is not known yet.
        val g = f.restart()
        g.api.meDown = true
        g.store.bootstrap()
        assertNull("who is signed in is not known", g.store.state.value.user)
        g.api.meDown = false
        val own = AccountStore(g.store)
        g.api.passkeyUserId = "ada"
        val begin = own.beginPasskeyReauth()
        assertEquals("the profile is read again and the sign-in is for the same person", ReauthStep.Done, own.reauthenticateWithPasskey(begin.passkeyToken, credential))
        assertEquals("ada", g.store.state.value.user?.id)
    }

    @Test fun aSignInForAnotherAccountIsStillRefusedWhenWhoIsSignedInWasNotLoadedYet() = runBlocking {
        val g = f.restart()
        g.api.meDown = true
        g.store.bootstrap()
        g.api.meDown = false
        val own = AccountStore(g.store)
        g.api.passkeyUserId = "bob"
        val begin = own.beginPasskeyReauth()
        val failure = runCatching { own.reauthenticateWithPasskey(begin.passkeyToken, credential) }.exceptionOrNull()
        assertTrue("refused: $failure", failure is ReauthMismatch && !failure.unknown)
    }

    @Test fun aSignInWithoutAKnownUserIsRefusedNotTrusted() = runBlocking {
        // A result that names no user cannot be matched to the open one: it is refused, never adopted.
        f.api.passkeyUserId = "ada"
        f.api.omitUser = true
        val begin = accounts.beginPasskeyReauth()
        val failure = runCatching { accounts.reauthenticateWithPasskey(begin.passkeyToken, credential) }.exceptionOrNull()
        assertTrue(failure is ReauthMismatch)
        assertNotNull(f.api.live().firstOrNull { it.userId == "ada" && !it.revoked })
        assertNull(runCatching { accounts.sessions() }.exceptionOrNull())
    }
}
