package de.swovo.opendesk.ui.components

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** One thing the palette can do or open: a command, or a ticket found by the query. */
data class PaletteItem(val id: String, val title: String, val hint: String? = null)

/**
 * The command palette (Ctrl+K): type to filter the commands, and to search tickets through [results]. Enter runs the
 * first match, Escape closes it; the window around it also closes on a tap outside.
 */
@Composable
fun CommandPaletteContent(commands: List<PaletteItem>, results: List<PaletteItem>, onQuery: (String) -> Unit, onPick: (PaletteItem) -> Unit, onDismiss: () -> Unit, initialQuery: String = "") {
    var query by remember { mutableStateOf(initialQuery) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val shown = commands.filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) } + results
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("palette")) {
        Column(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                query, { query = it; onQuery(it) }, singleLine = true, placeholder = { Text(stringResource(R.string.palette_hint)) },
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("palette-input").onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.Escape -> { onDismiss(); true }
                        Key.Enter -> { shown.firstOrNull()?.let(onPick); true }
                        else -> false
                    }
                },
            )
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(shown, key = { it.id }) { item ->
                    Row(Modifier.fillMaxWidth().tap { onPick(item) }.padding(horizontal = 8.dp, vertical = 12.dp).testTag("palette-${item.id}"), Arrangement.SpaceBetween) {
                        Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, modifier = Modifier.weight(1f))
                        item.hint?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3) }
                    }
                }
            }
        }
    }
}
