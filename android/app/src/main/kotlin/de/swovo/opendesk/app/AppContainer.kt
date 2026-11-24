package de.swovo.opendesk.app

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import de.swovo.opendesk.BuildConfig
import de.swovo.opendesk.core.instance.InstanceResolver
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.AccountKeyring
import de.swovo.opendesk.core.session.OAuthSignIn
import de.swovo.opendesk.core.session.SessionStore
import de.swovo.opendesk.core.session.SignInFlow
import de.swovo.opendesk.core.push.FirebaseBootstrap
import de.swovo.opendesk.core.push.FirebaseTokenSource
import de.swovo.opendesk.core.push.PushManager
import de.swovo.opendesk.core.push.PushNotifications
import de.swovo.opendesk.core.push.PushPayload
import de.swovo.opendesk.core.realtime.PhoenixSocket
import de.swovo.opendesk.core.realtime.RealtimeService
import de.swovo.opendesk.core.storage.Prefs
import de.swovo.opendesk.core.stores.NotificationsStore
import de.swovo.opendesk.core.stores.TicketCountsStore
import de.swovo.opendesk.core.stores.AccountStore
import de.swovo.opendesk.core.storage.SealedStore
import de.swovo.opendesk.core.storage.TokenVault
import de.swovo.opendesk.core.support.AppInfo
import de.swovo.opendesk.core.support.DeepLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** The app's objects, wired by hand and owned by the [android.app.Application]. */
class AppContainer(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val appInfo = AppInfo(BuildConfig.VERSION_NAME, Build.MODEL ?: "Android")
    val http = apiHttpClient()

    private val sealed = SealedStore(
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { context.preferencesDataStoreFile("vault") }),
        AesGcmBox.keystore(),
    )
    val prefs = Prefs(PreferenceDataStoreFactory.create(scope = scope, produceFile = { context.preferencesDataStoreFile("prefs") }))
    val resolver = InstanceResolver(http, appInfo)

    val session = SessionStore(
        keyring = AccountKeyring(sealed),
        vault = TokenVault(sealed),
        prefs = prefs,
        factory = { instance, slot, onSignedOut -> ApiClient(instance, http, slot, appInfo, scope, onSignedOut = onSignedOut) },
        resolver = resolver,
        scope = scope,
    )

    val accounts = AccountStore(session)
    val oauth = OAuthSignIn()

    /** Realtime runs one task at a time, so its state needs no locks. */
    private val realtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    val realtime = RealtimeService(realtimeScope, { endpoint -> PhoenixSocket(http, realtimeScope, endpoint) })
    val notifications = NotificationsStore(scope)
    val ticketCounts = TicketCountsStore(scope)

    private val firebaseStarted = FirebaseBootstrap.init(context)
    val push = PushManager(session, FirebaseTokenSource(), http, appInfo, configured = firebaseStarted, permitted = { PushNotifications.permitted(context) })

    init {
        PushNotifications.ensureChannel(context)
        session.onBeforeRevoke = push::beforeRevoke
        session.onReady = { membership ->
            val state = session.state.value
            val user = state.user
            if (user != null) {
                realtime.start(session.api, membership.id, user.id)
                notifications.start(session.api, membership.id, state.memberships)
                ticketCounts.start(session.api)
                scope.launch { push.sessionReady() }
            }
        }
        session.onLeave = {
            realtime.stop()
            notifications.stop()
            ticketCounts.stop()
        }
        realtime.onNotification = notifications::received
        realtime.onMembershipChanged = { scope.launch { session.membershipChanged() } }
        scope.launch {
            realtime.updates.collect { update ->
                notifications.handle(update)
                ticketCounts.handle(update)
            }
        }
    }

    /** A link the app was opened with: the OAuth return of a browser tab, or a link into the app. */
    fun handleLink(link: String?) {
        if (link == null) return
        if (oauth.onCallback(link)) return
        val hosts = (session.state.value.accounts.map { it.instance.appOrigin.host } + session.state.value.instance.appOrigin.host).toSet()
        DeepLink.parse(link, hosts)?.let(::open)
    }

    /** A tap on a push the system showed in the background: its data arrives as the launch intent's extras. */
    fun handlePushExtras(extras: Map<String, String?>) {
        PushPayload.fromData(extras)?.let { open(it.target) }
    }

    /** Opens a link's account first when it names one of the signed-in accounts on another server or workspace. */
    private fun open(target: DeepLink.Target) {
        val state = session.state.value
        if (target.server != null) {
            PushPayload.accountFor(target.server, target.workspaceId, state.accounts, state.activeAccountId)
                ?.takeIf { it.id != state.activeAccountId }?.let { account -> scope.launch { session.switchAccount(account.id) } }
        }
        pendingLink.value = target
    }

    /** The system prompt for notifications was answered. */
    fun onNotificationPermission() {
        scope.launch {
            prefs.setAskedForPush(true)
            push.permissionChanged()
        }
    }

    /** The link to open once an account is open; the screens that consume it arrive with them. */
    val pendingLink = MutableStateFlow<DeepLink.Target?>(null)

    /** The app came back to the foreground: sockets die while suspended, and pushes may have changed the badge. */
    fun onForeground() {
        realtime.resume()
        notifications.foregrounded()
    }

    /** A sign-in for the open (or last used) server; [adding] is one over a signed-in app. */
    fun signInFlow(adding: Boolean): SignInFlow {
        val state = session.state.value
        return SignInFlow(session, resolver, oauth, state.instance, state.authConfig, adding)
    }
}
