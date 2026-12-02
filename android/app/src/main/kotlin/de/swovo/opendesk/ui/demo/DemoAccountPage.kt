package de.swovo.opendesk.ui.demo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.theme.OpendeskTheme

/**
 * The Account page inside the demo: the sample person and the one way out. There is no sign out (nothing was signed in), no second account
 * and no switch: the account of the demo is not a real one. "Exit demo" asks through the demo frame, like its strip does.
 */
@Composable
fun DemoAccountPage(name: String, email: String) {
    val exit = LocalDemoExit.current
    Column(Modifier.fillMaxSize().padding(24.dp).testTag("demo-account"), Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.account_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Text(name, style = MaterialTheme.typography.titleMedium)
        Text(email, style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
        Text(stringResource(R.string.demo_account_body), style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
        PrimaryButton(stringResource(R.string.demo_exit), { exit() }, tag = "demo-account-exit")
    }
}
