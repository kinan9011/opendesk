package de.swovo.opendesk.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.stores.ReauthStep
import de.swovo.opendesk.core.support.Secret
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.HumanCheck
import de.swovo.opendesk.ui.auth.HumanCheckArea
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberHumanCheck
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.components.OdSheet
import de.swovo.opendesk.ui.components.Panel
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.OdType
import kotlinx.coroutines.launch

/** The length the server accepts for a new password (`auth.CheckPassword`); the server's own refusal text is shown for anything else. */
const val PASSWORD_MIN = 12
const val PASSWORD_MAX = 128

fun passwordLengthOk(password: String) = password.length in PASSWORD_MIN..PASSWORD_MAX

/** A form on a white panel; the dialogs below put it in a sheet, tests and other hosts use it as is. */
@Composable
private fun FormPanel(content: @Composable () -> Unit) {
    Panel(Modifier.padding(horizontal = 16.dp)) {
        Column(Modifier.fillMaxWidth().padding(20.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
    }
}

@Composable
fun ChangePasswordDialog(required: Boolean, onSave: suspend (current: String, new: String) -> Unit, onDismiss: () -> Unit) {
    OdSheet(onDismiss) { Box(Modifier.padding(bottom = 16.dp)) { ChangePasswordForm(required, onSave, onDismiss) } }
}

/** Change password: the current one and a new one. Other devices are signed out by the server. */
@Composable
fun ChangePasswordForm(
    required: Boolean,
    onSave: suspend (current: String, new: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var tooShort by remember { mutableStateOf(false) }
    val submit = rememberSubmit()

    fun save() {
        if (current.isEmpty() || next.isEmpty() || submit.busy) return
        if (!passwordLengthOk(next)) { tooShort = true; return }
        tooShort = false
        scope.launch { submit.run { onSave(current, next); onDismiss() } }
    }

    FormPanel {
        Text(stringResource(if (required) R.string.password_required_title else R.string.password_title), style = OdType.title, color = OpendeskTheme.colors.fg, modifier = Modifier.semantics { heading() })
        if (required) Text(stringResource(R.string.password_required_body), style = OdType.callout, color = OpendeskTheme.colors.fg3)
        OdTextField(stringResource(R.string.password_current), current, { current = it }, FieldKind.Password, tag = "current-password")
        OdTextField(stringResource(R.string.password_new), next, { next = it; tooShort = false }, FieldKind.NewPassword, imeAction = ImeAction.Done, onImeAction = ::save, tag = "new-password")
        Text(stringResource(R.string.password_hint), style = OdType.footnote, color = OpendeskTheme.colors.fg3)
        if (tooShort) ErrorText(stringResource(R.string.password_length))
        submit.error?.let { ErrorText(it) }
        PrimaryButton(stringResource(R.string.password_save), ::save, enabled = current.isNotEmpty() && next.isNotEmpty(), busy = submit.busy, tag = "password-save")
        TextLink(stringResource(if (required) R.string.action_later else R.string.action_cancel), onDismiss, tag = "password-cancel")
    }
}

@Composable
fun ReauthDialog(
    needsMfa: Boolean,
    siteKey: String?,
    appOrigin: String,
    humanCheck: HumanCheck,
    onPassword: suspend (password: String, humanToken: String?) -> ReauthStep,
    onCode: suspend (token: Secret, code: String) -> Unit,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
    onPasskey: (suspend () -> ReauthStep)? = null,
    onActivity: () -> Unit = {},
) {
    OdSheet(onDismiss) { Box(Modifier.padding(bottom = 16.dp)) { ReauthForm(needsMfa, siteKey, appOrigin, humanCheck, onPassword, onCode, onDone, onDismiss, onPasskey, onActivity) } }
}

/** Signing in again for a change that needs a recent sign-in: the password, then a code when the account has two-factor. */
@Composable
fun ReauthForm(
    needsMfa: Boolean,
    siteKey: String?,
    appOrigin: String,
    humanCheck: HumanCheck,
    onPassword: suspend (password: String, humanToken: String?) -> ReauthStep,
    onCode: suspend (token: Secret, code: String) -> Unit,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
    onPasskey: (suspend () -> ReauthStep)? = null,
    /** The person is typing in the prompt: told to the store, which then lets the prompt stay up for its time from here. */
    onActivity: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var token by remember { mutableStateOf<Secret?>(null) }
    val submit = rememberSubmit()
    val check = rememberHumanCheck()
    val askCode = token != null
    val ready = if (askCode) code.isNotBlank() else password.isNotEmpty() && (siteKey.isNullOrEmpty() || check.token != null)

    fun go() {
        if (!ready || submit.busy) return
        val human = check.token
        scope.launch {
            submit.run {
                val pending = token
                if (pending == null) {
                    when (val step = onPassword(password, human)) {
                        ReauthStep.Done -> onDone()
                        ReauthStep.Cancelled -> Unit
                        is ReauthStep.Code -> token = step.token
                    }
                } else {
                    onCode(pending, code)
                    onDone()
                }
            }
            check.consume()
        }
    }

    fun passkey() {
        val run = onPasskey ?: return
        if (submit.busy) return
        scope.launch {
            submit.run {
                when (val step = run()) {
                    ReauthStep.Done -> onDone()
                    ReauthStep.Cancelled -> Unit
                    is ReauthStep.Code -> token = step.token
                }
            }
        }
    }

    FormPanel {
        Text(stringResource(R.string.reauth_title), style = OdType.title, color = OpendeskTheme.colors.fg, modifier = Modifier.semantics { heading() })
        Text(stringResource(if (askCode) R.string.reauth_body_code else R.string.reauth_body), style = OdType.callout, color = OpendeskTheme.colors.fg3)
        if (askCode) {
            OdTextField(stringResource(R.string.mfa_code), code, { code = it; onActivity() }, FieldKind.OneTimeCode, imeAction = ImeAction.Go, onImeAction = ::go, tag = "reauth-code")
        } else {
            OdTextField(stringResource(R.string.auth_password), password, { password = it; onActivity() }, FieldKind.Password, imeAction = ImeAction.Go, onImeAction = ::go, tag = "reauth-password")
            HumanCheckArea(siteKey, appOrigin, check, humanCheck)
        }
        submit.error?.let { ErrorText(it) }
        PrimaryButton(stringResource(R.string.reauth_continue), ::go, enabled = ready, busy = submit.busy, tag = "reauth-continue")
        if (onPasskey != null && !askCode) TextLink("Use a passkey", ::passkey, tag = "reauth-passkey")
        TextLink(stringResource(R.string.action_cancel), onDismiss, tag = "reauth-cancel")
    }
}

