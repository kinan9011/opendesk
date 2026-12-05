package de.swovo.opendesk

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.shortcuts.toInput
import de.swovo.opendesk.app.AppRoot
import de.swovo.opendesk.app.DirectorySection
import de.swovo.opendesk.app.InboxSection
import de.swovo.opendesk.app.MailSection
import de.swovo.opendesk.app.NotificationsSection
import de.swovo.opendesk.app.SpacesSection
import de.swovo.opendesk.core.support.Destination
import de.swovo.opendesk.core.support.DeepLinkRouter
import de.swovo.opendesk.core.support.knowledgeSection
import de.swovo.opendesk.core.support.PendingLink
import de.swovo.opendesk.core.session.CredentialManagerPasskeys
import de.swovo.opendesk.ui.inbox.InboxScopeExtra
import de.swovo.opendesk.ui.account.AccountScreen
import de.swovo.opendesk.ui.auth.AuthHost
import de.swovo.opendesk.ui.auth.TurnstileHumanCheck
import de.swovo.opendesk.ui.shell.AppShell
import de.swovo.opendesk.ui.shell.Section
import de.swovo.opendesk.ui.shell.SectionPlaceholder
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/** `singleTask`: the browser tab's `opendesk://` return and every App Link arrive in this one activity (`onNewIntent`). */
class MainActivity : ComponentActivity() {
    private val container get() = (application as OpendeskApp).container

    private val passkeys by lazy { CredentialManagerPasskeys(this) }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { container.onNotificationPermission() }

