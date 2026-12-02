package de.swovo.opendesk.demo

import android.content.Context
import de.swovo.opendesk.app.AppEnvironment
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.AccountKeyring
import de.swovo.opendesk.core.storage.MemoryDataStore
import de.swovo.opendesk.core.storage.Prefs
import de.swovo.opendesk.core.storage.SealedStore
import de.swovo.opendesk.core.storage.TokenVault
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID

/**
 * What the demo's container stands on: the in-process backend behind the app's own client, stores in memory with a key
 * made for the run, no realtime, no push, no link, no notification channel, and a cache folder that goes with the demo. It
 * holds no reference to the real vault, the Keystore, the app's data files or Firebase (`DemoIsolationTest` reads this
 * package's source for each of them).
 */
object DemoEnvironment {
    /** Removes the cache folders of demos a process death left behind (a demo's folder is deleted when it is closed, which a death never does). Run once at start, when no demo can be running. */
    fun sweep(context: Context) {
        context.cacheDir.listFiles { f -> f.isDirectory && f.name.startsWith("demo-") }?.forEach { it.deleteRecursively() }
    }

    fun create(context: Context, backend: DemoBackend = DemoBackend.create(), guard: DemoNetworkGuard = DemoNetworkGuard()): AppEnvironment {
        val http = DemoHttp.client(backend, guard)
        val folder = File(context.cacheDir, "demo-" + UUID.randomUUID())
        return AppEnvironment(
            http = http,
            publicHttp = { http },
            sealed = { _ -> signedInStore() },
            prefs = { _ -> Prefs(MemoryDataStore(), allowDevHosts = false) },
            socket = { _, _, _ -> DemoSocket(backend) },
            startPush = { false },
            attachmentsDir = File(folder, "attachments"),
            isDemo = true,
            acceptsLinks = false,
            notificationChannel = false,
            close = { backend.close(); folder.deleteRecursively() },
        )
    }

    /** A store that already holds the demo account and its constant token, so the app's own launch finds a signed-in person. */
    private fun signedInStore(): SealedStore {
        val store = SealedStore(MemoryDataStore(), AesGcmBox.inMemory())
        runBlocking {
            AccountKeyring(store).save(AccountKeyring.Saved(DemoSeed.account.id, listOf(DemoSeed.account)))
            TokenVault(store).slot(DemoSeed.account.tokenKey).set(Secret(DemoSeed.REFRESH_TOKEN))
        }
        return store
    }
}
