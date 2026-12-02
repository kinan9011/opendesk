package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.core.model.Passkey
import de.swovo.opendesk.core.model.SessionInfo
import de.swovo.opendesk.core.net.UserFacing
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.stores.settings.SecurityState
import de.swovo.opendesk.ui.account.ChangePasswordForm
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/** A message written for a person, thrown so a form's own submit state shows it. */
class UiMessage(message: String) : Exception(message), UserFacing

/** What the security page can do; each returns the person-facing error line, or null when it worked. */
class SecurityActions(
    val changePassword: suspend (current: String, new: String) -> String?,
    val beginTotp: suspend () -> String?,
    val disableTotp: suspend (code: String) -> String?,
    val addPasskey: suspend (name: String?) -> String?,
    val renamePasskey: suspend (id: String, name: String) -> String?,
    val deletePasskey: suspend (id: String) -> String?,
    val revoke: suspend (id: String) -> String?,
    val revokeOthers: suspend () -> String?,
    val deleteAccount: suspend (password: String, code: String) -> String?,
)

private sealed interface Sheet {
    data object Password : Sheet
    data object TotpOff : Sheet
    data object NewPasskey : Sheet
    data class RenamePasskey(val passkey: Passkey) : Sheet
    data class DeletePasskey(val passkey: Passkey) : Sheet
    data class Revoke(val session: SessionInfo) : Sheet
    data object RevokeOthers : Sheet
    data object DeleteAccount : Sheet
}

private fun clientLabel(client: String?) = when (client) { "ios" -> "iPhone app"; "android" -> "Android app"; "desktop" -> "Desktop app"; "web" -> "Browser"; else -> "Device" }

/** Password, two-factor, passkeys, sessions and deleting the account: the person's own, on one page. */
@Composable
fun SecurityPage(
    state: SecurityState,
    totpOn: Boolean,
    canAddPasskey: Boolean,
    accountEmail: String,
    ownedWorkspaces: List<String>,
    actions: SecurityActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val colors = OpendeskTheme.colors

    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }

    SettingsPageScaffold("Security", modifier, onBack) {
        notice?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.dangerFg, modifier = Modifier.testTag("security-notice")) }
        SettingsSection("Password", footer = "Changing it signs your other devices out.") {
            SettingsRow("Change password", tag = "security-password") { sheet = Sheet.Password }
        }
        SettingsSection("Two-factor authentication", footer = "An authenticator app gives you a code to enter after your password.") {
            if (totpOn) {
                SettingsRow("Authenticator app", subtitle = "On. You're asked for a code when you sign in.", tag = "security-totp-on")
                SettingsRow("Turn off two-factor", tag = "security-totp-off") { sheet = Sheet.TotpOff }
            } else {
                SettingsRow("Authenticator app", subtitle = "Off", tag = "security-totp-state")
                SettingsRow("Turn on two-factor", tag = "security-totp-begin") { run { actions.beginTotp() } }
            }
        }
        if (canAddPasskey || state.passkeys.isNotEmpty()) {
            SettingsSection("Passkeys", footer = "Sign in with your fingerprint, face or screen lock.") {
                state.passkeysError?.let { ErrorText(it) }
                state.passkeys.forEach { p ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            SettingsRow(PlainText.clean(p.name, 80).ifEmpty { "Passkey" }, subtitle = listOfNotNull("Added ${p.createdAt.orEmpty().take(10)}", p.lastUsedAt?.let { "Used ${it.take(10)}" }, if (p.backedUp) "Backed up" else null).joinToString(" · "), tag = "passkey-${p.id}")
                        }
                        TextLink("Rename", { sheet = Sheet.RenamePasskey(p) }, tag = "passkey-rename-${p.id}")
                        TextLink("Remove", { sheet = Sheet.DeletePasskey(p) }, tag = "passkey-delete-${p.id}")
                    }
                }
                if (canAddPasskey) SettingsRow("Add a passkey", tag = "security-passkey-add") { sheet = Sheet.NewPasskey }
            }
        }
        SettingsSection("Signed in on", footer = "Signing a device out ends its session at once.") {
            state.sessionsError?.let { ErrorText(it) }
            state.sessions.forEach { s ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        SettingsRow(
                            clientLabel(s.client) + if (s.current == true) " (this device)" else "",
                            subtitle = listOfNotNull(PlainText.clean(s.userAgent, 60).ifEmpty { null }, PlainText.clean(s.ip, 45).ifEmpty { null }, s.lastUsedAt?.let { "Last used ${it.take(10)}" }).joinToString(" · "),
                            tag = "session-${s.id}",
                        )
                    }
                    if (s.current != true) TextLink("Sign out", { sheet = Sheet.Revoke(s) }, tag = "session-revoke-${s.id}")
                }
            }
            if (state.sessions.any { it.current != true }) SettingsRow("Sign out all other devices", tag = "security-revoke-others") { sheet = Sheet.RevokeOthers }
        }
        SettingsSection("Delete account", footer = "This can't be undone.") {
            SettingsRow("Delete my account", tag = "security-delete-account") { sheet = Sheet.DeleteAccount }
        }
    }

    val close = { sheet = null }
    when (val s = sheet) {
        null -> Unit
        Sheet.Password -> Dialog(onDismissRequest = close) {
            ChangePasswordForm(required = false, onSave = { c, n -> actions.changePassword(c, n)?.let { throw UiMessage(it) } }, onDismiss = close)
        }
        Sheet.TotpOff -> Dialog(onDismissRequest = close) { CodeForm("Turn off two-factor", "Code or recovery code", "Turn off", { actions.disableTotp(it) }, close) }
        Sheet.NewPasskey -> Dialog(onDismissRequest = close) { NameForm("Add a passkey", "Name", "Add", "", { n -> actions.addPasskey(n) }, close) }
        is Sheet.RenamePasskey -> Dialog(onDismissRequest = close) { NameForm("Rename passkey", "Name", "Save", s.passkey.name, { n -> actions.renamePasskey(s.passkey.id, n.orEmpty()) }, close) }
        is Sheet.DeletePasskey -> Dialog(onDismissRequest = close) {
            ConfirmPlanContent(ConfirmPlan("Remove this passkey?", listOf("The passkey “${PlainText.clean(s.passkey.name, 60)}”, so it can't sign you in any more"), "Remove"), { close(); run { actions.deletePasskey(s.passkey.id) } }, close)
        }
        is Sheet.Revoke -> Dialog(onDismissRequest = close) {
            ConfirmPlanContent(ConfirmPlan("Sign this device out?", listOf("The session of this ${clientLabel(s.session.client).lowercase()}"), "Sign out"), { close(); run { actions.revoke(s.session.id) } }, close)
        }
        Sheet.RevokeOthers -> Dialog(onDismissRequest = close) {
            ConfirmPlanContent(ConfirmPlan("Sign out all other devices?", listOf("${state.sessions.count { it.current != true }} other sessions"), "Sign them out"), { close(); run { actions.revokeOthers() } }, close)
        }
        Sheet.DeleteAccount -> Dialog(onDismissRequest = close) { DeleteAccountForm(accountEmail, ownedWorkspaces, totpOn, actions.deleteAccount, close) }
    }
}

