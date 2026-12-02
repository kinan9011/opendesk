package de.swovo.opendesk.ui.account

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Workspaces
import de.swovo.opendesk.ui.components.MenuDivider
import de.swovo.opendesk.ui.components.MenuGroup
import de.swovo.opendesk.ui.components.MenuItems
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.MenuTone
import de.swovo.opendesk.ui.components.PageHeader
import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.push.PushManager
import de.swovo.opendesk.core.session.AccountKeyring
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.session.SessionState
import de.swovo.opendesk.ui.auth.TextLink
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
    val others = state.accounts.filter { it.id != state.activeAccountId }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PageHeader(stringResource(R.string.account_title))
            if (active != null) MenuGroup(null) { AccountRow(active, selected = true, tag = "account-active", onClick = null) }
            if (others.isNotEmpty()) MenuGroup(stringResource(R.string.account_others)) {
                MenuItems(others) { account ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { AccountRow(account, selected = false, tag = "account-${account.userId}", onClick = { actions.onSwitch(account) }) }
                        TextLink(stringResource(R.string.account_sign_out), { actions.onSignOut(account) }, modifier = Modifier.padding(end = 8.dp), tag = "sign-out-${account.userId}")
                    }
                }
            }
            val full = state.accounts.size >= AccountKeyring.MAX_ACCOUNTS
            MenuGroup(null, footer = if (full) stringResource(R.string.account_add_full, AccountKeyring.MAX_ACCOUNTS) else null, footerTag = "account-full") {
                MenuRow(stringResource(R.string.account_add), icon = Icons.Outlined.Add, tag = "account-add", onClick = { if (!full) actions.onAdd() })
                actions.onSpaces?.let { MenuDivider(); MenuRow(stringResource(R.string.nav_spaces), icon = Icons.Outlined.Workspaces, chevron = true, tag = "account-spaces", onClick = it) }
            }
            if (pushStatus != null) PushCard(pushStatus, onEnablePush)
            MenuGroup(null) {
                MenuRow(stringResource(R.string.account_change_password), icon = Icons.Outlined.Lock, chevron = true, tag = "account-change-password", onClick = actions.onChangePassword)
                if (onAddPasskey != null) { MenuDivider(); MenuRow(stringResource(R.string.passkey_add), icon = Icons.Outlined.Key, chevron = true, tag = "account-add-passkey", onClick = onAddPasskey) }
            }
            if (message != null) Text(message, style = MaterialTheme.typography.bodyMedium, color = colors.fg3, modifier = Modifier.padding(horizontal = 20.dp).testTag("account-message"))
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
            PushManager.Status.Enabled -> Text(stringResource(R.string.push_on), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("push-on"))
            PushManager.Status.NeedsPermission -> {
                Text(stringResource(R.string.push_needs_permission), style = MaterialTheme.typography.bodyMedium)
                TextLink(stringResource(R.string.push_turn_on), onEnable, tag = "push-enable")
            }
            PushManager.Status.Off -> Text(stringResource(R.string.push_off), style = MaterialTheme.typography.bodyMedium, color = colors.fg3, modifier = Modifier.testTag("push-off"))
            PushManager.Status.Unconfigured -> Text(stringResource(R.string.push_unconfigured), style = MaterialTheme.typography.bodyMedium, color = colors.fg3, modifier = Modifier.testTag("push-unconfigured"))
        }
    } }
}

@Composable
private fun AccountRow(account: DeviceAccount, selected: Boolean, tag: String, onClick: (() -> Unit)?) {
    val colors = OpendeskTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .then(if (onClick != null) Modifier.tap(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(if (selected) colors.inverse else colors.active), contentAlignment = Alignment.Center) {
            Text(initials(account), color = if (selected) colors.inverseFg else colors.fg2, style = MaterialTheme.typography.labelLarge)
        }
        Column(Modifier.weight(1f)) {
            Text(account.displayName, style = MaterialTheme.typography.bodyLarge)
            Text(account.email + "  ·  " + hostOf(account), style = MaterialTheme.typography.bodySmall, color = colors.fg3)
        }
    }
}

internal fun initials(account: DeviceAccount): String =
    account.displayName.split(' ', '@', '.').filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }

private fun hostOf(account: DeviceAccount) = account.instance.displayHost

/** An in-app confirmation (never a system alert): a title, what will happen, and the two answers. */
@Composable
fun ConfirmDialog(title: String, body: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onConfirm, modifier = Modifier.testTag("confirm")) { Text(confirmLabel) } },
        dismissButton = { TextButton(onDismiss, modifier = Modifier.testTag("cancel")) { Text(stringResource(R.string.action_cancel)) } },
        containerColor = OpendeskTheme.colors.raised,
    )
}
