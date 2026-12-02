package de.swovo.opendesk.ui.demo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.components.ConfirmDialog
import de.swovo.opendesk.ui.theme.OpendeskTheme

/**
 * The marker of the demo: a strip above the whole window, so every screen of the demo shows it and no screen can take it away.
 * "Exit demo" asks first, because leaving removes everything done in the demo. Outside the demo ([active] false) it draws nothing
 * and the content is exactly what it was.
 */
/** Asks to leave the demo (the frame shows its confirmation); a no-op outside a demo frame. */
val LocalDemoExit = androidx.compose.runtime.staticCompositionLocalOf<() -> Unit> { {} }

@Composable
fun DemoFrame(active: Boolean, onExit: () -> Unit, content: @Composable () -> Unit) {
    if (!active) { content(); return }
    val colors = OpendeskTheme.colors
    var asking by remember { mutableStateOf(false) }
    val ask = remember { { asking = true } }
    var exited by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().background(colors.inverse).windowInsetsPadding(WindowInsets.statusBars).padding(start = 16.dp, end = 8.dp).heightIn(min = 48.dp).testTag("demo-marker"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.demo_marker), style = MaterialTheme.typography.labelLarge, color = colors.inverseFg,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            TextButton(onClick = { asking = true }, colors = ButtonDefaults.textButtonColors(contentColor = colors.inverseFg), modifier = Modifier.heightIn(min = 48.dp).semantics { role = Role.Button }.testTag("demo-exit")) {
                Text(stringResource(R.string.demo_exit))
            }
        }
        Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.statusBars)) { androidx.compose.runtime.CompositionLocalProvider(LocalDemoExit provides ask) { content() } }
    }
    if (asking) {
        ConfirmDialog(
            title = stringResource(R.string.demo_exit_title), body = stringResource(R.string.demo_exit_body), confirm = stringResource(R.string.demo_exit),
            onConfirm = { asking = false; if (!exited) { exited = true; onExit() } }, onDismiss = { asking = false }, destructive = true,
        )
    }
}