/** One code (a six digit code or a recovery code), typed and sent; the field is plain state, never saved. */
@Composable
internal fun CodeForm(title: String, label: String, confirm: String, onSubmit: suspend (String) -> String?, onClose: () -> Unit) {
    var code by remember { mutableStateOf("") }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.Radius.Panel), color = OpendeskTheme.colors.raised) {
        Column(Modifier.fillMaxWidth().padding16(), Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            OdTextField(label, code, { code = it }, FieldKind.OneTimeCode, tag = "code-field")
            submit.error?.let { ErrorText(it) }
            PrimaryButton(confirm, { scope.launch { submit.run { onSubmit(code)?.let { throw UiMessage(it) }; onClose() } } }, enabled = code.isNotBlank(), busy = submit.busy, tag = "code-submit")
            TextLink("Cancel", onClose, tag = "code-cancel")
        }
    }
}

@Composable
internal fun NameForm(title: String, label: String, confirm: String, initial: String, onSubmit: suspend (String?) -> String?, onClose: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.Radius.Panel), color = OpendeskTheme.colors.raised) {
        Column(Modifier.fillMaxWidth().padding16(), Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            OdTextField(label, name, { name = it }, FieldKind.Name, tag = "name-field")
            submit.error?.let { ErrorText(it) }
            PrimaryButton(confirm, { scope.launch { submit.run { onSubmit(name.trim().ifEmpty { null })?.let { throw UiMessage(it) }; onClose() } } }, busy = submit.busy, tag = "name-submit")
            TextLink("Cancel", onClose, tag = "name-cancel")
        }
    }
}

/** Delete the account: what goes (the account and the workspaces it solely owns, named), the password when it has one, the code when two-factor is on, and the email typed to confirm. */
@Composable
internal fun DeleteAccountForm(email: String, owned: List<String>, totpOn: Boolean, onDelete: suspend (password: String, code: String) -> String?, onClose: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    val plan = ConfirmPlan("Delete your account?", listOf("Your account and your sign-ins") + owned.map { "The workspace “${PlainText.clean(it, 60)}”, if nobody else is in it" }, "Delete my account", typed = email, typedLabel = "Type your email to confirm")
    androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("delete-account")) {
        Column(Modifier.fillMaxWidth().padding16(), Arrangement.spacedBy(12.dp)) {
            Text(plan.title, style = MaterialTheme.typography.titleMedium)
            Text("This will remove:", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
            plan.willRemove.forEachIndexed { i, line -> Text("• $line", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("delete-line-$i")) }
            OdTextField("Password (if your account has one)", password, { password = it }, FieldKind.Password, tag = "delete-password")
            if (totpOn) OdTextField("Two-factor code", code, { code = it }, FieldKind.OneTimeCode, tag = "delete-code")
            OdTextField(plan.typedLabel, typed, { typed = it }, FieldKind.Address, tag = "delete-typed")
            submit.error?.let { ErrorText(it) }
            PrimaryButton(plan.confirmLabel, { scope.launch { submit.run { onDelete(password, code)?.let { throw UiMessage(it) }; onClose() } } }, enabled = plan.typedOk(typed) && (!totpOn || code.isNotBlank()), busy = submit.busy, tag = "delete-submit")
            TextLink("Cancel", onClose, tag = "delete-cancel")
        }
    }
}

private fun Modifier.padding16() = this.then(Modifier.padding(20.dp))
