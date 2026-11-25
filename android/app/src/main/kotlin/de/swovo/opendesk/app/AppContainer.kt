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
import de.swovo.opendesk.core.push.PushActionHandler
import de.swovo.opendesk.core.push.PushManager
import de.swovo.opendesk.core.push.PushNotifications
import de.swovo.opendesk.core.push.PushPayload
import de.swovo.opendesk.core.realtime.PhoenixSocket
import de.swovo.opendesk.core.realtime.RealtimeService
import de.swovo.opendesk.core.storage.Prefs
import de.swovo.opendesk.core.files.AttachmentFiles
import de.swovo.opendesk.core.files.AttachmentUploader
import de.swovo.opendesk.core.files.ContentResolverSource
import de.swovo.opendesk.core.stores.AccountWipes
import de.swovo.opendesk.core.stores.ChatAlertsStore
import de.swovo.opendesk.core.stores.NewTicketStore
import de.swovo.opendesk.core.stores.SearchStore
import de.swovo.opendesk.core.stores.DraftStore
import de.swovo.opendesk.core.stores.TicketComposer
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.stores.InboxStore
import de.swovo.opendesk.core.stores.TicketStore
import de.swovo.opendesk.ui.ticket.email.RemoteImageGate
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import de.swovo.opendesk.core.stores.ListMemory
import de.swovo.opendesk.core.stores.NotificationsStore
import de.swovo.opendesk.core.stores.WorkspaceLookupStore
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
    /** For fetches a message's content asks for (images, attachment links, their redirects): names that resolve to a private address fail; the instance's own host is exempt. */
    val publicHttp = http.newBuilder().dns(de.swovo.opendesk.core.net.PublicOnlyDns(exempt = { setOf(session.api.instance.apiUrl.host.lowercase()) })).build()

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
    val pushActions = PushActionHandler(session)
    val oauth = OAuthSignIn()

    /** Realtime runs one task at a time, so its state needs no locks. */
    private val realtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    val realtime = RealtimeService(realtimeScope, { endpoint -> PhoenixSocket(http, realtimeScope, endpoint) })
    val notifications = NotificationsStore(scope)
    val ticketCounts = TicketCountsStore(scope)
    val lookups = WorkspaceLookupStore(scope)
    /** Which messages the reader asked remote images for: memory only, forgotten when the ticket closes. */
    val imageGate = RemoteImageGate()
    val attachments = AttachmentFiles(java.io.File(context.cacheDir, "attachments"), publicHttp) { session.api.instance.apiUrl }

    val search = SearchStore(scope)
    val newTicket = NewTicketStore(scope, { client -> AttachmentUploader(client, ContentResolverSource(context.contentResolver)) })
    val chatAlerts = ChatAlertsStore(scope, sink = { reminder, quiet -> if (!quiet) ChatAlertSound.play(reminder) }, visibleTicket = { ticket.value?.ticketId })

    /** Unsent replies and notes, sealed per account, ticket and kind; wiped with the account. */
    val drafts = DraftStore(sealed)
    private val resolver2 = context.contentResolver
    private val composers = java.util.concurrent.ConcurrentHashMap<String, TicketComposer>()

    /** The reply bar's state for a ticket: kept here, so rotating or folding the phone loses nothing. */
    fun composerFor(id: String, store: TicketStore): TicketComposer = composers.getOrPut(id) {
        TicketComposer(
            id, drafts, { session.state.value.activeAccount }, store, AttachmentUploader(session.api, ContentResolverSource(resolver2)), scope, ::meRef, onTyping = { realtime.noteTyping() },
            known = { acc -> session.state.value.accounts.any { it.id == acc.id } },
        )
    }

    /** Keys the list or the ticket pane did not take themselves: the open ticket's bar and dialogs, or a change to the row under the cursor. */
    val ticketKeys = TicketKeyRouter(
        openTicketId = { ticket.value?.ticketId }, composerKeys = { composerKeys }, controller = { ticketActions },
        rowFor = { id -> inbox.state.value.tickets.firstOrNull { it.id == id } },
        patchRow = { row, change -> scope.launch { runCatching { inbox.patch(row, change, lookups.state.value.members, meRef()) } } },
        meId = { meRef()?.id }, openTicket = { ticketRequest.value = it },
    )

    /** The keyboard's reply keys, handled by the ticket on screen. */
    @Volatile var composerKeys: ((de.swovo.opendesk.ui.shortcuts.ShortcutAction) -> Boolean)? = null

    private val mutableTicket = MutableStateFlow<TicketStore?>(null)
    /** The ticket on screen, if any: one at a time, in memory only. */
    val ticket: StateFlow<TicketStore?> = mutableTicket.asStateFlow()

    /** The controller of the ticket on screen, so the keyboard's ticket actions reach its dialogs. */
    @Volatile var ticketActions: de.swovo.opendesk.ui.ticket.TicketActionsController? = null

    fun meRef(): UserRef? = session.state.value.user?.let { UserRef(it.id, it.name, it.email, it.avatarUrl) }

    fun openTicket(id: String): TicketStore {
        mutableTicket.value?.takeIf { it.ticketId == id }?.let { return it }
        return TicketStore(id, session.api, scope, ::meRef, clearLive = { t, m -> realtime.clearLive(t, m) }, onGone = { gone -> inbox.remove(gone) }).also { mutableTicket.value = it }
    }

    fun closeTicket(id: String) {
        composers.remove(id)?.flush()
        imageGate.clear()
        if (mutableTicket.value?.ticketId != id) return
        mutableTicket.value = null
        realtime.setActiveTicket(null, null)
    }
    val inbox = InboxStore(scope, memory = object : ListMemory {
        override suspend fun scope(owner: String) = prefs.lastScope(owner)
        override suspend fun setScope(owner: String, key: String) = prefs.setLastScope(owner, key)
        override suspend fun sort(list: String) = prefs.listSort(list)
        override suspend fun setSort(list: String, saved: String) = prefs.setListSort(list, saved)
    })

    private val firebaseStarted = FirebaseBootstrap.init(context)
    val push = PushManager(session, FirebaseTokenSource(), http, appInfo, configured = firebaseStarted, permitted = { PushNotifications.permitted(context) })

    init {
        AccountWipes.install(session, drafts, attachments, scope)
        PushNotifications.ensureChannel(context)
        session.onBeforeRevoke = push::beforeRevoke
        session.onReady = { membership ->
            val state = session.state.value
            val user = state.user
            if (user != null) {
                realtime.start(session.api, membership.id, user.id)
                notifications.start(session.api, membership.id, state.memberships)
                ticketCounts.start(session.api)
                lookups.start(session.api)
                inbox.start(session.api, user.id, membership.id)
                search.start(session.api)
                scope.launch { chatAlerts.start(session.api, quiet = prefs.chatAlertsQuiet()) }
                scope.launch { push.sessionReady() }
            }
        }
        session.onLeave = {
            // What is typed is saved under its own account before the composers are dropped (an account that ended is skipped by the composer).
            kotlinx.coroutines.runBlocking(Dispatchers.IO) { kotlinx.coroutines.withTimeoutOrNull(2_000) { composers.values.forEach { it.flushForLeave() } } }
            composers.values.forEach { it.cancel() }
            realtime.stop()
            notifications.stop()
            ticketCounts.stop()
            lookups.stop()
            inbox.stop()
            search.stop()
            chatAlerts.stop()
            newTicket.stop()
            mutableTicket.value = null
            imageGate.clear()
            composers.clear()
        }
        scope.launch { lookups.state.collect { inbox.setMyTeams(it.myTeamIds(session.state.value.user?.id)) } }
        realtime.onNotification = notifications::received
        realtime.onMembershipChanged = { scope.launch { session.membershipChanged() } }
        scope.launch {
            realtime.updates.collect { update ->
                notifications.handle(update)
                ticketCounts.handle(update)
                lookups.handle(update)
                inbox.handle(update)
                chatAlerts.handle(update)
                mutableTicket.value?.handle(update)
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

    /** The link to open once an account is open: the activity consumes it once the account it names is the open one. */
    val pendingLink = MutableStateFlow<DeepLink.Target?>(null)

    /** The ticket the inbox should show, from a link, a push or a notification; the inbox clears it when the ticket closes. */
    val ticketRequest = MutableStateFlow<String?>(null)

    /** No screen is in front: chat alerts keep to the system's own notifications. */
    fun onBackground() { chatAlerts.active = false }

    /** The app came back to the foreground: sockets die while suspended, and pushes may have changed the badge. */
    fun onForeground() {
        chatAlerts.active = true
        realtime.resume()
        notifications.foregrounded()
    }

    /** A sign-in for the open (or last used) server; [adding] is one over a signed-in app. */
    fun signInFlow(adding: Boolean): SignInFlow {
        val state = session.state.value
        return SignInFlow(session, resolver, oauth, state.instance, state.authConfig, adding)
    }
}
