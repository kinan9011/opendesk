package de.swovo.opendesk.app

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import de.swovo.opendesk.core.net.PublicOnlyDns
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.push.FirebaseBootstrap
import de.swovo.opendesk.core.realtime.PhoenixSocket
import de.swovo.opendesk.core.realtime.RealtimeSocket
import de.swovo.opendesk.core.realtime.SocketEndpoint
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.storage.Prefs
import de.swovo.opendesk.core.storage.SealedStore
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient
import java.io.File

/**
 * The real-world things a container stands on: the transport, the sealed store and preferences, the realtime sockets,
 * Firebase and the folder files are cached in. The real app's values are [real]; the demo (`demo/DemoEnvironment`) has
 * its own, in memory, with no way to the network, the Keystore, the app's data files or Firebase. A container reads
 * all of them from here and builds none itself (`RealEnvironmentTest`), so what runs in a container is decided once,
 * at its construction, and can never be switched afterwards.
 */
class AppEnvironment(
    val http: OkHttpClient,
    /** The client for what a message's content asks the app to fetch (images, links): the instance's own host is exempt from the private-address rule. */
    val publicHttp: (exempt: () -> Set<String>) -> OkHttpClient,
    val sealed: (CoroutineScope) -> SealedStore,
    val prefs: (CoroutineScope) -> Prefs,
    val socket: (http: OkHttpClient, scope: CoroutineScope, endpoint: suspend () -> SocketEndpoint) -> RealtimeSocket,
    /** Starts Firebase for push; false (and nothing started) when push is off. */
    val startPush: () -> Boolean,
    val attachmentsDir: File,
    /** Shows the marker and filters the sections; never chooses a data path. */
    val isDemo: Boolean = false,
    /** Whether a link, a push or a browser return is acted on (the demo ignores every one). */
    val acceptsLinks: Boolean = true,
    /** Whether the notification channel is made (the demo posts no notification). */
    val notificationChannel: Boolean = true,
    /** Runs once when the container is closed: the demo's backend and cache folder end here. */
    val close: () -> Unit = {},
) {
    companion object {
        fun real(context: Context): AppEnvironment {
            val http = apiHttpClient()
            return AppEnvironment(
                http = http,
                publicHttp = { exempt -> http.newBuilder().dns(PublicOnlyDns(exempt = exempt)).build() },
                sealed = { scope ->
                    SealedStore(
                        PreferenceDataStoreFactory.create(scope = scope, produceFile = { context.preferencesDataStoreFile("vault") }),
                        AesGcmBox.keystore(),
                    )
                },
                prefs = { scope -> Prefs(PreferenceDataStoreFactory.create(scope = scope, produceFile = { context.preferencesDataStoreFile("prefs") })) },
                socket = { h, scope, endpoint -> PhoenixSocket(h, scope, endpoint) },
                startPush = { FirebaseBootstrap.init(context) },
                attachmentsDir = File(context.cacheDir, "attachments"),
            )
        }
    }
}
