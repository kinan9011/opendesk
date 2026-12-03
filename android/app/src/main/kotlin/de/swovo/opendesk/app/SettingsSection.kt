package de.swovo.opendesk.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import de.swovo.opendesk.core.session.Passkeys
import de.swovo.opendesk.core.settings.PersonalPage
import de.swovo.opendesk.core.settings.SettingsCatalog
import de.swovo.opendesk.core.settings.SettingsContext
import de.swovo.opendesk.ui.account.ReauthHost
import de.swovo.opendesk.ui.auth.HumanCheck
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.settings.SettingsHost
import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.core.model.NotificationTypeNames
import de.swovo.opendesk.core.settings.WebTarget
import de.swovo.opendesk.ui.settings.AboutPage
import de.swovo.opendesk.ui.settings.BrandWidgetActions
import de.swovo.opendesk.ui.settings.BrandsPage
import de.swovo.opendesk.ui.settings.MailboxActions
import de.swovo.opendesk.ui.settings.PhoneActions
import de.swovo.opendesk.ui.settings.AgentOverviewPage
import de.swovo.opendesk.ui.settings.OverviewActions
import de.swovo.opendesk.ui.settings.CategoriesPage
import de.swovo.opendesk.ui.settings.CategoryActions
import de.swovo.opendesk.ui.settings.MailAccountActions
import de.swovo.opendesk.ui.settings.MailAccountsPage
import de.swovo.opendesk.ui.settings.PeerActions
import de.swovo.opendesk.ui.settings.PeerPage
import de.swovo.opendesk.ui.settings.PhonePage
import de.swovo.opendesk.ui.settings.RoutingRulesPage
import de.swovo.opendesk.ui.settings.BehaviourPage
import de.swovo.opendesk.ui.settings.BotActions
import de.swovo.opendesk.ui.settings.ListActions
import de.swovo.opendesk.ui.settings.BotsPage
import de.swovo.opendesk.ui.settings.KnowledgeActions
import de.swovo.opendesk.ui.settings.KnowledgePage
import de.swovo.opendesk.ui.settings.PlayActions
import de.swovo.opendesk.ui.settings.AgentTestsPage
import de.swovo.opendesk.ui.settings.PlaygroundPage
import de.swovo.opendesk.ui.settings.TestActions
import de.swovo.opendesk.ui.settings.ProceduresPage
import de.swovo.opendesk.ui.settings.ToolActions
import de.swovo.opendesk.ui.settings.ToolsPage
import de.swovo.opendesk.ui.settings.SupportChannelActions
import de.swovo.opendesk.ui.settings.SupportChannelsPage
import de.swovo.opendesk.ui.settings.MailboxesPage
import de.swovo.opendesk.ui.settings.SavedReplyActions
import de.swovo.opendesk.ui.settings.SavedRepliesPage
import de.swovo.opendesk.ui.settings.ShortcutRow
import de.swovo.opendesk.ui.settings.ShortcutsPage
import de.swovo.opendesk.ui.settings.ViewActions
import de.swovo.opendesk.ui.settings.ViewsPage
import de.swovo.opendesk.ui.settings.GeneralActions
import de.swovo.opendesk.ui.settings.AiClientsPage
import de.swovo.opendesk.ui.settings.ApiKeyActions
import de.swovo.opendesk.ui.settings.ApiKeysPage
import de.swovo.opendesk.ui.settings.AuditLogPage
import de.swovo.opendesk.ui.settings.WebhookActions
import de.swovo.opendesk.ui.settings.WebhooksPage
import de.swovo.opendesk.ui.settings.BillingPage
import de.swovo.opendesk.ui.settings.MemberActions
import de.swovo.opendesk.ui.settings.MembersPage
import de.swovo.opendesk.ui.settings.TeamActions
import de.swovo.opendesk.ui.settings.TeamsPage
import de.swovo.opendesk.ui.settings.GeneralPage
import de.swovo.opendesk.ui.settings.CustomFieldsPage
import de.swovo.opendesk.ui.settings.LabelsPage
import de.swovo.opendesk.ui.settings.SlaPage
import de.swovo.opendesk.ui.settings.WebEntryPage
import de.swovo.opendesk.ui.settings.AiPage
import de.swovo.opendesk.ui.settings.IntegrationActions
import de.swovo.opendesk.ui.settings.IntegrationsPage
import de.swovo.opendesk.ui.settings.ProviderActions
import de.swovo.opendesk.ui.settings.StarterActions
import de.swovo.opendesk.ui.settings.StarterSpaceSection
import de.swovo.opendesk.ui.settings.AssignmentPage
import de.swovo.opendesk.ui.settings.AutomationsPage
import de.swovo.opendesk.ui.settings.BusinessHoursPage
import de.swovo.opendesk.ui.settings.TriagePage
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.ui.settings.AppearancePage
import de.swovo.opendesk.ui.settings.DevicePage
import de.swovo.opendesk.ui.settings.NotificationActions
import de.swovo.opendesk.ui.settings.NotificationsPage
import de.swovo.opendesk.ui.settings.ProfileActions
import de.swovo.opendesk.ui.settings.ProfilePage
import de.swovo.opendesk.ui.settings.SecurityActions
import de.swovo.opendesk.ui.settings.SecurityPage
import kotlinx.coroutines.async
import androidx.compose.runtime.remember

/**
 * The Settings section: the menu and the page beside each other (list-detail), the person's own pages first with Account (the panel where accounts
 * are switched, added and ended) on top, then the workspace's pages as far as the role and the workspace allow. The one sign-in-again prompt lives
 * here, so any page can raise it. The selected page is its id; everything typed lives in the container's settings hub.
 */
