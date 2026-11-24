package de.swovo.opendesk.core.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import de.swovo.opendesk.core.instance.InstanceResolver
import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.FakeApi
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.net.dispatcher
import de.swovo.opendesk.core.net.testApp
import de.swovo.opendesk.core.net.testInstance
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.storage.Prefs
import de.swovo.opendesk.core.storage.SealedStore
import de.swovo.opendesk.core.storage.TokenVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockWebServer
import java.io.File
import javax.crypto.KeyGenerator

/** A store, its sealed files and the API model, built the way the app builds them; a second fixture on the same files is a restart. */
class SessionFixture(val dir: File, val server: MockWebServer, val api: FakeApi, private val key: javax.crypto.SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val vaultStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "vault.preferences_pb") })
    val prefsStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "prefs.preferences_pb") })
    val box = AesGcmBox { key }
    val sealed = SealedStore(vaultStore, box)
    val instance = testInstance(server)
    val left = java.util.concurrent.CopyOnWriteArrayList<String>()
    val events = java.util.concurrent.CopyOnWriteArrayList<String>()

    val store = SessionStore(
        keyring = AccountKeyring(sealed),
        vault = TokenVault(sealed),
        prefs = Prefs(prefsStore),
        factory = { inst, slot, handler -> ApiClient(inst, apiHttpClient(), slot, testApp(), scope, allowDevHosts = true, onSignedOut = handler) },
        resolver = InstanceResolver(apiHttpClient(), testApp(), allowDevHosts = true),
        scope = scope,
    ).also { s ->
        s.onLeave = { events += "leave" }
        s.onReady = { events += "ready:${it.id}" }
        s.onAccountEnded = { account, remaining -> events += "ended:${account.userId}:${remaining.size}" }
    }

    /** The same files and key, a new store: the app after a restart. */
    suspend fun restart(): SessionFixture {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancelAndJoin()
        return SessionFixture(dir, server, api, key)
    }

    /** A sign-in as the sign-in flow ends it: a client holding a fresh session in memory, handed to the store. */
    suspend fun signIn(userId: String, workspaces: List<String> = listOf("w1")) {
        val user = api.users.firstOrNull { it.id == userId } ?: api.user(userId, workspaces)
        val client = store.newSignInClient(instance)
        client.adopt(ApiJson.decodeFromString(AuthResult.serializer(), api.resultJson(api.newSession(user))))
        store.signedIn(client, null)
    }

    suspend fun until(timeoutMs: Long = 5_000, condition: (SessionState) -> Boolean): SessionState =
        withTimeout(timeoutMs) { store.state.first(condition) }

    suspend fun settle() = delay(50)

    fun fileText(name: String): String = File(dir, name).takeIf { it.exists() }?.readBytes()?.toString(Charsets.ISO_8859_1) ?: ""

    companion object {
        fun start(dir: File): SessionFixture {
            val server = MockWebServer().also { it.start() }
            val api = FakeApi()
            server.dispatcher = dispatcher { api.handle(it) }
            return SessionFixture(dir, server, api)
        }
    }
}
