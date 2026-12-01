package de.swovo.opendesk.ui.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import de.swovo.opendesk.core.net.UserFacing
import de.swovo.opendesk.core.session.PasskeyResult
import de.swovo.opendesk.core.session.Passkeys
import de.swovo.opendesk.core.session.SessionStore
import de.swovo.opendesk.core.stores.AccountStore
import de.swovo.opendesk.core.stores.ReauthStep
import de.swovo.opendesk.ui.auth.HumanCheck

private class PasskeyFailure(message: String) : Exception(message), UserFacing

/**
 * The one "sign in again" prompt for the open account: shown whichever page raised it, dropped when the account changes, never storing what was
 * typed. The password, or a passkey where this server supports them, and the code when the account has two-factor.
 */
@Composable
fun ReauthHost(accounts: AccountStore, session: SessionStore, humanCheck: HumanCheck, passkeys: Passkeys?) {
    val state by session.state.collectAsState()
    val prompt by accounts.reauthPrompt.collectAsState()
    // While this host is composed a prompt can be answered; when the last one leaves, a prompt nobody can show is denied (and the store that waits for it is released).
    androidx.compose.runtime.DisposableEffect(accounts) { accounts.hostAttached(); onDispose { accounts.hostDetached() } }
    LaunchedEffect(state.activeAccountId, state.workspace?.id) { accounts.dropStalePrompt() }
    val current = prompt ?: return
    val canPasskey = passkeys != null && state.authConfig?.passkeys == true && state.instance.passkeysSupported
    ReauthDialog(
        needsMfa = current.needsMfa, siteKey = state.authConfig?.turnstileSiteKey, appOrigin = state.instance.appOrigin.toString().trimEnd('/'), humanCheck = humanCheck,
        onPassword = { password, token -> accounts.reauthenticate(password, token) },
        onCode = { token, code -> accounts.reauthenticateWithCode(token, code) },
        // The retry runs in the container's scope: leaving this screen cannot cancel the change that waited for the sign-in.
        onDone = { accounts.finishReauth() },
        onDismiss = { accounts.dismissReauth() },
        // Typing in the prompt is activity: the time it may stay up counts from the last of it.
        onActivity = accounts::promptActivity,
        onPasskey = if (canPasskey) ({
            val system = passkeys!!
            // The system's sheet can stay open a while: the prompt does not expire under it.
            accounts.working {
                val begin = accounts.beginPasskeyReauth()
                when (val result = system.assert(begin.options, state.instance.appOrigin.host)) {
                    is PasskeyResult.Ok -> accounts.reauthenticateWithPasskey(begin.passkeyToken, result.credential)
                    PasskeyResult.Cancelled -> ReauthStep.Cancelled
                    is PasskeyResult.Failed -> throw PasskeyFailure(result.reason.message)
                }
            }
        }) else null,
    )
}
