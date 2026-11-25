package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.FakeClock
import de.swovo.opendesk.core.net.testInstance
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.storage.SealedStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

class DraftStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = FakeClock(1_000_000)
    private lateinit var file: java.io.File
    private lateinit var data: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>
    private lateinit var sealed: SealedStore
    private lateinit var drafts: DraftStore

    private fun account(user: String, host: String = "https://api.opendesk.sh") =
        DeviceAccount(instance = de.swovo.opendesk.core.instance.Instance(host.toHttpUrl(), host.toHttpUrl(), null, true), userId = user)

    private val ada = account("u1"); private val bo = account("u2")

    @Before fun setUp() {
        file = tmp.newFile("vault.preferences_pb").also { it.delete() }
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        data = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        sealed = SealedStore(data, AesGcmBox { key })
        drafts = DraftStore(sealed, clock)
    }

    @After fun tearDown() { scope.cancel() }

    private fun fileText() = if (file.exists()) file.readBytes().toString(Charsets.ISO_8859_1) else ""

    @Test fun aDraftRoundTrips() = runBlocking {
        drafts.save(ada, "t1", DraftKind.Reply, Draft("Hello Bo", cc = listOf("c@x.com"), attachmentIds = listOf("a1")))
        val d = drafts.load(ada, "t1", DraftKind.Reply)!!
        assertEquals("Hello Bo", d.text); assertEquals(listOf("c@x.com"), d.cc); assertEquals(listOf("a1"), d.attachmentIds)
        assertNull(drafts.load(ada, "t1", DraftKind.Note)); assertNull(drafts.load(ada, "t2", DraftKind.Reply))
    }

    @Test fun plaintextNeverReachesTheFile() = runBlocking {
        drafts.save(ada, "t1", DraftKind.Reply, Draft("a very private customer reply", cc = listOf("secret@example.org")))
        val raw = fileText()
        assertFalse(raw.contains("private customer reply")); assertFalse(raw.contains("secret@example.org")); assertFalse("the account is a digest, not its id", raw.contains(ada.id))
        assertTrue("something was stored", raw.isNotEmpty())
    }

    @Test fun signOutWipesTheAccountsDrafts() = runBlocking {
        drafts.save(ada, "t1", DraftKind.Reply, Draft("one")); drafts.save(ada, "t2", DraftKind.Note, Draft("two"))
        drafts.wipe(ada)
        assertNull(drafts.load(ada, "t1", DraftKind.Reply)); assertNull(drafts.load(ada, "t2", DraftKind.Note))
        assertEquals(emptySet<String>(), sealed.names().filter { it.startsWith("draft.") }.toSet())
    }

    @Test fun otherAccountsDraftsSurvive() = runBlocking {
        drafts.save(ada, "t1", DraftKind.Reply, Draft("ada's")); drafts.save(bo, "t1", DraftKind.Reply, Draft("bo's"))
        drafts.wipe(ada)
        assertNull(drafts.load(ada, "t1", DraftKind.Reply)); assertEquals("bo's", drafts.load(bo, "t1", DraftKind.Reply)?.text)
    }

    @Test fun aDraftCannotBeMovedToAnotherTicket() = runBlocking {
        drafts.save(ada, "t1", DraftKind.Reply, Draft("for t1"))
        val from = drafts.recordName(ada, "t1", DraftKind.Reply)!!; val to = drafts.recordName(ada, "t2", DraftKind.Reply)!!
        val raw = data.data.first()[androidx.datastore.preferences.core.stringPreferencesKey(from)]!!
        data.edit { it[androidx.datastore.preferences.core.stringPreferencesKey(to)] = raw }
        assertNull("a sealed record only opens under its own name", drafts.load(ada, "t2", DraftKind.Reply))
        assertEquals("for t1", drafts.load(ada, "t1", DraftKind.Reply)?.text)
    }

    @Test fun expiredDraftIsDropped() = runBlocking {
        drafts.save(ada, "t1", DraftKind.Reply, Draft("old"))
        clock.now += DraftStore.MAX_AGE_MS + 1
        assertNull(drafts.load(ada, "t1", DraftKind.Reply))
        assertEquals(emptyList<String>(), sealed.names().filter { it.startsWith("draft.") })
    }

    @Test fun anEmptyDraftIsNotKept() = runBlocking {
        drafts.save(ada, "t1", DraftKind.Reply, Draft("hello")); drafts.save(ada, "t1", DraftKind.Reply, Draft("   "))
        assertNull(drafts.load(ada, "t1", DraftKind.Reply))
    }

    @Test fun anUnsafeTicketIdIsRefused() = runBlocking {
        for (id in listOf("../x", "a b", "", "x".repeat(65), "a.b")) { drafts.save(ada, id, DraftKind.Reply, Draft("x")); assertNull(id, drafts.load(ada, id, DraftKind.Reply)) }
        assertEquals(emptyList<String>(), sealed.names().filter { it.startsWith("draft.") })
    }

    @Test fun clearRemovesOnlyThatKind() = runBlocking {
        drafts.save(ada, "t1", DraftKind.Reply, Draft("r")); drafts.save(ada, "t1", DraftKind.Note, Draft("n"))
        drafts.clear(ada, "t1", DraftKind.Reply)
        assertNull(drafts.load(ada, "t1", DraftKind.Reply)); assertEquals("n", drafts.load(ada, "t1", DraftKind.Note)?.text)
    }
}

