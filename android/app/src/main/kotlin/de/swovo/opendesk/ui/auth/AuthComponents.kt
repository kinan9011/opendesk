package de.swovo.opendesk.ui.auth

import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** What a field holds, which decides its keyboard, its autofill hint and whether it hides what is typed. */
enum class FieldKind { Email, Password, NewPassword, Name, OneTimeCode, RecoveryCode, Address, Number, Decimal }

fun keyboardTypeFor(kind: FieldKind): KeyboardType = when (kind) {
    FieldKind.Email -> KeyboardType.Email
    FieldKind.Password, FieldKind.NewPassword -> KeyboardType.Password
    FieldKind.OneTimeCode -> KeyboardType.NumberPassword
    FieldKind.Address -> KeyboardType.Uri
    FieldKind.Number -> KeyboardType.Number
    FieldKind.Decimal -> KeyboardType.Decimal
    FieldKind.Name, FieldKind.RecoveryCode -> KeyboardType.Text
}

/** The autofill hints a field declares (a password manager fills `Username` and `Password`, an SMS or app code fills `SmsOtpCode`). */
fun contentTypeFor(kind: FieldKind): ContentType? = when (kind) {
    FieldKind.Email -> ContentType.Username + ContentType.EmailAddress
    FieldKind.Password -> ContentType.Password
    FieldKind.NewPassword -> ContentType.NewPassword
    FieldKind.Name -> ContentType.PersonFullName
    FieldKind.OneTimeCode -> ContentType.SmsOtpCode
    FieldKind.RecoveryCode, FieldKind.Address, FieldKind.Number, FieldKind.Decimal -> null
}

fun isSecret(kind: FieldKind) = kind == FieldKind.Password || kind == FieldKind.NewPassword || kind == FieldKind.RecoveryCode

/** A single-line field in the app's look. The value is plain `remember` state of the caller, never saved. */
@Composable
fun OdTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    kind: FieldKind,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    imeAction: ImeAction = ImeAction.Next,
    onImeAction: () -> Unit = {},
    enabled: Boolean = true,
    tag: String? = null,
) {
    val colors = OpendeskTheme.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = colors.fg3) } },
        singleLine = true,
        enabled = enabled,
        shape = RoundedCornerShape(Radius.Control),
        visualTransformation = if (isSecret(kind)) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardTypeFor(kind),
            imeAction = imeAction,
            capitalization = if (kind == FieldKind.Name) KeyboardCapitalization.Words else KeyboardCapitalization.None,
            autoCorrectEnabled = false,
        ),
        keyboardActions = KeyboardActions(onNext = { onImeAction() }, onDone = { onImeAction() }, onGo = { onImeAction() }, onSend = { onImeAction() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = colors.fg, unfocusedBorderColor = colors.lineStrong, focusedLabelColor = colors.fg2, unfocusedLabelColor = colors.fg3,
            cursorColor = colors.fg,
        ),
        modifier = modifier.fillMaxWidth()
            .then(contentTypeFor(kind)?.let { type -> Modifier.semantics { contentType = type } } ?: Modifier)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            // Where a keyboard scope listens (the settings, the wiki), typing in a field is never taken for a key.
            .trackTyping(),
    )
}

/** The ink primary button; busy shows a spinner and ignores taps. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false, tag: String? = null) {
    val colors = OpendeskTheme.colors
    Button(
        onClick = { if (!busy) onClick() },
        enabled = enabled && !busy,
        shape = RoundedCornerShape(Radius.Control),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.inverse, contentColor = colors.inverseFg,
            disabledContainerColor = colors.active, disabledContentColor = colors.fg4,
        ),
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
    ) {
        // A static mark: no endless animation in a form (it honours reduced motion, and a test can reach idle).
        Text(if (busy) "\u2026" else text)
    }
}

/** A quiet outlined button for the way in that is not the main one. */
@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, tag: String? = null) {
    val colors = OpendeskTheme.colors
    androidx.compose.material3.OutlinedButton(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(Radius.Control),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.lineStrong),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.fg),
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
    ) { Text(text) }
}

@Composable
fun TextLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = OpendeskTheme.colors.fg,
        modifier = modifier.heightIn(min = 40.dp).tap(onClick = onClick).padding(vertical = 8.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
    )
}

/** Where the settings screens take a person to turn two-factor on; null outside them. */
val LocalOpenSecurity = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
fun ErrorText(message: String, modifier: Modifier = Modifier) {
    Text(message, style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.dangerFg, modifier = modifier.semantics { liveRegion = LiveRegionMode.Assertive }.testTag("error"))
    // An action that needs a second factor the account does not have: the way to get one is one tap away.
    val open = LocalOpenSecurity.current
    if (open != null && message == de.swovo.opendesk.core.stores.TwoFactorNeeded.MESSAGE) TextLink("Open security", open, tag = "open-security")
}

/** A sign-in page: a centered column no wider than a phone form, scrolling above the keyboard. */
@Composable
fun AuthPage(title: String, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }.testTag("auth-title"))
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
            content()
        }
    }
}

/** The human check's state across one form: its token is used once, so a submit renews it. */
class HumanCheckState {
    var token by mutableStateOf<String?>(null)
    var attempt by mutableIntStateOf(0)
    var failed by mutableStateOf(false)

    fun consume() { token = null; failed = false; attempt++ }
}

@Composable
fun rememberHumanCheck(): HumanCheckState = remember { HumanCheckState() }

/** Renders the instance's challenge: Turnstile in production, anything a test supplies. */
typealias HumanCheck = @Composable (appOrigin: String, siteKey: String, onToken: (String) -> Unit, onError: () -> Unit) -> Unit

@Composable
fun HumanCheckArea(siteKey: String?, appOrigin: String, check: HumanCheckState, humanCheck: HumanCheck) {
    if (siteKey.isNullOrEmpty()) return
    Column(Modifier.fillMaxWidth().testTag("human-check"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        androidx.compose.runtime.key(check.attempt) {
            Box(Modifier.fillMaxWidth().heightIn(min = 72.dp)) {
                humanCheck(appOrigin, siteKey, { check.token = it; check.failed = false }, { check.failed = true })
            }
        }
        when {
            check.failed -> ErrorText(stringResource(R.string.auth_human_check_failed))
            check.token == null -> Text(stringResource(R.string.auth_human_check), style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
            else -> Text(stringResource(R.string.auth_human_check_done), style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.okText)
        }
    }
}

/** A multi-line text box (a greeting, instructions): plain `remember` state of the caller, never saved; typing in it is never taken for a key where a keyboard scope listens. */
@Composable
fun OdTextArea(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, tag: String? = null, minLines: Int = 3, maxLines: Int = 10, enabled: Boolean = true) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, minLines = minLines, maxLines = maxLines, enabled = enabled,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        modifier = modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier).trackTyping(),
    )
}
