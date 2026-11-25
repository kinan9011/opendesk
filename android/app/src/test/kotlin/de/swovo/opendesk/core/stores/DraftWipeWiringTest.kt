package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.session.SessionFixture
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DraftWipeWiringTest {
    @get:Rule val tmp = TemporaryFolder()

    private suspend fun fixture(): Pair<SessionFixture, DraftStore> {
        val f = SessionFixture.start(tmp.newFolder())
        val drafts = DraftStore(f.sealed)
        AccountWipes.install(f.store, drafts, null, f.scope)
        f.store.bootstrap()
        f.signIn("u1"); f.signIn("u2")
        f.until { it.accounts.size == 2 && it.phase == de.swovo.opendesk.core.session.Phase.Ready }
        return f to drafts
    }

    private suspend fun DraftStore.put(f: SessionFixture, user: String) = save(f.store.state.value.accounts.first { it.userId == user }, "t1", DraftKind.Reply, Draft("private words of $user"))
    private suspend fun DraftStore.has(f: SessionFixture, user: String) = load(f.store.state.value.accounts.first { it.userId == user }, "t1", DraftKind.Reply) != null
    private suspend fun gone(block: suspend () -> Boolean) = withTimeout(4000) { while (block()) delay(20) }

    @Test fun everyWayAnAccountEndsWipesItsDrafts() = runBlocking {
        // Sign out of one account.
        var (f, drafts) = fixture()
        drafts.put(f, "u1"); drafts.put(f, "u2")
        val u1 = f.store.state.value.accounts.first { it.userId == "u1" }; val u2 = f.store.state.value.accounts.first { it.userId == "u2" }
        f.store.signOut(u1)
        gone { f.sealed.names().any { it.startsWith("draft.") && it.contains(".reply.") && drafts.load(u1, "t1", DraftKind.Reply) != null } }
        assertNull(drafts.load(u1, "t1", DraftKind.Reply)); assertNotNull("the other account keeps its draft", drafts.load(u2, "t1", DraftKind.Reply))

        // Sign out of everything.
        f.store.signOutAll()
        gone { drafts.load(u2, "t1", DraftKind.Reply) != null }
        assertEquals(emptyList<String>(), f.sealed.names().filter { it.startsWith("draft.") })
    }

    @Test fun aSessionTheServerEndedWipesTheDrafts() = runBlocking {
        val (f, drafts) = fixture()
        drafts.put(f, "u1"); drafts.put(f, "u2")
        val u1 = f.store.state.value.accounts.first { it.userId == "u1" }
        f.api.live().filter { it.userId == "u1" }.forEach { f.api.revoke(it) }
        // The next call of that account is refused; the client reports it and the store removes the account.
        runCatching { f.store.client(u1).get<de.swovo.opendesk.core.model.EmptyBody>("v1/me/sessions") }
        gone { drafts.load(u1, "t1", DraftKind.Reply) != null }
        assertNull(drafts.load(u1, "t1", DraftKind.Reply))
    }

    @Test fun deletingTheAccountWipesTheDrafts() = runBlocking {
        val (f, drafts) = fixture()
        drafts.put(f, "u2")
        val u2 = f.store.state.value.accounts.first { it.userId == "u2" }
        f.store.deleteAccount("pw", null)
        gone { drafts.load(u2, "t1", DraftKind.Reply) != null }
        assertNull(drafts.load(u2, "t1", DraftKind.Reply))
    }
}
