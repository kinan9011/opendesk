package de.swovo.opendesk.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Workspaces
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.push.PushManager
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.session.SessionState
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.MenuDivider
import de.swovo.opendesk.ui.components.MenuGroup
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.MenuTone
import de.swovo.opendesk.ui.components.PageHeader
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme

class AccountPanelActions(
    val onSwitch: (DeviceAccount) -> Unit,
    val onAdd: () -> Unit,
    val onChangePassword: () -> Unit,
    val onSignOut: (DeviceAccount) -> Unit,
    val onSignOutAll: () -> Unit,
    /** Where the shell has a Spaces section, this opens it (the bottom bar of a phone has no slot for it). */
    val onSpaces: (() -> Unit)? = null,
)

/** The signed-in accounts: the open one, the others to switch to, adding another (at most five), and ending sessions. */
@Composable
fun AccountPanel(
    state: SessionState,
    actions: AccountPanelActions,
    modifier: Modifier = Modifier,
    pushStatus: PushManager.Status? = null,
    onEnablePush: () -> Unit = {},
    onAddPasskey: (() -> Unit)? = null,
    message: String? = null,
) {
    val colors = OpendeskTheme.colors
    val active = state.activeAccount
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PageHeader(stringResource(R.string.account_title))
            AccountSwitcherPanel(state, actions.onSwitch, actions.onAdd, actions.onSignOut, alwaysList = true)
            actions.onSpaces?.let { open ->
                MenuGroup(null) { MenuRow(stringResource(R.string.nav_spaces), icon = Icons.Outlined.Workspaces, hue = Hue.Orange, chevron = true, tag = "account-spaces", onClick = open) }
            }
            if (pushStatus != null) PushCard(pushStatus, onEnablePush)
            MenuGroup(null) {
                MenuRow(stringResource(R.string.account_change_password), icon = Icons.Outlined.Lock, hue = Hue.Green, chevron = true, tag = "account-change-password", onClick = actions.onChangePassword)
                if (onAddPasskey != null) { MenuDivider(); MenuRow(stringResource(R.string.passkey_add), icon = Icons.Outlined.Key, hue = Hue.Green, chevron = true, tag = "account-add-passkey", onClick = onAddPasskey) }
            }
            if (message != null) Text(message, style = OdType.callout, color = colors.fg3, modifier = Modifier.padding(horizontal = 20.dp).testTag("account-message"))
            MenuGroup(null) {
                if (active != null) MenuRow(stringResource(R.string.account_sign_out_of, active.displayName), icon = Icons.AutoMirrored.Outlined.Logout, tone = MenuTone.Danger, tag = "account-sign-out", onClick = { actions.onSignOut(active) })
                if (active != null && state.accounts.size > 1) MenuDivider()
                if (state.accounts.size > 1) MenuRow(stringResource(R.string.account_sign_out_all), icon = Icons.AutoMirrored.Outlined.Logout, tone = MenuTone.Danger, tag = "account-sign-out-all", onClick = actions.onSignOutAll)
            }
        }
    }
}

/** Says whether this phone gets notifications from the open account's server, and asks (once the person taps) when the system needs to. */
@Composable
private fun PushCard(status: PushManager.Status, onEnable: () -> Unit) {
    val colors = OpendeskTheme.colors
    MenuGroup(stringResource(R.string.push_card_title)) { Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (status) {
            PushManager.Status.Enabled -> Text(stringResource(R.string.push_on), style = OdType.callout, color = colors.fg, modifier = Modifier.testTag("push-on"))
            PushManager.Status.NeedsPermission -> {
                Text(stringResource(R.string.push_needs_permission), style = OdType.callout, color = colors.fg)
                TextLink(stringResource(R.string.push_turn_on), onEnable, tag = "push-enable")
            }
            PushManager.Status.Off -> Text(stringResource(R.string.push_off), style = OdType.callout, color = colors.fg3, modifier = Modifier.testTag("push-off"))
            PushManager.Status.Unconfigured -> Text(stringResource(R.string.push_unconfigured), style = OdType.callout, color = colors.fg3, modifier = Modifier.testTag("push-unconfigured"))
        }
    } }
}

internal fun initials(account: DeviceAccount): String =
    account.displayName.split(' ', '@', '.').filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }

/** An in-app confirmation (never a system alert): a title, what will happen, and the two answers, in a sheet. */
@Composable
fun ConfirmDialog(title: String, body: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    de.swovo.opendesk.ui.components.ConfirmDialog(title, body, confirmLabel, onConfirm, onDismiss, destructive = true)
}
