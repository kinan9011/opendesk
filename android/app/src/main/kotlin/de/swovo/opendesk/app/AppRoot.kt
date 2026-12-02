package de.swovo.opendesk.app

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Membership
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.session.SessionState
import de.swovo.opendesk.ui.theme.OpendeskTheme

/**
 * What the session's phase shows: a quiet launch screen, the signed-out flow, a retry for a
 * server out of reach, the workspace picker, or the app. Screens receive state and callbacks,
 * never the store.
 */
@Composable
fun AppRoot(
    state: SessionState,
    onRetry: () -> Unit,
    onSelectWorkspace: (Membership) -> Unit,
    signedOut: @Composable () -> Unit,
    ready: @Composable () -> Unit,
) {
    val colors = OpendeskTheme.colors
    Surface(modifier = Modifier.fillMaxSize(), color = colors.surface, contentColor = colors.fg) {
        when (val phase = state.phase) {
            Phase.Launching -> Column(Modifier.fillMaxSize().safeDrawingPadding().testTag("phase-launching"), Arrangement.Center, Alignment.CenterHorizontally) {
                de.swovo.opendesk.ui.components.Busy(color = colors.fg3)
            }
            Phase.SignedOut -> signedOut()
            is Phase.Unreachable -> Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp).testTag("phase-unreachable"), Arrangement.Center, Alignment.CenterHorizontally) {
                Text(stringResource(R.string.unreachable_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                Text(phase.message, style = MaterialTheme.typography.bodyMedium, color = colors.fg3, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
                Button(onClick = onRetry, colors = ButtonDefaults.buttonColors(containerColor = colors.inverse, contentColor = colors.inverseFg)) {
                    Text(stringResource(R.string.action_try_again))
                }
            }
            Phase.NeedsWorkspace -> WorkspacePicker(state.memberships, onSelectWorkspace)
            Phase.Ready -> ready()
        }
    }
}

@Composable
private fun WorkspacePicker(memberships: List<Membership>, onSelect: (Membership) -> Unit) {
    val colors = OpendeskTheme.colors
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp).testTag("phase-workspaces"), Arrangement.Center) {
        Text(stringResource(R.string.workspace_pick_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.workspace_pick_body), style = MaterialTheme.typography.bodyMedium, color = colors.fg3, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
        LazyColumn {
            items(memberships, key = { it.id }) { membership ->
                Text(
                    membership.workspace.name,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().tap { onSelect(membership) }.padding(vertical = 14.dp).testTag("workspace-${membership.id}"),
                )
            }
        }
    }
}