@Composable
fun SettingsSection(
    container: AppContainer,
    humanCheck: HumanCheck,
    passkeys: Passkeys?,
    onWeb: (LinkAction) -> Unit,
    accountPage: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onSection: (de.swovo.opendesk.ui.shell.Section) -> Unit = {},
) {
    val state by container.session.state.collectAsState()
    val features by container.features.state.collectAsState()
    val request by container.settingsRequest.collectAsState()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    // The record a link named (page id, record id), until the page used it: bound to the open workspace, so a switch forgets it.
    var record by remember(state.workspace?.id) { mutableStateOf<Pair<String, String>?>(null) }
    // The hub starts for the account, workspace and role that are open; another key starts it over, empty.
    LaunchedEffect(state.activeAccountId, state.workspace?.id, state.role) { container.ensureSettings() }
    LaunchedEffect(request, state.workspace?.id) {
        val asked = request ?: return@LaunchedEffect
        if (asked.forWorkspace(state.workspace?.id)) {
            selected = asked.pageId
            record = asked.recordId?.takeIf { de.swovo.opendesk.core.support.Ids.ok(it) }?.let { asked.pageId to it }
            container.settingsRequest.value = null
        }
    }
    val ctx = SettingsContext(state.role, state.workspace?.workspace?.ticketsOn ?: true, features.ai.enabled, features.collabOn, only = if (container.env.isDemo) de.swovo.opendesk.ui.demo.DemoCatalog.ids else null)
    val context = androidx.compose.ui.platform.LocalContext.current
    // What a picture is chosen for is taken when the picker opens (account, and workspace for the logo); an answer that arrives after either changed is dropped.
    var photoFor by remember { mutableStateOf<de.swovo.opendesk.core.stores.PhotoTarget?>(null) }
    var logoFor by remember { mutableStateOf<de.swovo.opendesk.core.stores.PhotoTarget?>(null) }
    val pickPhoto = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        val target = photoFor; photoFor = null
        if (uri != null) de.swovo.opendesk.core.stores.PickedImage.deliver(
            container.scope, target, { t -> t.stillOpenAccount(container.session.state.value.activeAccountId) }, { container.profileStore() },
            { de.swovo.opendesk.core.images.AvatarImage.prepare(context.contentResolver, uri) }, { it.reportPhotoRefused() }, { store, bytes -> store.uploadAvatar(bytes) },
        )
    }
    val pickLogo = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        val target = logoFor; logoFor = null
        if (uri != null) de.swovo.opendesk.core.stores.PickedImage.deliver(
            container.scope, target, { t -> container.session.state.value.let { t.stillOpen(it.activeAccountId, it.workspace?.id) } }, { container.workspaceStore() },
            { de.swovo.opendesk.core.images.AvatarImage.prepare(context.contentResolver, uri) }, { it.reportLogoRefused() }, { store, bytes -> store.uploadLogo(bytes) },
        )
    }
    // A brand's picture is chosen for (account, workspace, brand, slot), all captured when the picker opens; an answer that comes back after any of them changed is dropped.
    var brandImageFor by remember { mutableStateOf<de.swovo.opendesk.core.stores.PhotoTarget?>(null) }
    val pickBrandImage = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        val target = brandImageFor; brandImageFor = null
        if (uri != null && target != null) {
            val brandId = target.record.substringBefore(':'); val slot = target.record.substringAfter(':')
            var outcome: de.swovo.opendesk.core.images.ImageUpload.Outcome? = null
            de.swovo.opendesk.core.stores.PickedImage.deliver(
                container.scope, target, { t -> container.session.state.value.let { t.stillOpen(it.activeAccountId, it.workspace?.id) } }, { container.brandsStore() },
                { de.swovo.opendesk.core.images.ImageUpload.prepareAsync(context.contentResolver, uri).also { outcome = it }.let { (it as? de.swovo.opendesk.core.images.ImageUpload.Outcome.Ready)?.bytes } },
                { store -> (outcome as? de.swovo.opendesk.core.images.ImageUpload.Outcome.Refused)?.let { store.images.refused(brandId, slot, it.reason) } },
                { store, bytes -> store.images.upload(brandId, slot, bytes, (outcome as de.swovo.opendesk.core.images.ImageUpload.Outcome.Ready).png) },
            )
        }
    }
    val escape = remember { de.swovo.opendesk.ui.settings.SettingsEscape() }
    de.swovo.opendesk.ui.settings.SettingsKeyScope(escape, onSection, modifier.fillMaxSize()) {
    de.swovo.opendesk.ui.components.ChromeMenuScreen(panel = selected != null) {
        androidx.compose.runtime.CompositionLocalProvider(de.swovo.opendesk.ui.auth.LocalOpenSecurity provides { selected = PersonalPage.Security.path }, de.swovo.opendesk.ui.settings.LocalOpenSettingsPage provides { page -> selected = page }, de.swovo.opendesk.ui.settings.LocalChooseBrandImage provides { brandId, slot -> brandImageFor = container.session.state.value.let { de.swovo.opendesk.core.stores.PhotoTarget(it.activeAccountId, it.workspace?.id, "$brandId:$slot") }; pickBrandImage.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
        val lookups by container.lookups.state.collectAsState()
        val myAvailability = lookups.members.firstOrNull { it.user.id == state.user?.id }?.availability
        de.swovo.opendesk.ui.account.AccountHomeProvider(
            container.session, { container.signInFlow(adding = true) }, humanCheck, passkeys, myAvailability,
            onAvailability = { a -> container.scope.launch { container.profileStore()?.setAvailability(a) } },
            version = container.appInfo.version, onOpenPage = { selected = it },
            onOpenBrowser = { url -> url.toHttpUrlOrNull()?.let { onWeb(LinkAction.Tab(it)) } },
            demo = container.env.isDemo,
        ) { homeHeader, homeFooter ->
            SettingsHost(ctx, selected, { selected = it }, escape = escape, homeHeader = homeHeader, homeFooter = homeFooter) { id, compact, close ->
                val back = if (compact) close else null
                if (id == PersonalPage.Account.path) accountPage()
                else SettingsPageContent(container, id, back, passkeys, onWeb, record?.takeIf { it.first == id }?.second, { record = null }, { photoFor = container.session.state.value.let { de.swovo.opendesk.core.stores.PhotoTarget(it.activeAccountId, null, "profile") }; pickPhoto.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { logoFor = container.session.state.value.let { de.swovo.opendesk.core.stores.PhotoTarget(it.activeAccountId, it.workspace?.id, "logo") }; pickLogo.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            }
        }
        }
        ReauthHost(container.accounts, container.session, humanCheck, passkeys)
    }
    }
}

/** Draws one page by its catalog id. A page that is not built has no menu row; reaching one by a stale id shows an empty page, never a dead control. */
@Composable
internal fun SettingsPageContent(container: AppContainer, id: String, back: (() -> Unit)?, passkeys: Passkeys?, onWeb: (LinkAction) -> Unit, recordId: String?, onRecordOpened: () -> Unit, choosePhoto: () -> Unit, chooseLogo: () -> Unit) {
    val state by container.session.state.collectAsState()
    val epoch by container.settings.epoch.collectAsState()
    // A write goes on in the container's scope: leaving the page does not cancel what was sent (the caller only waits for its answer).
    val inScope = container.writeScope()
    when (id) {
        PersonalPage.Security.path -> {
            val store = remember(epoch) { container.securityStore() } ?: return Starting()
            LaunchedEffect(store) { store.loadSessions(); store.loadPasskeys() }
            val s by store.state.collectAsState()
            val canAdd = passkeys != null && state.authConfig?.passkeys == true && state.instance.passkeysSupported
            SecurityPage(
                s, state.user?.totpEnabled == true, canAdd, state.user?.email.orEmpty(), state.memberships.filter { it.role == de.swovo.opendesk.core.model.Role.Owner }.map { it.workspace.name },
                SecurityActions(
                    changePassword = { c, n -> inScope { store.changePassword(c, n) } }, beginTotp = { inScope { store.beginTotp() } }, disableTotp = { c -> inScope { store.disableTotp(c) } },
                    addPasskey = { name -> inScope { store.addPasskey(name, state.instance.appOrigin.host) { o, h -> passkeys!!.register(o, h) } } },
                    renamePasskey = { pid, n -> inScope { store.renamePasskey(pid, n) } }, deletePasskey = { pid -> inScope { store.deletePasskey(pid) } },
                    revoke = { sid -> inScope { store.revoke(sid) } }, revokeOthers = { inScope { store.revokeOthers() } }, deleteAccount = { p, c -> inScope { store.deleteAccount(p, c) } },
                ),
                onBack = back,
            )
        }
        PersonalPage.Profile.path -> {
            val store = remember(epoch) { container.profileStore() } ?: return Starting()
            LaunchedEffect(store) { store.load() }
            val s by store.state.collectAsState()
            val lookups by container.lookups.state.collectAsState()
            val me = state.user ?: return Starting()
            val availability = lookups.members.firstOrNull { it.user.id == me.id }?.availability
            ProfilePage(
                me, s.profile, availability, s.photoBusy, s.error,
                ProfileActions(
                    saveName = { c, n -> inScope { store.saveName(c, n) } }, saveProfile = { c, n -> inScope { store.saveProfile(c, n) } }, setAvailability = { a -> inScope { store.setAvailability(a) } },
                    resendVerification = { inScope { store.resendVerification() } }, choosePhoto = choosePhoto, removePhoto = { inScope { store.removeAvatar() } },
                    editSignature = { onWeb(WebTarget.path(state.instance, "settings/profile")) },
                ),
                onBack = back,
            )
        }
        PersonalPage.Appearance.path -> {
            val mode by container.themeMode.collectAsState()
            val store = remember(epoch) { container.profileStore() } ?: return Starting()
            AppearancePage(mode, state.user?.timeFormat, container::setThemeMode, { f -> inScope { store.setTimeFormat(f) } }, onBack = back)
        }
        PersonalPage.Device.path -> {
            val devices = remember(epoch) { container.devicesStore() } ?: return Starting()
            val prefs = remember(epoch) { container.notificationPrefsStore() } ?: return Starting()
            LaunchedEffect(devices) { devices.load(); prefs.load() }
            val d by devices.state.collectAsState()
            val p by prefs.state.collectAsState()
            val push by container.push.status.collectAsState()
            val line = when (push) {
                de.swovo.opendesk.core.push.PushManager.Status.Enabled -> "Notifications are on."
                de.swovo.opendesk.core.push.PushManager.Status.NeedsPermission -> "Notifications are off for opendesk. Turn them on in the system settings."
                de.swovo.opendesk.core.push.PushManager.Status.Off -> "This server doesn't send push notifications to this phone."
                de.swovo.opendesk.core.push.PushManager.Status.Unconfigured -> "This build has no push notifications."
            }
            val types = p.prefs?.types.orEmpty().filter { it.push }.map { it.type to NotificationTypeNames.type(it.type) }
            DevicePage(line, d.devices, types, canMute = p.prefs != null, { did, t, m -> inScope { devices.setMuted(did, t, m) } }, { did -> inScope { devices.remove(did) } }, onBack = back)
        }
        PersonalPage.Notifications.path -> {
            val store = remember(epoch) { container.notificationPrefsStore() } ?: return Starting()
            LaunchedEffect(store) { store.load() }
            val s by store.state.collectAsState()
            NotificationsPage(
                s.prefs, s.error, s.notice,
                NotificationActions(
                    setChannel = { t, c, v -> inScope { store.setChannel(t, c, v) } }, setTeamNotify = { i, v -> inScope { store.setTeamNotify(i, v) } }, setCadence = { c -> inScope { store.setCadence(c) } },
                    setDigestHour = { h -> inScope { store.setDigestHour(h) } }, useDeviceTimezone = { inScope { store.setTimezone(java.util.TimeZone.getDefault().id) } },
                    pause = { d -> inScope { store.pause(d) } }, resubscribe = { inScope { store.resubscribe() } }, sendTest = { inScope { store.sendTest() } },
                ),
                onBack = back,
            )
        }
        PersonalPage.SavedReplies.path -> {
            val store = remember(epoch) { container.savedRepliesStore() } ?: return Starting()
            LaunchedEffect(store) { store.load() }
            val s by store.state.collectAsState()
            val lookups by container.lookups.state.collectAsState()
            val refused by container.settings.gate.refused.collectAsState()
            SavedRepliesPage(
                s.replies, lookups.teams.map { it.id to it.name }, remember(refused, state.role) { container.settings.gate.offers(store.capability) }, s.loaded, s.error,
                SavedReplyActions(save = { d, e -> inScope { store.save(d, e) } }, delete = { rid -> inScope { store.delete(rid) } }, keepText = store::keepText, savedText = store::savedText),
                onBack = back,
            )
        }
        PersonalPage.Views.path -> {
            val store = remember(epoch) { container.viewsStore() } ?: return Starting()
            LaunchedEffect(store) { store.load() }
            val s by store.state.collectAsState()
            val lookups by container.lookups.state.collectAsState()
            val refused by container.settings.gate.refused.collectAsState()
            ViewsPage(
                s.views, lookups.teams.map { it.id to it.name }, { v -> store.canEdit(v) }, remember(refused, state.role) { store.canShare() }, s.loaded, s.error,
                ViewActions(save = { v, e -> inScope { store.save(v, e) } }, copy = { v -> inScope { store.copy(v) } }, delete = { v -> inScope { store.delete(v) } }, move = { i, up -> inScope { store.move(i, up) } }, editFilters = { onWeb(WebTarget.path(state.instance, "settings/views")) }),
                onBack = back,
            )
        }
        PersonalPage.Shortcuts.path -> {
            val store = remember(epoch) { container.shortcutsStore() } ?: return Starting()
            LaunchedEffect(store) { store.load() }
            val s by store.state.collectAsState()
            val rows = remember(s.overrides) { de.swovo.opendesk.ui.shortcuts.Shortcuts.bindings.map { b -> ShortcutRow(b.id, shortcutLabel(b.id), b.keys, if (b.id in s.overrides) s.overrides[b.id] else b.keys, b.id in s.overrides) } }
            ShortcutsPage(rows, s.loaded, s.error, { i, k -> inScope { store.set(i, k) } }, { i -> inScope { store.reset(i) } }, { inScope { store.resetAll() } }, onBack = back)
        }
        PersonalPage.About.path -> AboutPage(container.appInfo.version, container.appInfo.deviceName, state.instance.displayHost, onBack = back)
        else -> when (SettingsPage.byId(id)) {
            SettingsPage.General -> {
                val store = remember(epoch) { container.workspaceStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                val lookups by container.lookups.state.collectAsState()
                val me = state.user?.id
                GeneralPage(
                    s.workspace, remember(refused, state.role) { container.settings.gate.offers(store.write) }, remember(refused, state.role) { container.settings.gate.offers(de.swovo.opendesk.core.settings.Capability.TransferOwnership) },
                    lookups.members.filter { it.user.id != me }.map { it.user.id to it.user.name.ifEmpty { it.user.email.orEmpty() } }, s.error,
                    GeneralActions(save = { f -> inScope { store.save(f) } }, chooseLogo = chooseLogo, transfer = { u -> inScope { store.transfer(u) } }, delete = { n -> inScope { store.deleteWorkspace(n) } }),
                    onBack = back, uploadProblem = s.uploadProblem,
                    starter = starterSpaceContent(container, inScope, state.role),
                )
            }
            SettingsPage.Members -> {
                val store = remember(epoch) { container.membersStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                val role = state.role
                MembersPage(
                    s.members, s.invitations, state.user?.id, role, s.loaded, s.error,
                    assignable = { m -> refused.size.let { store.assignable(m) } }, canRemove = { m -> refused.size.let { store.canRemove(m) } },
                    canSetRule = { m -> de.swovo.opendesk.core.settings.MemberRules.canSetDeleteRule(role, m) }, canInvite = remember(refused, role) { container.settings.gate.offers(store.invite) },
                    inviteRoles = de.swovo.opendesk.core.settings.MemberRules.inviteRoles(role), canLeave = de.swovo.opendesk.core.settings.MemberRules.canLeave(role),
                    actions = MemberActions(
                        setRole = { m, r -> inScope { store.setRole(m, r) } }, remove = { m -> inScope { store.removeMember(m) } }, leave = { inScope { store.leave { container.session.membershipChanged() } } },
                        setDeleteRule = { m, r -> inScope { store.setDeleteRule(m, r) } }, invite = { e, r -> inScope { store.invite(e, r) } }, resend = { i -> inScope { store.resend(i) } },
                        revoke = { i -> inScope { store.revoke(i) } }, showLink = { i -> inScope { store.showLink(i) } },
                    ),
                    onBack = back, openRecord = recordId, onRecordOpened = onRecordOpened,
                )
            }
            SettingsPage.Teams -> {
                val store = remember(epoch) { container.teamsStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                val lookups by container.lookups.state.collectAsState()
                val me = state.user?.id
                TeamsPage(
                    s.teams, lookups.members.map { it.user.id to it.user.name.ifEmpty { it.user.email.orEmpty() } }, me, remember(refused, state.role) { store.canWrite() }, state.role.isAdmin,
                    { t -> store.canJoin(t, me) }, { t -> store.canLeave(t, me) }, s.loaded, s.error,
                    TeamActions(create = { n, d, m, p -> inScope { store.create(n, d, m, p) } }, update = { t, n, d, m -> inScope { store.update(t, n, d, m) } }, delete = { t -> inScope { store.delete(t) } }, join = { t -> inScope { store.join(t) } }, leave = { t -> inScope { store.leave(t) } }),
                    onBack = back,
                )
            }
            SettingsPage.Billing -> {
                val store = remember(epoch) { container.billingStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                BillingPage(s, { onWeb(WebTarget.settings(state.instance, SettingsPage.Billing)) }, onBack = back)
            }
            SettingsPage.ApiKeys -> {
                val store = remember(epoch) { container.apiKeysStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val r by store.requests.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                ApiKeysPage(
                    s.keys, s.loaded, s.error, r.rows, r.next != null, r.loading, remember(refused, state.role) { container.settings.gate.offers(store.write) },
                    ApiKeyActions(
                        create = { n, sc, d, rec -> inScope { store.create(n, sc, d, rec) } }, update = { k, n, sc, d, keep, rec -> inScope { store.update(k, n, sc, d, keep, rec) } }, revoke = { k -> inScope { store.revoke(k) } },
                        openRequests = { k, e -> container.scope.launch { store.loadRequests(k.id, e) } }, moreRequests = { k, e -> container.scope.launch { store.loadRequests(k.id, e, more = true) } },
                    ),
                    onBack = back, requestsFor = r.keyId,
                )
            }
            SettingsPage.Webhooks -> {
                val store = remember(epoch) { container.webhooksStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val d by store.deliveries.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                WebhooksPage(
                    s.hooks, s.loaded, s.error, d.rows, remember(refused, state.role) { container.settings.gate.offers(store.write) },
                    WebhookActions(
                        create = { i -> inScope { store.create(i) } }, update = { h, i -> inScope { store.update(h, i) } }, delete = { h -> inScope { store.delete(h) } }, verify = { h, c -> inScope { store.verify(h, c) } }, test = { h -> inScope { store.test(h) } },
                        openDeliveries = { h -> container.scope.launch { store.loadDeliveries(h.id) } }, problem = store::problem,
                    ),
                    onBack = back, deliveriesFor = d.hookId, openRecord = recordId, onRecordOpened = onRecordOpened,
                )
            }
            SettingsPage.AuditLog -> {
                val store = remember(epoch) { container.auditStore() } ?: return Starting()
                var filter by remember(store) { androidx.compose.runtime.mutableStateOf("" to "") }
                LaunchedEffect(store, filter) { store.load(filter.first, filter.second) }
                val s by store.state.collectAsState()
                AuditLogPage(s.rows, s.next != null, s.loading, s.loaded, s.error, { a, e -> filter = a to e }, { container.scope.launch { store.load(filter.first, filter.second, more = true) } }, onBack = back)
            }
            SettingsPage.AiClients -> {
                val store = remember(epoch) { container.aiClientsStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                AiClientsPage(s.connections, s.serverUrl, s.loaded, s.error, { i -> inScope { store.disconnect(i) } }, onBack = back)
            }
            SettingsPage.Labels -> {
                val store = remember(epoch) { container.labelsStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val tags by store.tags.state.collectAsState()
                val groups by store.groups.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                LabelsPage(
                    tags, groups, remember(refused, state.role) { store.tags.canWrite() }, store.tags.actions(inScope), store.groups.actions(inScope),
                    merge = { s, i -> inScope { store.merge(s, i) } }, onBack = back,
                )
            }
            SettingsPage.CustomFields -> {
                val store = remember(epoch) { container.customFieldsStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                var entity by remember { mutableStateOf("ticket") } // the tab is not saved state: the one saved value of this section is the page id
                val list = store.of(entity) ?: return Starting()
                val s by list.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                CustomFieldsPage(entity, { entity = it }, s, remember(refused, state.role) { list.canWrite() }, list.actions(inScope), onBack = back)
            }
            SettingsPage.Sla -> {
                val store = remember(epoch) { container.slaStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val lookups by container.lookups.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                SlaPage(s, lookups.teams.map { it.id to it.name }, remember(refused, state.role) { store.canWrite() }, store.actions(inScope), onBack = back)
            }
            SettingsPage.Assignment -> {
                val store = remember(epoch) { container.assignmentStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val lookups by container.lookups.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                AssignmentPage(
                    s, lookups.mailboxes.map { it.id to it.name.ifEmpty { it.email } }, lookups.teams.map { it.id to it.name }, remember(refused, state.role) { store.canWrite() },
                    { e, g -> inScope { store.change(e, g) } }, onBack = back,
                )
            }
            SettingsPage.Triage -> {
                val store = remember(epoch) { container.triageStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                TriagePage(s, remember(refused, state.role) { store.canWrite() }, { e, g -> inScope { store.change(e, g) } }, onBack = back)
            }
            SettingsPage.BusinessHours -> {
                val store = remember(epoch) { container.businessHoursStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                BusinessHoursPage(s, remember(refused, state.role) { store.canWrite() }, { e, g -> inScope { store.save(e, g) } }, onBack = back)
            }
            SettingsPage.Automations -> {
                val store = remember(epoch) { container.automationsStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                AutomationsPage(s, remember(refused, state.role) { store.canWrite() }, store.actions(inScope), { onWeb(WebTarget.settings(state.instance, SettingsPage.Automations)) }, onBack = back)
            }
            SettingsPage.Ai -> {
                val store = remember(epoch) { container.aiSettingsStore() } ?: return Starting()
                val provider = remember(epoch) { container.aiProviderStore() } ?: return Starting()
                LaunchedEffect(store, provider) { store.load(); provider.load() }
                val s by store.state.collectAsState()
                val p by provider.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                AiPage(
                    s, p, remember(refused, state.role) { store.canWrite() }, { e, g -> inScope { store.change(e, g) } },
                    ProviderActions(test = { i -> inScope { provider.test(i) } }, save = { i -> inScope { provider.save(i) } }, remove = { inScope { provider.remove() } }), onBack = back,
                    providerKey = provider,
                )
            }
            SettingsPage.Integrations -> {
                val store = remember(epoch) { container.integrationsStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.list.state.collectAsState()
                val sync by store.sync.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                IntegrationsPage(
                    s, sync, remember(refused, state.role) { store.list.canWrite() },
                    IntegrationActions(store.list.actions(inScope), { i -> inScope { store.sync(i) } }, { i -> inScope { store.delete(i) } }, { onWeb(WebTarget.settings(state.instance, SettingsPage.Integrations)) }), onBack = back,
                )
            }
            SettingsPage.Mailboxes -> {
                val store = remember(epoch) { container.mailboxesStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.list.state.collectAsState()
                val brands by store.brands.collectAsState()
                val check by store.check.collectAsState()
                val createState by store.create.state.collectAsState()
                val lookups by container.lookups.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                val context = androidx.compose.ui.platform.LocalContext.current
                MailboxesPage(
                    s, brands, lookups.teams.map { it.id to it.name }, check, remember(refused, state.role) { store.list.canWrite() },
                    MailboxActions(store.list.actions(inScope), { i -> inScope { store.check(i) } }, { i -> store.usage(i) }, { onWeb(WebTarget.settings(state.instance, SettingsPage.Mailboxes)) }),
                    formKey = store, onBack = back, createState = createState,
                    create = de.swovo.opendesk.ui.settings.MailboxCreateActions(
                        { container.scope.launch { store.create.loadOptions() }; Unit }, { d, p -> inScope { store.create.submit(d, p) } }, { store.create.dismissCreated() },
                        { text -> de.swovo.opendesk.ui.components.copySensitive(context, text) },
                    ),
                )
            }
            SettingsPage.Brands -> {
                val store = remember(epoch) { container.brandsStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val brands by store.brands.state.collectAsState()
                val widgets by store.widgets.state.collectAsState()
                val imageState by store.images.state.collectAsState()
                val domainState by store.domain.state.collectAsState()
                val chooseImage = de.swovo.opendesk.ui.settings.LocalChooseBrandImage.current
                val lookups by container.lookups.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                val context = androidx.compose.ui.platform.LocalContext.current
                BrandsPage(
                    brands, widgets, lookups.teams.map { it.id to it.name }, remember(refused, state.role) { store.brands.canWrite() },
                    BrandWidgetActions(
                        store.brands.actions(inScope), store.widgets.actions(inScope), { i -> inScope { store.makeDefault(i) } }, { i -> inScope { store.deleteBrand(i) } },
                        { n, b, t -> inScope { store.createWidget(n, b, t) } }, { i -> inScope { store.rotateSecret(i) } }, { text -> de.swovo.opendesk.ui.components.copyPlain(context, text) },
                        { onWeb(WebTarget.settings(state.instance, SettingsPage.Brands)) },
                    ),
                    formKey = store, onBack = back,
                    pictures = de.swovo.opendesk.ui.settings.BrandPictureActions(
                        { b, sl -> chooseImage(b, sl) }, { b, sl -> inScope { store.images.remove(b, sl) } }, { b, t -> inScope { store.domain.set(b, t) } }, { b -> inScope { store.domain.check(b) } },
                        { b -> inScope { store.domain.remove(b) } }, { text -> de.swovo.opendesk.ui.components.copySensitive(context, text) },
                    ),
                    imageState = imageState, domainState = domainState,
                )
            }
            SettingsPage.Routing -> {
                val store = remember(epoch) { container.routingRulesStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val lookups by container.lookups.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                RoutingRulesPage(s, lookups.teams.map { it.id to it.name }, remember(refused, state.role) { store.canWrite() }, store.actions(inScope), { onWeb(WebTarget.settings(state.instance, SettingsPage.Routing)) }, formKey = store, onBack = back)
            }
            SettingsPage.Bots -> {
                val store = remember(epoch) { container.botsStore() } ?: return Starting()
                LaunchedEffect(store) { store.list.load() }
                val s by store.list.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                BotsPage(
                    s, remember(refused, state.role) { store.canWrite() },
                    BotActions(
                        ListActions(
                            { store.list.open(it) }, store.list::close, { e -> inScope { store.list.save(e) } }, { i, e -> inScope { store.list.change(i, e) } },
                            { i -> inScope { store.delete(i) } }, { i, by -> inScope { store.list.move(i, by) } }, { i, by, within -> inScope { store.list.move(i, by, within) } },
                        ),
                        { i -> inScope { store.duplicate(i) } }, { i -> inScope { store.makeDefault(i) } },
                    ),
                    { onWeb(WebTarget.settings(state.instance, SettingsPage.Bots)) }, formKey = store, onBack = back,
                )
            }
            SettingsPage.Behaviour -> {
                val store = remember(epoch) { container.agentConfigStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.behaviour.state.collectAsState()
                val models by store.models.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                val openPage = de.swovo.opendesk.ui.settings.LocalOpenSettingsPage.current
                BehaviourPage(
                    s, models, store.page, remember(refused, state.role) { store.canWrite() }, { e, g -> inScope { store.save(e, g) } }, { container.scope.launch { store.load() } },
                    if (state.workspace?.workspace?.ticketsOn != false) ({ openPage(SettingsPage.Mailboxes.id) }) else null, { openPage(SettingsPage.Ai.id) }, onBack = back,
                )
            }
            SettingsPage.Knowledge -> {
                val store = remember(epoch) { container.knowledgeStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val websites by store.websites.state.collectAsState()
                val snippets by store.snippets.state.collectAsState()
                val files by store.files.state.collectAsState()
                val docs by store.docs.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                val closeAll = { store.websites.close(); store.snippets.close(); store.files.close() }
                KnowledgePage(
                    websites, snippets, files, docs, remember(refused, state.role) { store.canWrite() },
                    KnowledgeActions(
                        { kind, id -> closeAll(); store.listFor(kind)?.open(id) }, closeAll,
                        { kind, e -> inScope { store.listFor(kind)?.save(e) ?: de.swovo.opendesk.core.stores.settings.SettingsText.GONE } },
                        { kind, id -> inScope { store.listFor(kind)?.delete(id) ?: de.swovo.opendesk.core.stores.settings.SettingsText.GONE } },
                        { kind, id -> inScope { store.sync(kind, id) } },
                        { kind, id, e -> inScope { store.listFor(kind)?.change(id, e) ?: de.swovo.opendesk.core.stores.settings.SettingsText.GONE } },
                        { id -> container.scope.launch { store.docs.open(id) }; Unit }, store.docs::close, { store.docs.more() }, { id -> inScope { store.docs.exclude(id) } },
                        { onWeb(WebTarget.settings(state.instance, SettingsPage.Knowledge)) },
                    ),
                    formKey = store, onBack = back,
                )
            }
            SettingsPage.Procedures -> {
                val store = remember(epoch) { container.proceduresStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.list.state.collectAsState()
                val botChoices by store.bots.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                ProceduresPage(s, botChoices, store.page, remember(refused, state.role) { store.canWrite() }, store.list.actions(inScope), formKey = store, onBack = back)
            }
            SettingsPage.Tools -> {
                val store = remember(epoch) { container.toolsStore() } ?: return Starting()
                LaunchedEffect(store) { store.list.load() }
                val s by store.list.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                ToolsPage(
                    s, remember(refused, state.role) { store.canWrite() },
                    ToolActions(
                        store.list.actions(inScope), { e -> inScope { store.create(e) } }, { id -> inScope { store.sync(id) } },
                        { server, tool, enabled, policy, verified -> inScope { store.setTool(server, tool, enabled, policy, verified) } },
                        { onWeb(WebTarget.settings(state.instance, SettingsPage.Tools)) },
                    ),
                    formKey = store, onBack = back,
                )
            }
            SettingsPage.Playground -> {
                val store = remember(epoch) { container.playgroundStore() } ?: return Starting()
                LaunchedEffect(store) { store.loadBots() }
                val s by store.state.collectAsState()
                val botChoices by store.bots.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                PlaygroundPage(
                    s, botChoices, remember(refused, state.role) { store.canWrite() },
                    PlayActions({ text -> store.send(text) }, store::cancel, store::newConversation, store::chooseBot, store::setVisitor), formKey = store, onBack = back,
                )
            }
            SettingsPage.AgentOverview -> {
                val store = remember(epoch) { container.agentOverviewStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                val features by container.features.state.collectAsState()
                val menu = remember(state.role, features.ai.enabled, features.collabOn, state.workspace?.workspace?.ticketsOn) {
                    SettingsCatalog.menu(SettingsContext(state.role, state.workspace?.workspace?.ticketsOn ?: true, features.ai.enabled, features.collabOn, only = if (container.env.isDemo) de.swovo.opendesk.ui.demo.DemoCatalog.ids else null)).toSet()
                }
                val openPage = de.swovo.opendesk.ui.settings.LocalOpenSettingsPage.current
                AgentOverviewPage(
                    s, remember(refused, state.role) { store.canWrite() },
                    OverviewActions(
                        { r -> container.scope.launch { store.setRange(r) }; Unit }, { container.scope.launch { store.loadReport() }; Unit }, { container.scope.launch { store.loadSetup() }; Unit }, { container.scope.launch { store.loadReview() }; Unit },
                        { id -> inScope { store.dismiss(id) } }, { m, q, a, t -> inScope { store.improve(m, q, a, t) } },
                        menu, openPage, { ticket -> state.workspace?.id?.let { container.openIn(it, de.swovo.opendesk.core.support.DeepLink.Ticket(ticket, null)) }; Unit },
                        { state.workspace?.id?.let { container.openIn(it, de.swovo.opendesk.core.support.DeepLink.Kb) }; Unit },
                    ),
                    formKey = store, onBack = back,
                )
            }
            SettingsPage.AgentToAgent -> {
                val store = remember(epoch) { container.peerStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                val features by container.features.state.collectAsState()
                val menu = remember(state.role, features.ai.enabled, features.collabOn, state.workspace?.workspace?.ticketsOn) {
                    SettingsCatalog.menu(SettingsContext(state.role, state.workspace?.workspace?.ticketsOn ?: true, features.ai.enabled, features.collabOn, only = if (container.env.isDemo) de.swovo.opendesk.ui.demo.DemoCatalog.ids else null)).toSet()
                }
                val openPage = de.swovo.opendesk.ui.settings.LocalOpenSettingsPage.current
                PeerPage(
                    s, remember(refused, state.role) { store.canWrite() },
                    PeerActions(
                        { f -> store.edit(f) }, { id, m -> store.setAccountMode(id, m) }, store::discard, { inScope { store.save() } }, { container.scope.launch { store.load() }; Unit },
                        { container.scope.launch { store.loadPeople() }; Unit }, { container.scope.launch { store.loadAsks(true) }; Unit }, menu, openPage, state.role.isAdmin, store.selfId,
                    ),
                    formKey = store, onBack = back,
                )
            }
            SettingsPage.MailAccounts -> {
                val store = remember(epoch) { container.mailAccountsStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                MailAccountsPage(
                    s,
                    MailAccountActions(
                        store::open, { id, e -> inScope { store.save(id, e) } }, { id -> inScope { store.sync(id) } }, { id -> inScope { store.disconnect(id) } }, { container.scope.launch { store.load() }; Unit },
                        { container.scope.launch { store.loadPeople() }; Unit }, { onWeb(WebTarget.settings(state.instance, SettingsPage.MailAccounts)) }, store.selfId,
                    ),
                    formKey = store, onBack = back,
                )
            }
            SettingsPage.MailCategories -> {
                val store = remember(epoch) { container.categoriesStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                CategoriesPage(
                    s, remember(refused, state.role) { store.canWrite() },
                    CategoryActions(
                        { set, locked -> inScope { store.saveWorkspace(set, locked) } }, { inScope { store.removeWorkspace() } }, { id, set -> inScope { store.saveTeam(id, set) } },
                        { id -> inScope { store.removeTeam(id) } }, { id, by -> inScope { store.moveTeam(id, by) } }, { container.scope.launch { store.load() }; Unit }, { container.scope.launch { store.loadTeams() }; Unit },
                    ),
                    formKey = store, onBack = back,
                )
            }
            SettingsPage.Tests -> {
                val store = remember(epoch) { container.agentTestsStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val tests by store.tests.state.collectAsState()
                val runs by store.runs.state.collectAsState()
                val choices by store.choices.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                AgentTestsPage(
                    tests, runs, choices, remember(refused, state.role) { store.canWrite() },
                    TestActions(
                        store.tests.actions(inScope), { ids -> inScope { store.runs.start(ids) } }, { id -> inScope { store.runs.cancel(id) } },
                        { id -> container.scope.launch { store.runs.open(id) }; Unit }, store.runs::closeDetail,
                    ),
                    formKey = store, onBack = back,
                )
            }
            SettingsPage.Phone -> {
                val store = remember(epoch) { container.phoneStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.list.state.collectAsState()
                val providers by store.providers.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                PhonePage(
                    s, providers, remember(refused, state.role) { store.list.canWrite() },
                    PhoneActions(
                        store.list.actions(inScope), { k, n, v -> inScope { store.connect(k, n, v) } }, { i, v -> inScope { store.replaceCredentials(i, v) } }, { i -> inScope { store.test(i) } },
                        { i -> inScope { store.showWebhookUrl(i) } }, { i -> inScope { store.rotateWebhook(i) } },
                    ),
                    formKey = store, onBack = back,
                )
            }
            SettingsPage.SupportChannels -> {
                val store = remember(epoch) { container.supportChannelsStore() } ?: return Starting()
                LaunchedEffect(store) { store.load() }
                val s by store.list.state.collectAsState()
                val providers by store.providers.collectAsState()
                val destinations by store.destinations.state.collectAsState()
                val refused by container.settings.gate.refused.collectAsState()
                val context = androidx.compose.ui.platform.LocalContext.current
                SupportChannelsPage(
                    s, providers, remember(refused, state.role) { store.list.canWrite() },
                    SupportChannelActions(
                        { i, n, v -> inScope { store.rename(i, n, v) } }, { i -> inScope { store.test(i) } }, { i -> inScope { store.list.delete(i) } },
                        { text -> de.swovo.opendesk.ui.components.copyPlain(context, text) }, { onWeb(WebTarget.settings(state.instance, SettingsPage.SupportChannels)) },
                    ),
                    formKey = store, onBack = back, destinations = destinations,
                    destinationActions = de.swovo.opendesk.ui.settings.DestinationActions(
                        { id -> store.destinations.open(id) }, { c -> container.scope.launch { store.destinations.discover(c) }; Unit }, { container.scope.launch { store.destinations.loadPeople() }; Unit },
                        { d -> inScope { store.destinations.create(d) } }, { id, e, b -> inScope { store.destinations.save(id, e, b) } }, { id -> inScope { store.destinations.delete(id) } },
                        { container.scope.launch { store.destinations.load() }; Unit }, { onWeb(WebTarget.settings(state.instance, SettingsPage.SupportChannels)) },
                    ),
                )
            }
            SettingsPage.EmailDesign, SettingsPage.Import -> {
                val page = SettingsPage.byId(id) ?: return Starting()
                val what = if (page == SettingsPage.Import) "Bring tickets, contacts and knowledge in from another help desk." else "Design the look of the emails your customers get: layout, colours and logo."
                WebEntryPage(page.title, what, state.instance.displayHost, { onWeb(WebTarget.settings(state.instance, page)) }, state.role.isAdmin, onBack = back)
            }
            else -> EmptyState("Not available", "This page isn't available.")
        }
    }
}

@Composable
private fun Starting() = EmptyState("Loading", "Settings are starting.")

/** Runs a write in the container's scope and waits for its answer: leaving the page cancels the wait, never the write. */
@Composable
internal fun AppContainer.writeScope(): suspend (suspend () -> String?) -> String? = remember(this) { { block: suspend () -> String? -> scope.async { block() }.await() } }

/** The words for a shortcut id (`go.mail`, `ticket.solve`): the group, then the name split at its capitals. */
internal fun shortcutLabel(id: String): String {
    val group = when (id.substringBefore('.')) { "go" -> "Go to"; "tickets" -> "List"; "ticket" -> "Ticket"; "mail" -> "Mail"; "page" -> "Page"; "global" -> "Anywhere"; else -> id.substringBefore('.') }
    val name = id.substringAfter('.').replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase()
    return "$group: $name"
}

/** The starter Space at the end of General: its own store (the person's Spaces and the workspace's starter), made for this workspace and role. */
@Composable
private fun starterSpaceContent(container: AppContainer, inScope: suspend (suspend () -> String?) -> String?, role: de.swovo.opendesk.core.model.Role): (@Composable () -> Unit)? {
    val epoch by container.settings.epoch.collectAsState()
    val store = remember(epoch) { container.starterSpaceStore() } ?: return null
    LaunchedEffect(store) { store.load() }
    val s by store.state.collectAsState()
    val spaces by container.spaces.state.collectAsState()
    val refused by container.settings.gate.refused.collectAsState()
    return {
        StarterSpaceSection(s, spaces.spaces.map { it.id to it.name }, remember(refused, role) { store.canWrite() }, StarterActions(publish = { id -> inScope { store.publish(id) } }, remove = { inScope { store.remove() } }))
    }
}
