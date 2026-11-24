package de.swovo.opendesk.core.storage

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.edit
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.Me
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.AccountKeyring
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator

class SealedStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file get() = File(tmp.root, "v.preferences_pb")
    private val data by lazy { PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }) }
    private val sealed by lazy { SealedStore(data, AesGcmBox { key }) }

    @Test fun plaintextNeverReachesTheStore() = runBlocking {
        val vault = TokenVault(sealed)
        vault.slot("u1@https://api.x").set(Secret("REFRESH-TOKEN-VALUE"))
        assertEquals("REFRESH-TOKEN-VALUE", vault.slot("u1@https://api.x").get()?.reveal())
        val values = data.data.first().asMap().values.map { it.toString() }
        assertTrue(values.isNotEmpty())
        for (value in values) assertFalse(value.contains("REFRESH"))
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("REFRESH-TOKEN"))
    }

    @Test fun accountsAreIsolatedAndRemoveWipes() = runBlocking {
        val vault = TokenVault(sealed)
        vault.slot("a").set(Secret("tok-a"))
        vault.slot("b").set(Secret("tok-b"))
        vault.slot("a").clear()
        assertNull(vault.slot("a").get())
        assertEquals("tok-b", vault.slot("b").get()?.reveal())
    }

    @Test fun aSealedValueCannotBeMovedToAnotherRecord() = runBlocking {
        val vault = TokenVault(sealed)
        vault.slot("a").set(Secret("tok-a"))
        val raw = data.data.first()[stringPreferencesKey("rt.a")]!!
        data.edit { it[stringPreferencesKey("rt.b")] = raw }
        assertNull("opens only under its own name", vault.slot("b").get())
        assertEquals("tok-a", vault.slot("a").get()?.reveal())
    }

    @Test fun anUnreadableRecordReadsAsAbsentAndIsRemoved() = runBlocking {
        data.edit { it[stringPreferencesKey("rt.a")] = "not-base64-!!" }
        assertNull(TokenVault(sealed).slot("a").get())
        assertFalse("rt.a" in sealed.names())
        data.edit { it[stringPreferencesKey("rt.a")] = java.util.Base64.getEncoder().encodeToString(ByteArray(40)) }
        assertNull(TokenVault(sealed).slot("a").get())
        assertFalse("rt.a" in sealed.names())
    }

    @Test fun aReplacedKeyMeansNoAccountsNotACrash() = runBlocking {
        val keyring = AccountKeyring(sealed)
        keyring.save(AccountKeyring.Saved("x", listOf(account("u1"))))
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val reopened = AccountKeyring(SealedStore(data, AesGcmBox { other }))
        assertEquals(AccountKeyring.Saved(), reopened.load())
    }

    @Test fun keyringRoundTripAndEmptyRemoves() = runBlocking {
        val keyring = AccountKeyring(sealed)
        val a = account("u1")
        keyring.save(AccountKeyring.Saved(a.id, listOf(a)))
        assertEquals(AccountKeyring.Saved(a.id, listOf(a)), keyring.load())
        for (value in data.data.first().asMap().values) assertFalse(value.toString().contains("u1@acme.com"))
        keyring.save(AccountKeyring.Saved())
        assertTrue(sealed.names().isEmpty())
    }

    @Test fun maxAccountsIsFive() { assertEquals(5, AccountKeyring.MAX_ACCOUNTS) }

    @Test fun prefsRoundTrip() = runBlocking {
        val prefs = Prefs(data)
        assertNull(prefs.instance())
        prefs.setInstance(Instance.CLOUD)
        assertEquals(Instance.CLOUD, prefs.instance())
        prefs.setInstance(null)
        assertNull(prefs.instance())
        assertFalse(prefs.askedForPush())
        prefs.setAskedForPush(true)
        assertTrue(prefs.askedForPush())
    }

    @Test fun aStoredInstanceThatIsNoLongerAcceptableIsIgnored() = runBlocking {
        val prefs = Prefs(data, allowDevHosts = false)
        data.edit { it[stringPreferencesKey("instance")] = """{"appOrigin":"http://desk.acme.com/","apiUrl":"http://desk.acme.com/","selfHosted":true}""" }
        assertNull(prefs.instance())
        data.edit { it[stringPreferencesKey("instance")] = """{"appOrigin":"https://desk.acme.com/","apiUrl":"https://desk.acme.com/","gatewayUrl":"ws://desk.acme.com/socket","selfHosted":true}""" }
        assertNull("a plain ws gateway", prefs.instance())
        data.edit { it[stringPreferencesKey("instance")] = "not json" }
        assertNull(prefs.instance())
        data.edit { it[stringPreferencesKey("instance")] = """{"appOrigin":"http://localhost:8080/","apiUrl":"http://localhost:8080/","selfHosted":true}""" }
        assertNull("localhost needs the debug flag", prefs.instance())
        assertEquals("http://localhost:8080/", Prefs(data, allowDevHosts = true).instance()?.apiUrl?.toString())
    }

    private fun account(id: String) = DeviceAccount.from(Instance.CLOUD, Me(User(id, "$id@acme.com", "Ada")))
}
