package de.swovo.opendesk.ui.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.components.InkButton
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.Feel
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.animateOdColor
import de.swovo.opendesk.ui.theme.animateOdDp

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

/**
 * A single-line field in the iPhone's look (`ODTextField`): the label above in 13 Medium, then a 46 dp box with the surface for its
 * fill, a hairline border and a stronger 1.5 dp one while it has focus. The value is plain `remember` state of the caller, never saved.
 * The label and the box are one node for a screen reader: the label is the field's name, as with a Material outlined field.
 * A secret field has an eye at its end that shows what was typed and hides it again (the setting is not kept).
 */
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
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val secret = isSecret(kind)
    var revealed by remember { mutableStateOf(false) }
    FieldFrame(
        label, focused, enabled,
        modifier, height = 46.dp,
        field = (contentTypeFor(kind)?.let { type -> Modifier.semantics { contentType = type } } ?: Modifier).then(if (tag != null) Modifier.testTag(tag) else Modifier),
    ) { fieldModifier ->
      Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            textStyle = OdType.text(16f).copy(color = colors.fg),
            cursorBrush = SolidColor(colors.fg),
            visualTransformation = if (secret && !revealed) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardTypeFor(kind),
                imeAction = imeAction,
                capitalization = if (kind == FieldKind.Name) KeyboardCapitalization.Words else KeyboardCapitalization.None,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onNext = { onImeAction() }, onDone = { onImeAction() }, onGo = { onImeAction() }, onSend = { onImeAction() }),
            interactionSource = source,
            modifier = if (secret) fieldModifier.weight(1f) else fieldModifier,
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty() && placeholder != null) Text(placeholder, style = OdType.text(16f), color = colors.fg3, maxLines = 1)
                    inner()
                }
            },
        )
        if (secret) {
            val shown = stringResource(if (revealed) R.string.auth_hide_password else R.string.auth_show_password)
            Box(Modifier.tap(enabled = enabled, onClick = { revealed = !revealed }).semantics { contentDescription = shown }.testTag(if (tag != null) "$tag-reveal" else "reveal"), Alignment.Center) {
                Icon(if (revealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = null, tint = colors.fg3, modifier = Modifier.size(20.dp))
            }
        }
      }
    }
}

/** The label above a box in the field look: the surface, a hairline border (1.5 dp and stronger while focused), radius 10. A null [height] lets a text area grow. */
@Composable
private fun FieldFrame(label: String, focused: Boolean, enabled: Boolean, modifier: Modifier, height: Dp?, field: Modifier, content: @Composable (Modifier) -> Unit) {
    val colors = OpendeskTheme.colors
    val shape = RoundedCornerShape(OdRadius.Control)
    val edge by animateOdColor(if (focused) colors.lineStrong else colors.line, Feel.Fade, "field-edge")
    val width by animateOdDp(if (focused) 1.5.dp else 1.dp, Feel.Fade, "field-edge-width")
    Column(modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.6f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = OdType.text(13f, FontWeight.Medium), color = colors.fg2, modifier = Modifier.clearAndSetSemantics {})
        Box(
            Modifier.fillMaxWidth().then(if (height != null) Modifier.height(height) else Modifier.heightIn(min = 46.dp))
                .clip(shape).background(colors.surface).border(BorderStroke(width, edge), shape)
                .padding(horizontal = 13.dp, vertical = if (height != null) 0.dp else 12.dp),
            contentAlignment = if (height != null) Alignment.CenterStart else Alignment.TopStart,
        ) { content(field.fillMaxWidth().semantics { text = AnnotatedString(label) }.trackTyping()) }
    }
}

/** The ink primary button; busy shows a mark and ignores taps. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false, tag: String? = null) =
    InkButton(text, onClick, modifier, enabled = enabled, busy = busy, tag = tag)

/** A quiet outlined button for the way in that is not the main one. */
@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, tag: String? = null) =
    OutlineButton(text, onClick, modifier, enabled = enabled, tag = tag)

@Composable
fun TextLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    Text(
        text,
        style = OdType.text(14f, FontWeight.Medium),
        color = OpendeskTheme.colors.fg,
        modifier = modifier.heightIn(min = 40.dp).tap(onClick = onClick).padding(vertical = 8.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
    )
}

/** Where the settings screens take a person to turn two-factor on; null outside them. */
val LocalOpenSecurity = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
fun ErrorText(message: String, modifier: Modifier = Modifier) {
    Text(message, style = OdType.footnote, color = OpendeskTheme.colors.dangerFg, modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive }.testTag("error"))
    // An action that needs a second factor the account does not have: the way to get one is one tap away.
    val open = LocalOpenSecurity.current
    if (open != null && message == de.swovo.opendesk.core.stores.TwoFactorNeeded.MESSAGE) TextLink("Open security", open, tag = "open-security")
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

/** A multi-line text box (a greeting, instructions) in the same look as [OdTextField]: plain `remember` state of the caller, never saved; typing in it is never taken for a key where a keyboard scope listens. */
@Composable
fun OdTextArea(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, tag: String? = null, minLines: Int = 3, maxLines: Int = 10, enabled: Boolean = true) {
    val colors = OpendeskTheme.colors
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    FieldFrame(label, focused, enabled, modifier, height = null, field = if (tag != null) Modifier.testTag(tag) else Modifier) { fieldModifier ->
        BasicTextField(
            value = value, onValueChange = onChange, enabled = enabled, minLines = minLines, maxLines = maxLines,
            textStyle = OdType.text(16f).copy(color = colors.fg), cursorBrush = SolidColor(colors.fg),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), interactionSource = source,
            modifier = fieldModifier,
        )
    }
}
