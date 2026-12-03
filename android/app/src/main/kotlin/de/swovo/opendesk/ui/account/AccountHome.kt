package de.swovo.opendesk.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Availability
import de.swovo.opendesk.core.session.AuthActions
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.session.Passkeys
import de.swovo.opendesk.core.session.SessionStore
import de.swovo.opendesk.ui.auth.AuthHost
import de.swovo.opendesk.ui.auth.HumanCheck
import de.swovo.opendesk.ui.components.OdSheet
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.SheetHeader
import de.swovo.opendesk.ui.components.TitleHeader
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/** Which of the account sheets is open: adding an account, ending one session, ending every one. Plain state, never saved. */
@Stable
class AccountFlows {
    var adding by mutableStateOf(false)
    var signOutOf by mutableStateOf<DeviceAccount?>(null)
    var signOutAll by mutableStateOf(false)
}

/**
 * The sheets the account actions open: the sign-in to add another account (the whole screen, with its painting), and the in-app
 * confirmations of signing out (never a system alert).
 */
@Composable
fun AccountFlowSheets(
    flows: AccountFlows,
    session: SessionStore,
    newSignIn: () -> AuthActions,
    humanCheck: HumanCheck,
    passkeys: Passkeys?,
    onOpenBrowser: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    if (flows.adding) {
        val flow = remember { newSignIn() }
        Dialog(onDismissRequest = { flows.adding = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize(), color = OpendeskTheme.colors.surface) {
                AuthHost(flow, humanCheck, adding = true, onClose = { flows.adding = false }, onSignedIn = { flows.adding = false }, onOpenBrowser = onOpenBrowser, passkeys = passkeys)
            }
        }
    }
    flows.signOutOf?.let { account ->
        ConfirmDialog(
            stringResource(R.string.account_sign_out_title, account.displayName), stringResource(R.string.account_sign_out_body), stringResource(R.string.account_sign_out),
            onConfirm = { flows.signOutOf = null; scope.launch { session.signOut(account) } }, onDismiss = { flows.signOutOf = null },
        )
    }
    if (flows.signOutAll) {
        ConfirmDialog(
            stringResource(R.string.account_sign_out_all_title), stringResource(R.string.account_sign_out_all_body), stringResource(R.string.account_sign_out_all),
            onConfirm = { flows.signOutAll = false; scope.launch { session.signOutAll() } }, onDismiss = { flows.signOutAll = false },
        )
    }
}

/**
 * The accounts on their own, from a long press on the Account tab (`AccountSwitcherSheet`): every account stays signed in, and
 * switching opens its workspace and notifications. Hosted by whatever owns the tab bar.
 */
@Composable
fun AccountSwitcherSheet(
    session: SessionStore,
    newSignIn: () -> AuthActions,
    humanCheck: HumanCheck,
    passkeys: Passkeys?,
    onDismiss: () -> Unit,
    onOpenBrowser: (String) -> Unit = {},
) {
    val state by session.state.collectAsState()
    val scope = rememberCoroutineScope()
    val flows = remember { AccountFlows() }
    OdSheet(onDismiss) {
        Column(Modifier.padding(bottom = 24.dp).testTag("account-switcher"), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            SheetHeader(stringResource(R.string.account_accounts), subtitle = stringResource(R.string.account_switcher_subtitle), onClose = onDismiss)
            AccountSwitcherPanel(
                state, onSwitch = { account -> scope.launch { session.switchAccount(account.id); onDismiss() } }, onAdd = { flows.adding = true },
                onSignOut = { flows.signOutOf = it }, tags = SwitcherTags("switcher"), alwaysList = true,
            )
        }
    }
    AccountFlowSheets(flows, session, newSignIn, humanCheck, passkeys, onOpenBrowser)
}

/**
 * The top and the bottom of the Account tab's menu (`AccountHome`): the title, the profile card and the other accounts above the
 * sections, and below them "Sign out", "Delete account" and the version. The sections between are the settings menu's own.
 * [content] gets the two parts to place; the sheets they open are hosted here.
 */
@Composable
fun AccountHomeProvider(
    session: SessionStore,
    newSignIn: () -> AuthActions,
    humanCheck: HumanCheck,
    passkeys: Passkeys?,
    availability: Availability?,
    onAvailability: (Availability) -> Unit,
    version: String,
    onOpenPage: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenBrowser: (String) -> Unit = {},
    /** The demo has no accounts to switch or end: it shows who is in it and nothing else. */
    demo: Boolean = false,
    content: @Composable (header: @Composable () -> Unit, footer: @Composable () -> Unit) -> Unit,
) {
    val state by session.state.collectAsState()
    val scope = rememberCoroutineScope()
    val flows = remember { AccountFlows() }
    content(
        {
            Column(modifier.testTag("account-home-header"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TitleHeader(stringResource(R.string.account_title))
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AccountProfileCard(state, availability, onAvailability, onOpenProfile = { onOpenPage("me/profile") })
                }
                if (!demo) AccountSwitcherPanel(
                    state, onSwitch = { account -> scope.launch { session.switchAccount(account.id) } }, onAdd = { flows.adding = true },
                    onSignOut = { flows.signOutOf = it }, tags = SwitcherTags("home"),
                )
            }
        },
        {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("account-home-footer"), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (!demo) {
                    OutlineButton(
                        stringResource(R.string.account_sign_out), { flows.signOutOf = state.activeAccount ?: state.accounts.firstOrNull() }, icon = Icons.AutoMirrored.Outlined.Logout,
                        color = Hue.Red.text, enabled = state.accounts.isNotEmpty(), tag = "home-sign-out",
                    )
                    Text(
                        stringResource(R.string.account_delete), style = OdType.text(14f, FontWeight.Medium), color = OpendeskTheme.colors.fg3,
                        modifier = Modifier.heightIn(min = 48.dp).tap { onOpenPage("me/security") }.padding(vertical = 12.dp, horizontal = 12.dp).testTag("home-delete-account"),
                    )
                }
                Text(
                    stringResource(R.string.account_version, version, state.instance.displayHost), style = OdType.mono(11f), color = OpendeskTheme.colors.fg3,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp).testTag("account-version"),
                )
            }
        },
    )
    AccountFlowSheets(flows, session, newSignIn, humanCheck, passkeys, onOpenBrowser)
}