    /** Android 10 and up let an app read the clipboard only while its window has focus: a copied secret that could not be cleared before is cleared now. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) container.secrets.windowFocused()
    }

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent {
            val themeMode by container.themeMode.collectAsState()
            OpendeskTheme(dark = when (themeMode) { "dark" -> true; "light" -> false; else -> androidx.compose.foundation.isSystemInDarkTheme() }) {
                val state by container.session.state.collectAsState()
                val scope = rememberCoroutineScope()
                val inDemo = container.env.isDemo
                val hideInDemo = if (inDemo) de.swovo.opendesk.ui.demo.DemoSections.hidden else emptySet()
                de.swovo.opendesk.ui.demo.DemoFrame(active = inDemo, onExit = { (application as OpendeskApp).demo.exit(); recreate() }) {
                AppRoot(
                    state = state,
                    onRetry = { scope.launch { container.session.retryLaunch() } },
                    onSelectWorkspace = { scope.launch { container.session.select(it) } },
                    signedOut = {
                        val flow = remember { container.signInFlow(adding = false) }
                        de.swovo.opendesk.ui.demo.SignedOutContent(state.accounts.size, inDemo, enter = { (application as OpendeskApp).demo.enter(); recreate() }) { onTryDemo ->
                            AuthHost(flow, TurnstileHumanCheck, onOpenBrowser = ::openInBrowserTab, passkeys = passkeys, onTryDemo = onTryDemo)
                        }
                    },
                    ready = {
                        var requested by remember { androidx.compose.runtime.mutableStateOf<Section?>(null) }
                        val pending by container.pendingLink.collectAsState()
                        androidx.compose.runtime.LaunchedEffect(pending, state.phase, state.activeAccountId) {
                            val target = pending ?: return@LaunchedEffect
                            when (PendingLink.decide(target, state)) {
                                PendingLink.Decision.Wait -> Unit
                                PendingLink.Decision.Drop -> container.pendingLink.value = null
                                PendingLink.Decision.Open -> {
                                    container.pendingLink.value = null
                                    when (val d = DeepLinkRouter.resolve(target.link)) {
                                        is Destination.Ticket -> { d.scope?.let(container.inbox::setScope); container.ticketRequest.value = d.id; requested = Section.Inbox }
                                        is Destination.Inbox -> { container.inbox.setScope(d.scope); requested = Section.Inbox }
                                        Destination.Notifications -> requested = Section.Notifications
                                        is Destination.SectionOnly -> requested = d.section
                                        Destination.Kb, is Destination.Article, is Destination.Changelog, is Destination.WikiPage, Destination.Reports -> {
                                            // The request is stamped with the open workspace and consumed once by the screen that shows it.
                                            state.workspace?.id?.let { container.knowledgeRequest.value = de.swovo.opendesk.core.support.KnowledgeRequest(it, d) }
                                            requested = d.knowledgeSection()
                                        }
                                        is Destination.Contact -> { d.id?.let { container.directoryRequest.value = "contact:$it" }; requested = Section.Contacts }
                                        is Destination.Company -> { d.id?.let { container.directoryRequest.value = "company:$it" }; requested = Section.Contacts }
                                        is Destination.Mail -> { d.threadId?.let { container.mailRequest.value = it }; requested = Section.Mail }
                                        is Destination.Settings -> { state.workspace?.id?.let { container.settingsRequest.value = de.swovo.opendesk.core.settings.SettingsRequest(it, d.pageId, d.recordId) }; requested = Section.Settings }
                                        Destination.None -> Unit
                                    }
                                }
                            }
                        }
                        val features by container.features.state.collectAsState()
                        val ollieShortcuts = remember { de.swovo.opendesk.ui.shortcuts.Shortcuts() }
                        val ollieOpen by container.ollieOpen.collectAsState()
                        val windowSize = androidx.compose.material3.adaptive.currentWindowAdaptiveInfo().windowSizeClass
                        val expanded = de.swovo.opendesk.ui.shell.navLayoutFor(windowSize) == androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType.NavigationDrawer
                        val navigateRef: (de.swovo.opendesk.core.support.RefTarget) -> Unit = { target ->
                            when (target) {
                                is de.swovo.opendesk.core.support.RefTarget.Ticket -> { container.ticketRequest.value = target.id; requested = Section.Inbox }
                                is de.swovo.opendesk.core.support.RefTarget.Contact -> { container.directoryRequest.value = "contact:${target.id}"; requested = Section.Contacts }
                                is de.swovo.opendesk.core.support.RefTarget.View -> { container.inbox.setScope(de.swovo.opendesk.core.model.InboxScope.View(target.id)); requested = Section.Inbox }
                                is de.swovo.opendesk.core.support.RefTarget.Article -> { state.workspace?.id?.let { container.knowledgeRequest.value = de.swovo.opendesk.core.support.KnowledgeRequest(it, Destination.Article(target.id)) }; requested = Section.KnowledgeBase }
                                is de.swovo.opendesk.core.support.RefTarget.WikiPage -> { state.workspace?.id?.let { container.knowledgeRequest.value = de.swovo.opendesk.core.support.KnowledgeRequest(it, Destination.WikiPage(null, target.id, null)) }; requested = Section.Wiki }
                                else -> Unit
                            }
                            if (!expanded) container.ollieOpen.value = false
                        }
                        androidx.compose.foundation.layout.Box(Modifier.onPreviewKeyEvent { event ->
                            val input = event.toInput() ?: return@onPreviewKeyEvent false
                            if (features.assistantOn && ollieShortcuts.resolve(input, de.swovo.opendesk.ui.shortcuts.ShortcutContext.Typing) == de.swovo.opendesk.ui.shortcuts.ShortcutAction.Ollie) { container.ollieOpen.value = !container.ollieOpen.value; true } else false
                        }) {
                        val notificationState by container.notifications.state.collectAsState()
                        var showAccounts by remember { androidx.compose.runtime.mutableStateOf(false) }
                        AppShell(badges = mapOf(Section.Notifications to notificationState.unread), onTabLongPress = if (inDemo) emptyMap() else mapOf(Section.Settings to { showAccounts = true }), accessory = if (features.assistantOn && !(expanded && ollieOpen)) ({ de.swovo.opendesk.app.OllieFab({ container.ollieOpen.value = true }) }) else null, endPane = if (features.assistantOn && ollieOpen) ({ de.swovo.opendesk.app.AssistantHost(container, navigateRef, { container.ollieOpen.value = false }) }) else null, hidden = hideInDemo + (if (features.collabOn) emptySet() else setOf(Section.Mail)), requestedSection = requested, onSectionRequestHandled = { requested = null }, scopeExtra = { close -> InboxScopeExtra(container.inbox, container.ticketCounts, container.lookups, { requested = Section.Inbox }, close) }, sectionContent = { section ->
                            if (section == Section.Inbox) {
                                InboxSection(container, onSection = { requested = it })
                            } else if (section == Section.Notifications) {
                                NotificationsSection(container, onTicket = { container.ticketRequest.value = it; requested = Section.Inbox }, onSection = { requested = it }, onEnablePush = ::askForNotifications)
                            } else if (section == Section.Spaces) {
                                SpacesSection(container, onLink = { link -> container.pendingLink.value = de.swovo.opendesk.core.support.DeepLink.Target(link, null, null) })
                            } else if (section == Section.Mail) {
                                MailSection(container)
                            } else if (section == Section.Contacts) {
                                DirectorySection(container, onTicket = { container.ticketRequest.value = it; requested = Section.Inbox }, onLink = { de.swovo.opendesk.ui.ticket.LinkLauncher.open(this@MainActivity, it) })
                            } else if (section == Section.KnowledgeBase) {
                                de.swovo.opendesk.app.KnowledgeBaseSection(container, onSection = { requested = it })
                            } else if (section == Section.Reports) {
                                de.swovo.opendesk.app.ReportsScreen(container, onSection = { requested = it })
                            } else if (section == Section.Wiki) {
                                de.swovo.opendesk.app.WikiScreen(container, onSection = { requested = it })
                            } else if (section == Section.Settings) {
                                de.swovo.opendesk.app.SettingsSection(container, TurnstileHumanCheck, passkeys, onWeb = { de.swovo.opendesk.ui.ticket.LinkLauncher.open(this@MainActivity, it) }, onSection = { requested = it }, accountPage = {
                                    if (inDemo) de.swovo.opendesk.ui.demo.DemoAccountPage(state.user?.name.orEmpty(), state.user?.email.orEmpty()) else AccountScreen(container.session, container.accounts, { container.signInFlow(adding = true) }, TurnstileHumanCheck, onOpenBrowser = ::openInBrowserTab, push = container.push, onEnablePush = ::askForNotifications, passkeys = passkeys, deviceName = container.appInfo.deviceName, onSpaces = { requested = Section.Spaces }, showReauth = false)
                                })
                            } else {
                                SectionPlaceholder(section)
                            }
                            androidx.compose.runtime.LaunchedEffect(section) { container.currentSection.value = section }
                        })
                        if (features.assistantOn && ollieOpen && !expanded) androidx.compose.material3.ModalBottomSheet(onDismissRequest = { container.ollieOpen.value = false }, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                            de.swovo.opendesk.app.AssistantHost(container, navigateRef, { container.ollieOpen.value = false }, Modifier.height(640.dp))
                        }
                        if (showAccounts) de.swovo.opendesk.ui.account.AccountSwitcherSheet(
                            container.session, { container.signInFlow(adding = true) }, TurnstileHumanCheck, passkeys,
                            onDismiss = { showAccounts = false }, onOpenBrowser = ::openInBrowserTab,
                        )
                        // Replies waiting out the undo hold stay in reach from every screen, under the toast at the top.
                        val held by container.hold.held.collectAsState()
                        val heldFailed by container.heldFailed.collectAsState()
                        Column(Modifier.align(androidx.compose.ui.Alignment.TopCenter).safeDrawingPadding().padding(top = 56.dp)) {
                            de.swovo.opendesk.ui.ticket.HeldSendsBar(held, onUndo = { container.hold.undo(it) })
                            de.swovo.opendesk.ui.ticket.HeldFailedNotice(heldFailed, onDismiss = { container.heldFailed.value = null })
                        }
                        // Last, so it is above everything in this window: a secret on screen takes the whole screen and the window is flagged secure.
                        de.swovo.opendesk.ui.settings.SecretOverlay(container.secrets)
                        }
                    },
                )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> container.handleLink(intent.dataString)
            Intent.ACTION_MAIN -> intent.extras?.let { extras -> container.handlePushExtras(extras.keySet().associateWith { extras.getString(it) }) }
        }
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** A provider's sign-in page in a browser tab that keeps nothing afterwards (ephemeral where the browser supports it). */
    private fun openInBrowserTab(url: String) {
        val tab = CustomTabsIntent.Builder()
            .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
            .setEphemeralBrowsingEnabled(true)
            .build()
        try {
            tab.launchUrl(this, url.toUri())
        } catch (_: android.content.ActivityNotFoundException) {
            // No browser: the sign-in screen stays as it is.
        }
    }
}
