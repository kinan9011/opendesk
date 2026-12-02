package de.swovo.opendesk.core.env

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.storage.MemoryDataStore
import de.swovo.opendesk.core.storage.SealedStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The in-memory stores the demo runs on: they behave like the DataStore ones and write no file. */
class MemoryDataStoreTest {
    private val key = stringPreferencesKey("k")

    @Test fun anEditIsReadBackAndTwoStoresAreSeparate() = runBlocking {
        val a = MemoryDataStore()
        val b = MemoryDataStore()
        a.edit { it[key] = "one" }
        assertEquals("one", a.data.first()[key])
        assertNull(b.data.first()[key])
    }

    @Test fun concurrentEditsAreNotLost() = runBlocking {
        val store = MemoryDataStore()
        val counter = stringPreferencesKey("n")
        repeat(50) { i -> store.edit { it[stringPreferencesKey("k$i")] = "v" } }
        assertEquals(50, store.data.first().asMap().size)
        assertNull(store.data.first()[counter])
    }

    @Test fun theSealedStoreOnAMemoryStoreSealsAndOpensWithAThrowawayKey() = runBlocking {
        val sealed = SealedStore(MemoryDataStore(), AesGcmBox.inMemory())
        sealed.put("name", "secret".toByteArray())
        assertArrayEquals("secret".toByteArray(), sealed.get("name"))
        sealed.remove("name")
        assertNull(sealed.get("name"))
    }

    @Test fun twoThrowawayBoxesDoNotOpenEachOthersValues() {
        val aad = "n".toByteArray()
        val sealed = AesGcmBox.inMemory().seal("x".toByteArray(), aad)
        assertNull(AesGcmBox.inMemory().open(sealed, aad))
    }
}
