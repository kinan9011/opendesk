package de.swovo.opendesk.core.session

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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

class SessionStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture

    @Before fun start() { f = SessionFixture.start(tmp.root) }
    @After fun stop() { runCatching { f.server.close() } }

    @Test fun launchWithNoAccountIsSignedOut() = runBlocking {
        f.store.bootstrap()
        assertEquals(Phase.SignedOut, f.store.state.value.phase)
    }

    @Test fun signingInOpensTheOnlyWorkspaceAndPersistsTheAccount() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        val s = f.store.state.value
        assertEquals(Phase.Ready, s.phase)
        assertEquals("w1", s.workspace?.id)
        assertEquals("u1", s.user?.id)
        assertEquals(1, s.accounts.size)
        assertEquals(s.accounts.single().id, s.activeAccountId)
        assertEquals("w1", f.store.api.currentWorkspace())
        assertEquals(listOf("leave", "ready:w1"), f.events)
        // Nothing about the account is readable in the files.
        for (name in listOf("vault.preferences_pb", "prefs.preferences_pb")) {
            val text = f.fileText(name)
            assertFalse(name, text.contains("u1@acme.com"))
            assertFalse(name, text.contains("ref-"))
        }
    }

    // The sign-in form leaves the screen the moment the phase is Launching, which cancels the scope that called signedIn.
    @Test fun aSignInStillOpensTheAccountWhenItsScreenGoesAway() = runBlocking {
        f.store.bootstrap()
        val caller = launch(Dispatchers.IO) { f.signIn("u1") }
        val screenGone = launch(Dispatchers.Unconfined) {
            f.store.state.first { it.phase == Phase.Launching }
            caller.cancel()
        }
        screenGone.join()
        val s = f.until { it.phase == Phase.Ready }
        assertEquals("u1", s.user?.id)
        assertEquals(1, s.accounts.size)
        f.settle()
        assertEquals(listOf("leave", "ready:w1"), f.events)
    }

    @Test fun twoWorkspacesAskWhichAndRememberTheChoice() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1", listOf("w1", "w2"))
        assertEquals(Phase.NeedsWorkspace, f.store.state.value.phase)
        f.store.select(f.store.state.value.memberships.first { it.id == "w2" })
        assertEquals(Phase.Ready, f.store.state.value.phase)
        val again = f.restart()
        again.store.bootstrap()
        assertEquals("w2", again.store.state.value.workspace?.id)
        assertEquals(Phase.Ready, again.store.state.value.phase)
    }

    @Test fun anAccountSurvivesARestartThroughItsSealedRefreshToken() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        val before = f.api.refreshCount.get()
        val again = f.restart()
        again.store.bootstrap()
        assertEquals(Phase.Ready, again.store.state.value.phase)
        assertEquals("u1", again.store.state.value.user?.id)
        assertEquals("the access token was not kept, so the restart refreshed once", before + 1, f.api.refreshCount.get())
        // The rotated refresh token is the one kept.
        val third = again.restart()
        third.store.bootstrap()
        assertEquals(Phase.Ready, third.store.state.value.phase)
    }

    @Test fun aSixthAccountIsRefusedAndItsSessionEnded() = runBlocking {
        f.store.bootstrap()
        for (i in 1..5) f.signIn("u$i")
        assertEquals(5, f.store.state.value.accounts.size)
        val failure = runCatching { f.signIn("u6") }.exceptionOrNull()
        assertTrue("got $failure", failure is SignInException && failure.kind == SignInException.Kind.TooManyAccounts)
        assertEquals(5, f.store.state.value.accounts.size)
        assertTrue("the refused session was ended on the server", f.api.sessions.last().revoked)
        assertEquals("u5", f.store.state.value.user?.id)
    }

    @Test fun signingInAgainToAHeldAccountReplacesItsEarlierSession() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        val first = f.api.sessions.single()
        f.signIn("u1")
        assertEquals(1, f.store.state.value.accounts.size)
        assertTrue(first.revoked)
        assertEquals(1, f.api.live().size)
        val again = f.restart()
        again.store.bootstrap()
        assertEquals("the new session is the one stored", Phase.Ready, again.store.state.value.phase)
    }

    @Test fun switchingAccountStopsTheOldAndStartsTheNext() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.signIn("u2")
        f.events.clear()
        f.store.switchAccount(f.store.state.value.accounts.first().id)
        assertEquals("u1", f.store.state.value.user?.id)
        assertEquals(Phase.Ready, f.store.state.value.phase)
        assertEquals(listOf("leave", "ready:w1"), f.events)
    }

    @Test fun signOutRevokesThenWipes() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.store.signOut()
        assertEquals("the server session was ended", 1, f.api.logoutCount.get())
        assertTrue(f.api.live().isEmpty())
        val s = f.store.state.value
        assertEquals(Phase.SignedOut, s.phase)
        assertTrue(s.accounts.isEmpty())
        assertNull(s.user)
        assertNull(s.activeAccountId)
        assertEquals(emptyList<String>(), f.sealed.names().toList())
        val again = f.restart()
        again.store.bootstrap()
        assertEquals(Phase.SignedOut, again.store.state.value.phase)
    }

    @Test fun signOutWipesWhenTheNetworkFails() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.server.close()
        f.store.signOut()
        assertEquals(Phase.SignedOut, f.store.state.value.phase)
        assertEquals(emptyList<String>(), f.sealed.names().toList())
    }

    @Test fun removingAnAccountWipesItAndOnlyIt() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.signIn("u2")
        val first = f.store.state.value.accounts.first()
        f.events.clear()
        f.store.signOut(first)
        val s = f.store.state.value
        assertEquals(listOf("u2"), s.accounts.map { it.userId })
        assertEquals("the open account stayed open", "u2", s.user?.id)
        assertEquals(listOf("ended:u1:1"), f.events)
        assertFalse(("rt." + first.tokenKey) in f.sealed.names())
        assertTrue(("rt." + s.accounts.single().tokenKey) in f.sealed.names())
    }

    @Test fun signingOutTheOpenAccountOpensTheNext() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.signIn("u2")
        f.store.signOut()
        val s = f.store.state.value
        assertEquals("u1", s.user?.id)
        assertEquals(Phase.Ready, s.phase)
        assertEquals(1, s.accounts.size)
    }

    @Test fun signOutAllEndsEverySession() = runBlocking {
        f.store.bootstrap()
        for (i in 1..3) f.signIn("u$i")
        f.store.signOutAll()
        assertEquals(Phase.SignedOut, f.store.state.value.phase)
        assertTrue(f.api.live().isEmpty())
        assertTrue(f.store.state.value.accounts.isEmpty())
    }

    @Test fun aRevokedSessionRemovesOnlyThatAccount() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.signIn("u2")
        // u2 (open) is ended elsewhere.
        f.api.revoke(f.api.sessions.last())
        runCatching { f.store.api.get<de.swovo.opendesk.core.model.Me>("v1/me", workspace = de.swovo.opendesk.core.net.WorkspaceScope.None) }
        val s = f.until { it.accounts.size == 1 && it.phase == Phase.Ready }
        assertEquals("u1", s.user?.id)
        assertEquals("a revoked session is not asked to log out again", 0, f.api.logoutCount.get())
    }

    @Test fun launchWithARevokedSessionDropsTheAccountAndOpensTheNext() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.signIn("u2")
        f.api.revoke(f.api.sessions.last())
        val again = f.restart()
        again.store.bootstrap()
        val s = again.store.state.value
        assertEquals(listOf("u1"), s.accounts.map { it.userId })
        assertEquals("u1", s.user?.id)
    }

    @Test fun theLastAccountEndingReturnsToSignIn() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.api.revoke(f.api.sessions.single())
        val again = f.restart()
        again.store.bootstrap()
        assertEquals(Phase.SignedOut, again.store.state.value.phase)
        assertTrue(again.store.state.value.accounts.isEmpty())
    }

    @Test fun anUnreachableServerKeepsTheAccountOnARetryScreen() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.api.meDown = true
        val again = f.restart()
        again.store.bootstrap()
        assertTrue(again.store.state.value.phase is Phase.Unreachable)
        assertEquals(1, again.store.state.value.accounts.size)
        f.api.meDown = false
        again.store.retryLaunch()
        assertEquals(Phase.Ready, again.store.state.value.phase)
    }

    @Test fun deletingTheAccountWipesWithoutALogoutCall() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.store.deleteAccount("pw", null)
        assertEquals(Phase.SignedOut, f.store.state.value.phase)
        assertTrue(f.store.state.value.accounts.isEmpty())
        assertEquals("the server ended the sessions itself", 0, f.api.logoutCount.get())
        assertEquals(emptyList<String>(), f.sealed.names().toList())
        assertEquals("pw", f.api.bodies["DELETE /v1/me"]!!.single()["password"]!!.let { (it as kotlinx.serialization.json.JsonPrimitive).content })
    }

    @Test fun aRefusedDeleteKeepsTheAccount() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.server.close()
        assertNotNull(runCatching { f.store.deleteAccount("pw", null) }.exceptionOrNull())
        assertEquals(1, f.store.state.value.accounts.size)
    }

    @Test fun creatingAWorkspaceOpensIt() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1", listOf("w1", "w2"))
        assertEquals(Phase.NeedsWorkspace, f.store.state.value.phase)
        f.store.createWorkspace("Fresh")
        val s = f.store.state.value
        assertEquals(Phase.Ready, s.phase)
        assertEquals("w-new", s.workspace?.id)
        assertEquals("the server's own record", "WS w-new", s.workspace?.workspace?.name)
        assertEquals("w-new", f.store.api.currentWorkspace())
    }

    @Test fun losingAMembershipMovesToTheNextWorkspace() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1", listOf("w1", "w2"))
        f.store.select(f.store.state.value.memberships.first { it.id == "w1" })
        f.api.users.first { it.id == "u1" }.workspaces = listOf("w2")
        f.store.membershipChanged()
        val s = f.store.state.value
        assertEquals("w2", s.workspace?.id)
        assertEquals(Phase.Ready, s.phase)
        assertEquals(listOf("w2"), s.accounts.single().workspaceIds)
    }

    @Test fun losingEveryMembershipAsksToChooseOrCreate() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.api.users.first { it.id == "u1" }.workspaces = emptyList()
        f.store.membershipChanged()
        assertEquals(Phase.NeedsWorkspace, f.store.state.value.phase)
        assertNull(f.store.state.value.workspace)
    }

    @Test fun anUnreachableServerDuringAMembershipReloadChangesNothing() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        f.api.meDown = true
        f.store.membershipChanged()
        assertEquals(Phase.Ready, f.store.state.value.phase)
    }

    @Test fun rememberedInstanceSurvivesARestart() = runBlocking {
        f.store.bootstrap()
        f.store.rememberInstance(f.instance, null)
        val again = f.restart()
        again.store.bootstrap()
        assertEquals(f.instance, again.store.state.value.instance)
    }

    @Test fun stateNeverHoldsATokenInItsText() = runBlocking {
        f.store.bootstrap()
        f.signIn("u1")
        val text = f.store.state.value.toString()
        assertFalse(text.contains("acc-"))
        assertFalse(text.contains("ref-"))
    }
}
