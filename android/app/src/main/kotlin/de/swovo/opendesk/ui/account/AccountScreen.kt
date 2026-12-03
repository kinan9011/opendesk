package de.swovo.opendesk.ui.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import de.swovo.opendesk.R
import de.swovo.opendesk.core.push.PushManager
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.session.AuthActions
import de.swovo.opendesk.core.session.PasskeyResult
import de.swovo.opendesk.core.session.Passkeys
import de.swovo.opendesk.core.session.SessionStore
import de.swovo.opendesk.core.stores.AccountStore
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
    /** False where the settings host owns the one sign-in-again prompt. */
    showReauth: Boolean = true,
) {
    val state by session.state.collectAsState()
    val scope = rememberCoroutineScope()
    val flows = remember { AccountFlows() }
    var changingPassword by remember { mutableStateOf(false) }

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
            onAdd = { flows.adding = true },
            onChangePassword = { changingPassword = true },
            onSignOut = { flows.signOutOf = it },
            onSignOutAll = { flows.signOutAll = true },
            onSpaces = onSpaces,
        ),
    )

    AccountFlowSheets(flows, session, newSignIn, humanCheck, passkeys, onOpenBrowser)
    if (changingPassword || state.passwordChangeRequested) {
        ChangePasswordDialog(
            required = state.passwordChangeRequested && !changingPassword,
            onSave = { current, new -> accounts.changePassword(current, new) },
            onDismiss = { changingPassword = false; session.passwordChanged() },
        )
    }
    if (showReauth) ReauthHost(accounts, session, humanCheck, passkeys)
}
