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
import de.swovo.opendesk.app.AppRoot
import de.swovo.opendesk.app.InboxSection
import de.swovo.opendesk.app.NotificationsSection
import de.swovo.opendesk.core.support.Destination
import de.swovo.opendesk.core.support.DeepLinkRouter
import de.swovo.opendesk.core.support.PendingLink
import de.swovo.opendesk.core.session.CredentialManagerPasskeys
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent {
            OpendeskTheme {
                val state by container.session.state.collectAsState()
                val scope = rememberCoroutineScope()
                AppRoot(
                    state = state,
                    onRetry = { scope.launch { container.session.retryLaunch() } },
                    onSelectWorkspace = { scope.launch { container.session.select(it) } },
                    signedOut = {
                        val flow = remember { container.signInFlow(adding = false) }
                        AuthHost(flow, TurnstileHumanCheck, onOpenBrowser = ::openInBrowserTab, passkeys = passkeys)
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
                                        Destination.None -> Unit
                                    }
                                }
                            }
                        }
                        AppShell(requestedSection = requested, onSectionRequestHandled = { requested = null }, sectionContent = { section ->
                            if (section == Section.Inbox) {
                                InboxSection(container, onSection = { requested = it })
                            } else if (section == Section.Notifications) {
                                NotificationsSection(container, onTicket = { container.ticketRequest.value = it; requested = Section.Inbox }, onSection = { requested = it })
                            } else if (section == Section.Settings) {
                                AccountScreen(container.session, container.accounts, { container.signInFlow(adding = true) }, TurnstileHumanCheck, onOpenBrowser = ::openInBrowserTab, push = container.push, onEnablePush = ::askForNotifications, passkeys = passkeys, deviceName = container.appInfo.deviceName)
                            } else {
                                SectionPlaceholder(section)
                            }
                        })
                    },
                )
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
