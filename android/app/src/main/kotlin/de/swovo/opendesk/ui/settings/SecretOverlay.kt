package de.swovo.opendesk.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.ConfirmContent
import de.swovo.opendesk.ui.theme.OpendeskTheme
import java.util.WeakHashMap

/**
 * The window flag that keeps a screen out of screenshots, screen recordings and the recents thumbnail. Counted per activity, so two things that
 * need it keep it until the last one leaves.
 */
object SecureWindow {
    private val counts = WeakHashMap<Activity, Int>()

    @Synchronized fun acquire(activity: Activity) {
        val n = (counts[activity] ?: 0) + 1
        counts[activity] = n
        if (n == 1) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(false)
        }
    }

    @Synchronized fun release(activity: Activity) {
        val n = (counts[activity] ?: 0) - 1
        if (n > 0) { counts[activity] = n; return }
        counts.remove(activity)
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(true)
    }

    fun count(activity: Activity): Int = synchronized(this) { counts[activity] ?: 0 }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** What the person is shown, once: the values, a copy button for each, and Done (which asks first, since it cannot be read again). */
@Composable
fun SecretContent(
    shown: SecretPresenter.Shown,
    onCopy: (Int) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    onCopyAll: () -> Unit = {},
    codeState: SecretPresenter.CodeState = SecretPresenter.CodeState(),
    onSubmitCode: (String) -> Unit = {},
) {
    val colors = OpendeskTheme.colors
    var confirming by remember { mutableStateOf(false) }
    BackHandler(enabled = true) { if (shown.needsSavedConfirm) confirming = true else onDone() }
    // The overlay takes every touch: nothing under it can be reached while a secret is up.
    Surface(modifier.fillMaxSize().testTag("secret-overlay").pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }, color = colors.surface) {
        Column(Modifier.safeDrawingPadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(shown.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("secret-title"))
                val note = if (shown.kind == SecretPresenter.Kind.PhoneWebhookUrl) "Copy it into the provider's settings. You can show it again from the phone page." else "This is shown once. Copy it somewhere safe now: it can't be shown again."
                Text(note, style = MaterialTheme.typography.bodyMedium, color = colors.fg3, modifier = Modifier.testTag("secret-note"))
                shown.qr?.let { QrCode(it.reveal(), "QR code for your authenticator app", Modifier.size(220.dp).testTag("secret-qr")) }
                shown.items.forEachIndexed { index, item ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.label, style = MaterialTheme.typography.labelMedium, color = colors.fg3)
                        Text(item.value.reveal(), style = MaterialTheme.typography.bodyLarge.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), modifier = Modifier.testTag("secret-value-$index"))
                        SecondaryButton("Copy", { onCopy(index) }, tag = "secret-copy-$index")
                    }
                }
                if (shown.kind == SecretPresenter.Kind.RecoveryCodes && shown.items.size > 1) SecondaryButton("Copy all", onCopyAll, tag = "secret-copy-all")
                shown.codeEntry?.let { entry ->
                    var code by remember { mutableStateOf("") }
                    // The request runs in the container's scope (the presenter's): this screen only asks and shows the answer.
                    OdTextField(entry.label, code, { code = it }, FieldKind.OneTimeCode, tag = "secret-code")
                    codeState.problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.dangerFg, modifier = Modifier.testTag("secret-code-error")) }
                    PrimaryButton("Turn on", { if (!codeState.busy && code.isNotBlank()) onSubmitCode(code) }, enabled = code.isNotBlank(), busy = codeState.busy, tag = "secret-code-submit")
                }
                if (confirming) {
                    ConfirmContent(
                        "Have you saved it?", "Once you close this, it can't be shown again.", "I saved it", { confirming = false; onDone() }, { confirming = false },
                        cancel = "Show it again",
                    )
                } else {
                    if (shown.codeEntry != null) SecondaryButton("Cancel setup", onDone, tag = "secret-done")
                    else PrimaryButton("Done", { if (shown.needsSavedConfirm) confirming = true else onDone() }, tag = "secret-done")
                }
            }
        }
    }
}

/** The overlay at the root of the app: full screen, above everything, in the activity's own window, which is flagged secure while it is up. */
@Composable
fun SecretOverlay(presenter: SecretPresenter, modifier: Modifier = Modifier) {
    val shown by presenter.shown.collectAsState()
    val codeState by presenter.codeState.collectAsState()
    val current = shown ?: return
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity) {
        activity?.let(SecureWindow::acquire)
        onDispose { activity?.let(SecureWindow::release) }
    }
    // A new secret (the recovery codes after the seed) starts with fresh local state.
    androidx.compose.runtime.key(current) { SecretContent(current, onCopy = presenter::copy, onDone = presenter::dismiss, modifier = modifier, onCopyAll = presenter::copyAll, codeState = codeState, onSubmitCode = presenter::submitCode) }
}
