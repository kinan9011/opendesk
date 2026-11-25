package de.swovo.opendesk.ui.account

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.swovo.opendesk.R
import de.swovo.opendesk.core.push.PushManager
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.session.AuthActions
import de.swovo.opendesk.core.session.PasskeyResult
import de.swovo.opendesk.core.session.Passkeys
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.session.SessionStore
import de.swovo.opendesk.core.stores.AccountStore
import de.swovo.opendesk.ui.auth.AuthHost
import de.swovo.opendesk.ui.auth.HumanCheck
import kotlinx.coroutines.launch

/**
 * The account section of the app: the panel, and the sheets it opens (add an account, change
 * password, confirm signing out, sign in again for a protected change). Holds only open/closed
 * flags in plain state; nothing typed or secret is saved.
 */
@Composable
fun AccountScreen(
    session: SessionStore,
    accounts: AccountStore,
    newSignIn: () -> AuthActions,
    humanCheck: HumanCheck,
    modifier: Modifier = Modifier,
    onOpenBrowser: (String) -> Unit = {},
    push: PushManager? = null,
    onEnablePush: () -> Unit = {},
    passkeys: Passkeys? = null,
    deviceName: String = "",
    onSpaces: (() -> Unit)? = null,
) {
    val state by session.state.collectAsState()
    val reauth by accounts.reauthPrompt.collectAsState()
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var changingPassword by remember { mutableStateOf(false) }
    var signOutOf by remember { mutableStateOf<DeviceAccount?>(null) }
    var signOutAll by remember { mutableStateOf(false) }

    val pushStatus = push?.status?.collectAsState()?.value
    var message by remember { mutableStateOf<String?>(null) }
    val canAddPasskey = passkeys != null && state.authConfig?.passkeys == true && state.instance.passkeysSupported
    val added = stringResource(R.string.passkey_added)
    AccountPanel(
        state, modifier = modifier, pushStatus = pushStatus, onEnablePush = onEnablePush, message = message,
        onAddPasskey = if (canAddPasskey) ({
            val system = passkeys!!
            scope.launch {
                try {
                    accounts.withReauth {
                        val begin = accounts.beginPasskey()
                        when (val result = system.register(begin.options, state.instance.appOrigin.host)) {
                            is PasskeyResult.Ok -> { accounts.finishPasskey(begin.passkeyToken, result.credential, deviceName.ifBlank { null }); message = added }
                            PasskeyResult.Cancelled -> Unit
                            is PasskeyResult.Failed -> message = result.reason.message
                        }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    message = failure.userMessage
                }
            }
        }) else null,
        actions = AccountPanelActions(
            onSwitch = { account -> scope.launch { session.switchAccount(account.id) } },
            onAdd = { adding = true },
            onChangePassword = { changingPassword = true },
            onSignOut = { signOutOf = it },
            onSignOutAll = { signOutAll = true },
            onSpaces = onSpaces,
        ),
    )

    if (adding) {
        val flow = remember { newSignIn() }
        Dialog(onDismissRequest = { adding = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = de.swovo.opendesk.ui.theme.OpendeskTheme.colors.surface) {
                AuthHost(flow, humanCheck, adding = true, onClose = { adding = false }, onSignedIn = { adding = false }, onOpenBrowser = onOpenBrowser, passkeys = passkeys)
            }
        }
    }
    if (changingPassword || state.passwordChangeRequested) {
        ChangePasswordDialog(
            required = state.passwordChangeRequested && !changingPassword,
            onSave = { current, new -> accounts.changePassword(current, new) },
            onDismiss = { changingPassword = false; session.passwordChanged() },
        )
    }
    signOutOf?.let { account ->
        ConfirmDialog(
            stringResource(R.string.account_sign_out_title, account.displayName), stringResource(R.string.account_sign_out_body), stringResource(R.string.account_sign_out),
            onConfirm = { signOutOf = null; scope.launch { session.signOut(account) } }, onDismiss = { signOutOf = null },
        )
    }
    if (signOutAll) {
        ConfirmDialog(
            stringResource(R.string.account_sign_out_all_title), stringResource(R.string.account_sign_out_all_body), stringResource(R.string.account_sign_out_all),
            onConfirm = { signOutAll = false; scope.launch { session.signOutAll() } }, onDismiss = { signOutAll = false },
        )
    }
    reauth?.let { prompt ->
        ReauthDialog(
            needsMfa = prompt.needsMfa, siteKey = state.authConfig?.turnstileSiteKey, appOrigin = state.instance.appOrigin.toString().trimEnd('/'), humanCheck = humanCheck,
            onPassword = { password, token -> accounts.reauthenticate(password, token) },
            onCode = { token, code -> accounts.reauthenticateWithCode(token, code) },
            onDone = { scope.launch { accounts.retryAfterReauth() } },
            onDismiss = { accounts.dismissReauth() },
        )
    }
}
