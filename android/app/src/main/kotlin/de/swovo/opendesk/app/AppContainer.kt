package de.swovo.opendesk.app

import android.content.Context
import android.os.Build
import de.swovo.opendesk.BuildConfig
import de.swovo.opendesk.core.instance.InstanceResolver
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.session.AccountKeyring
import de.swovo.opendesk.core.session.OAuthSignIn
import de.swovo.opendesk.core.session.SessionStore
import de.swovo.opendesk.core.session.SignInFlow
import de.swovo.opendesk.core.push.FirebaseTokenSource
import de.swovo.opendesk.core.push.PushActionHandler
import de.swovo.opendesk.core.push.PushManager
import de.swovo.opendesk.core.push.PushNotifications
import de.swovo.opendesk.core.push.PushPayload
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The app's objects, wired by hand and owned by the [android.app.Application]. */
class AppContainer(private val context: Context, val env: AppEnvironment = AppEnvironment.real(context)) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val appInfo = AppInfo(BuildConfig.VERSION_NAME, Build.MODEL ?: "Android")
    val http = env.http
    /** For fetches a message's content asks for (images, attachment links, their redirects): names that resolve to a private address fail; the instance's own host is exempt. */
    val publicHttp = env.publicHttp { setOf(session.api.instance.apiUrl.host.lowercase()) }

    private val sealed = env.sealed(scope)
    val prefs = env.prefs(scope)
    val resolver = InstanceResolver(http, appInfo)

    val session = SessionStore(
        keyring = AccountKeyring(sealed),
        vault = TokenVault(sealed),
        prefs = prefs,
        factory = { instance, slot, onSignedOut -> ApiClient(instance, http, slot, appInfo, scope, onSignedOut = onSignedOut) },
        resolver = resolver,
        scope = scope,
    )

    val accounts = AccountStore(session, scope)

    /** The theme this phone uses (`system`, `light`, `dark`); read once at start, changed by the appearance page. */
    val themeMode = MutableStateFlow("system")
    fun setThemeMode(mode: String) {
        if (mode !in Prefs.THEME_MODES) return
        themeMode.value = mode
        scope.launch { prefs.setThemeMode(mode) }
    }
    val pushActions = PushActionHandler(session)
    val oauth = OAuthSignIn()

    /** Realtime runs one task at a time, so its state needs no locks. */
    private val realtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    val realtime = RealtimeService(realtimeScope, { endpoint -> env.socket(http, realtimeScope, endpoint) })
    val notifications = NotificationsStore(scope)
    val ticketCounts = TicketCountsStore(scope)
    val lookups = WorkspaceLookupStore(scope)
    /** Which messages the reader asked remote images for: memory only, forgotten when the ticket closes. */
    val imageGate = RemoteImageGate()
    val attachments = AttachmentFiles(env.attachmentsDir, publicHttp) { session.api.instance.apiUrl }

    /** Whether the workspace has AI and Collab, as the API says. */
    val features = de.swovo.opendesk.core.stores.FeaturesStore(scope)

    // Contacts and companies: bound to the open workspace (a switch of workspace starts them over); unsent edits are memory only.
    val directory = de.swovo.opendesk.core.stores.DirectoryHub(scope)
    val contacts get() = directory.contacts
    val companies get() = directory.companies
    val contactLabels get() = directory.contactLabels
    val companyLabels get() = directory.companyLabels
    val directoryEdits get() = directory.edits

    fun ensureDirectory() {
        val state = session.state.value
        val workspace = state.workspace?.id ?: return
        directory.ensure(session.api, state.activeAccountId.orEmpty(), workspace)
    }

    /** The open contact's store, kept here so rotating the phone loses nothing; a gone contact also leaves the list. */
    fun contactDetail(id: String) = directory.contactDetail(session.api, id)
    fun companyDetail(id: String) = directory.companyDetail(session.api, id)
    fun closeDirectoryDetail(id: String) = directory.close(id)

    /** What a link, a push or a notification asked the knowledge screens to show: stamped with a workspace, consumed once by the screen, kept across the restart that follows a switch of workspace. */
    val knowledgeRequest = MutableStateFlow<de.swovo.opendesk.core.support.KnowledgeRequest?>(null)

    /** The contact or company a link, a push or a ticket asked to see (`contact:<id>` or `company:<id>`); the directory clears it once it shows it. */
    val directoryRequest = MutableStateFlow<String?>(null)

    // Collab mail: memory only; the unsent comment of a conversation is the one thing kept, sealed, in the draft store.
    val mail = de.swovo.opendesk.core.stores.MailStore(scope).also { store -> store.onStatus = { if (!it.enabled) features.collabRefused() } }
    private val mailThreads = java.util.concurrent.ConcurrentHashMap<String, de.swovo.opendesk.core.stores.MailThreadStore>()
    /** The conversation a link, a push or a notification asked to open; the mail section clears it once it shows it. */
    val mailRequest = MutableStateFlow<String?>(null)
    /** The box, account or folder a link or a Space row asked for; it survives the restart that follows a switch of workspace. */
    @Volatile var pendingMailScope: de.swovo.opendesk.core.stores.MailScope? = null

    fun mailThread(id: String): de.swovo.opendesk.core.stores.MailThreadStore = mailThreads.getOrPut(id) {
        de.swovo.opendesk.core.stores.MailThreadStore(
            id, session.api, mail, scope, drafts, { session.state.value.activeAccount }, { acc -> session.state.value.accounts.any { it.id == acc.id } },
            workspaceId = session.state.value.workspace?.id,
        )
    }
    private val mutableMailCompose = MutableStateFlow<de.swovo.opendesk.core.stores.MailComposeStore?>(null)
    /** The message being written, if any: one at a time, in memory (its text is also kept sealed, under the account it belongs to). */
    val mailCompose: StateFlow<de.swovo.opendesk.core.stores.MailComposeStore?> = mutableMailCompose.asStateFlow()

    fun openMailCompose(mode: de.swovo.opendesk.core.stores.MailComposeMode, threadId: String?, original: de.swovo.opendesk.core.model.MailMessage?, senders: List<de.swovo.opendesk.core.stores.MailSender>, draft: de.swovo.opendesk.core.model.MailMessage? = null) {
        mutableMailCompose.value?.let { old -> scope.launch { old.close() } }
        val sendersNow = senders.ifEmpty { de.swovo.opendesk.core.stores.mailSenders(mail.state.value.accounts) }
        val store = de.swovo.opendesk.core.stores.MailComposeStore(
            mode, threadId, original, sendersNow, mail.state.value.ownEmails, api = session.api, owner = session.state.value.activeAccount, account = { session.state.value.activeAccount },
            known = { acc -> session.state.value.accounts.any { it.id == acc.id } }, drafts = drafts, scope = scope, uploader = AttachmentUploader(session.api, ContentResolverSource(resolver2)),
            onSent = { mail.reload() },
        )
        mutableMailCompose.value = store
        scope.launch { if (draft != null) store.continueDraft(draft) else store.restoreLocal() }
    }

    fun closeMailCompose(discard: Boolean = false) {
        val store = mutableMailCompose.value ?: return
        mutableMailCompose.value = null
        scope.launch { if (discard) runCatching { store.discard() } else store.close() }
    }

    /** What belongs to the workspace just left: open conversations and the message being written (its text is kept sealed first). */
    private fun dropWorkspaceScopedMail() {
        mutableMailCompose.value?.let { c -> scope.launch { c.flushForLeave() }; c.cancel() }
        mutableMailCompose.value = null
        mailThreads.values.forEach { t -> scope.launch { t.flushForLeave() }; t.cancel() }
        mailThreads.clear(); mailRequest.value = null; imageGate.clear()
    }

    fun closeMailThread(id: String) { mailThreads.remove(id)?.let { scope.launch { it.flushForLeave() } } }

    // Ollie: the stores of the open account and workspace, kept so the conversation survives closing the panel.
    val assistant = de.swovo.opendesk.core.stores.AssistantHolder(scope)
    val ollieOpen = MutableStateFlow(false)
    val currentSection = MutableStateFlow(de.swovo.opendesk.ui.shell.Section.Inbox)
    fun assistantSuite() = assistant.suite(session.api, session.state.value.workspace?.id, session.state.value.user?.id)

    // Spaces and Everywhere: the Space list is the person's (account level); the overview socket runs only while a screen shows other workspaces.
    val spaces = de.swovo.opendesk.core.stores.SpacesStore(scope, object : de.swovo.opendesk.core.stores.ActiveSpaceMemory {
        override suspend fun get(owner: String) = prefs.activeSpace(owner)
        override suspend fun set(owner: String, id: String?) = prefs.setActiveSpace(owner, id)
    })
    val overview = de.swovo.opendesk.core.stores.OverviewStore(scope, { endpoint -> env.socket(http, scope, endpoint) }, { api, token -> realtime.socketUrl(api.instance, token) })
    val everywhere = de.swovo.opendesk.core.stores.EverywhereStore(scope)

    /** Opens a link in another of the person's workspaces: that workspace is selected first, and the link waits until it is the open one. */
    fun openIn(workspaceId: String, link: DeepLink) {
        val state = session.state.value
        val membership = state.memberships.firstOrNull { it.id == workspaceId } ?: return
        if (membership.id == state.workspace?.id) { pendingLink.value = DeepLink.Target(link, null, null); return }
        scope.launch {
            session.select(membership)
            // The link opens only if that workspace really is the open one now.
            if (session.state.value.workspace?.id == membership.id) pendingLink.value = DeepLink.Target(link, null, null)
        }
    }

    val search = SearchStore(scope)
    val newTicket = NewTicketStore(scope, { client -> AttachmentUploader(client, ContentResolverSource(context.contentResolver)) })
    val chatAlerts = ChatAlertsStore(scope, sink = { reminder, quiet -> if (!quiet) ChatAlertSound.play(reminder) }, visibleTicket = { ticket.value?.ticketId })

    /** Unsent replies and notes, sealed per account, ticket and kind; wiped with the account. */
    val drafts = DraftStore(sealed)
    private val resolver2 = context.contentResolver

    /** The knowledge base, the changelog, the wiki and Pages, and reports of the open account and workspace; started by the screens ([ensureKnowledge]) and forgotten with the workspace. */
    val knowledge = de.swovo.opendesk.core.stores.KnowledgeHub(scope, drafts, { session.state.value.activeAccount }, { session.state.value.workspace?.id })

    /** Which stored documents (articles, entries, pages) the reader asked remote images for: one document at a time, memory only, forgotten with the workspace. */
    val docGate = RemoteImageGate()

    fun ensureKnowledge(): Boolean {
        val state = session.state.value
        val membership = state.workspace ?: return false
        val account = state.activeAccount ?: return false
        return knowledge.ensure(session.api, account, membership.id, state.memberships.map { it.id }.toSet(), membership.workspace.pagesOn) { lookups.state.value.teams.map { it.id }.toSet() }
    }

    /** Secrets the server shows once (keys, signing secrets, recovery codes): memory only, shown by the overlay at the root, wiped when the app goes to the background or the account or workspace ends. */
    val secrets = de.swovo.opendesk.core.settings.SecretPresenter(
        scope, de.swovo.opendesk.core.settings.AndroidSecretClipboard(context.applicationContext),
        open = { session.state.value.let { s -> s.activeAccountId?.let { de.swovo.opendesk.core.settings.SecretPresenter.Owner(it, s.workspace?.id) } } },
    )

    /** What the settings pages hold for the open account, workspace and role; started by the screen ([ensureSettings]), forgotten with the key. */
    val settings = de.swovo.opendesk.core.settings.SettingsHub({ session.state.value.activeAccount }, { session.state.value.workspace?.id }, { session.state.value.role })
    val stepUp = de.swovo.opendesk.core.settings.StepUp(accounts)

    /** A link or notification asked for a settings page: stamped with the workspace, consumed once, kept across the restart a switch of workspace causes. */
    val settingsRequest = MutableStateFlow<de.swovo.opendesk.core.settings.SettingsRequest?>(null)

    fun ensureSettings(): Boolean {
        val state = session.state.value
        val membership = state.workspace ?: return false
        val account = state.activeAccount ?: return false
        return settings.ensure(session.api, account, membership.id, state.memberships.map { it.id }.toSet(), state.role)
    }
    private val composers = java.util.concurrent.ConcurrentHashMap<String, TicketComposer>()

    /** Replies waiting out the undo hold, outside the reply bar and the open ticket so leaving the ticket changes nothing (contracts/api.md `undo_send_seconds`). */
    /** The last held reply that could not be sent: its words are still the ticket's draft. Shown with the countdowns until dismissed. */
    val heldFailed = MutableStateFlow<de.swovo.opendesk.core.stores.HeldSend?>(null)
    val hold: de.swovo.opendesk.core.stores.SendHold = de.swovo.opendesk.core.stores.SendHold(
        scope, nowMs = { System.currentTimeMillis() },
        deliver = { h -> deliverHeld(h) },
        onUndone = { h ->
            val open = composers[h.ticketId]
            if (open != null) open.takeBack(h.restore) else ticketRequest.value = h.ticketId
        },
        onFailed = { h -> heldFailed.value = h },
    )

    private suspend fun deliverHeld(h: de.swovo.opendesk.core.stores.HeldSend): Boolean {
        val state = session.state.value
        val here = h.origin.accountId == state.activeAccountId && h.origin.workspaceId == state.workspace?.id
        val open = mutableTicket.value?.takeIf { it.ticketId == h.ticketId && here }
        val store = open ?: TicketStore(
            h.ticketId, h.api ?: session.api, scope, { h.author },
            workspace = h.origin.workspaceId?.let { de.swovo.opendesk.core.net.WorkspaceScope.Id(it) } ?: de.swovo.opendesk.core.net.WorkspaceScope.Current,
        )
        val sent = store.send(h.message, h.author) != null
        if (sent) state.accounts.firstOrNull { it.id == h.origin.accountId }?.let { drafts.clearIfSent(it, h.ticketId, de.swovo.opendesk.core.stores.DraftKind.Reply, h.restore.text) }
        return sent
    }

    /** The reply bar's state for a ticket: kept here, so rotating or folding the phone loses nothing. */
    fun composerFor(id: String, store: TicketStore): TicketComposer = composers.getOrPut(id) {
        TicketComposer(
            id, drafts, { session.state.value.activeAccount }, store, AttachmentUploader(session.api, ContentResolverSource(resolver2)), scope, ::meRef, onTyping = { realtime.noteTyping() },
            known = { acc -> session.state.value.accounts.any { it.id == acc.id } },
            holding = de.swovo.opendesk.core.stores.HoldConfig(
                hold,
                seconds = { de.swovo.opendesk.core.support.UndoSend.seconds(session.state.value.workspace?.workspace?.settings, store.state.value.ticket?.channel) },
                origin = { de.swovo.opendesk.core.stores.HeldOrigin(session.state.value.activeAccountId, session.state.value.workspace?.id) },
                api = { session.api },
                label = { store.state.value.ticket?.let { t -> "#" + t.number } ?: "" },
            ),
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
        mutableTicket.value?.takeIf { it.ticketId == id }?.close()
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

    private val firebaseStarted = env.startPush()
    val push = PushManager(session, FirebaseTokenSource(), http, appInfo, configured = firebaseStarted, permitted = { PushNotifications.permitted(context) })

    init {
        // A secret on screen follows the session: a membership event that takes the workspace away and the workspace picker fire neither onLeave nor onReady.
        secrets.followSession(scope, session.state)
        scope.launch { themeMode.value = prefs.themeMode() }
        AccountWipes.install(session, drafts, attachments, scope)
        if (env.notificationChannel) PushNotifications.ensureChannel(context)
        // A reply still held when the account signs out goes first, as that account, while its session is valid; then the phone is removed from the server's list.
        session.onBeforeRevoke = { account, client ->
            hold.flush { it.origin.accountId == account.id }
            push.beforeRevoke(account, client)
        }
        session.onReady = { membership ->
            val state = session.state.value
            val user = state.user
            if (user != null) {
                realtime.start(session.api, membership.id, user.id)
                notifications.start(session.api, membership.id, state.memberships)
                ticketCounts.start(session.api)
                // A switch of workspace does not end the account: whatever belonged to the workspace left is forgotten here. A reply held there is sent there now.
                scope.launch { hold.flush { it.origin.workspaceId != membership.id } }
                directory.reset(); directoryRequest.value = null
                knowledge.dropWorkspaceScoped(); docGate.clear()
                // A knowledge screen that is up when the workspace changes starts again for the new one, whichever of the screen and this callback runs first.
                if (currentSection.value.let { it == de.swovo.opendesk.ui.shell.Section.KnowledgeBase || it == de.swovo.opendesk.ui.shell.Section.Wiki || it == de.swovo.opendesk.ui.shell.Section.Reports }) ensureKnowledge()
                dropWorkspaceScopedMail()
                // The settings of the workspace left are forgotten and a secret on screen is dropped; a settings screen that is up starts again for the new one.
                settings.reset(); secrets.wipe()
                // A sign-in prompt raised in the workspace left never retries its action in the new one.
                accounts.dropStalePrompt()
                // The keys the person chose apply from the start, not only once the shortcuts page was opened.
                scope.launch { runCatching { de.swovo.opendesk.ui.shortcuts.ShortcutPrefs.overrides = de.swovo.opendesk.core.stores.settings.ShortcutsStore.parse(session.api.get("v1/me/shortcuts", emptyMap(), de.swovo.opendesk.core.net.WorkspaceScope.None)) } }
                if (currentSection.value == de.swovo.opendesk.ui.shell.Section.Settings) ensureSettings()
                assistant.clear()
                features.start(session.api)
                state.activeAccount?.let { spaces.start(session.api, it.id) }
                overview.start(session.api, user.id, membership.id, state.memberships.map { it.id }.toSet())
                everywhere.start(session.api, state.memberships.map { it.id }.toSet())
                mail.start(session.api, membership.id, user.id, pendingMailScope.also { pendingMailScope = null })
                lookups.start(session.api)
                inbox.start(session.api, user.id, membership.id)
                search.start(session.api)
                scope.launch { chatAlerts.start(session.api, quiet = prefs.chatAlertsQuiet()) }
                scope.launch { push.sessionReady() }
            }
        }
        session.onLeave = {
            // What is typed is saved under its own account before the stores are dropped: one flush for all of them, at most 2 s in all.
            de.swovo.opendesk.core.support.LeaveFlush.run(2_000, composers.values.map { c -> suspend { c.flushForLeave() } } + listOf<suspend () -> Unit>({ hold.flush { true } }) + mailThreads.values.map { t -> suspend { t.flushForLeave() } } + listOfNotNull(mutableMailCompose.value?.let { c -> suspend { c.flushForLeave() } }) + knowledge.flushJobs() + settings.flushJobs())
            secrets.wipe(); settings.reset(); settingsRequest.value = null; de.swovo.opendesk.ui.shortcuts.ShortcutPrefs.overrides = emptyMap()
            assistant.clear(); ollieOpen.value = false
            spaces.stop(); overview.stop(); everywhere.stop()
            mutableMailCompose.value?.cancel(); mutableMailCompose.value = null
            mailThreads.values.forEach { it.cancel() }; mailThreads.clear(); mail.stop(); mailRequest.value = null
            composers.values.forEach { it.cancel() }
            realtime.stop()
            notifications.stop()
            ticketCounts.stop()
            features.stop()
            directory.reset(); directoryRequest.value = null
            knowledge.reset(); docGate.clear(); knowledgeRequest.value = null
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
                features.handle(update)
                if (update is de.swovo.opendesk.core.realtime.RealtimeUpdate.Event && de.swovo.opendesk.core.stores.OverviewStore.counts(update.envelope.type)) overview.markFocus()
                mail.handle(update); mailThreads.values.forEach { it.handle(update) }
                directory.handle(update)
                knowledge.handle(update)
                settings.handle(update)
                mutableTicket.value?.handle(update)
            }
        }
    }

    /** A link the app was opened with: the OAuth return of a browser tab, or a link into the app. */
    fun handleLink(link: String?) {
        if (link == null || !env.acceptsLinks) return
        if (oauth.onCallback(link)) return
        val hosts = (session.state.value.accounts.map { it.instance.appOrigin.host } + session.state.value.instance.appOrigin.host).toSet()
        DeepLink.parse(link, hosts)?.let(::open)
    }

    /** A tap on a push the system showed in the background: its data arrives as the launch intent's extras. */
    fun handlePushExtras(extras: Map<String, String?>) {
        if (!env.acceptsLinks) return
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
    fun onBackground() { chatAlerts.active = false; secrets.background() }

    /** The app came back to the foreground: sockets die while suspended, and pushes may have changed the badge. */
    fun onForeground() {
        chatAlerts.active = true
        secrets.foreground()
        realtime.resume()
        notifications.foregrounded()
    }

    /** Ends this container: what it started stops and its environment lets go (the demo's world and cache folder go here). The real container lives as long as the process and is never closed. */
    fun close() {
        session.onLeave?.invoke()
        scope.cancel()
        realtimeScope.cancel()
        env.close()
    }

    /** A sign-in for the open (or last used) server; [adding] is one over a signed-in app. */
    fun signInFlow(adding: Boolean): SignInFlow {
        val state = session.state.value
        return SignInFlow(session, resolver, oauth, state.instance, state.authConfig, adding)
    }
}
