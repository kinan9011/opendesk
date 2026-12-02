package de.swovo.opendesk.ui.components

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

data class PickerOption(val id: String, val label: String, val selected: Boolean = false, val tone: Tone? = null)

/** A list to choose one value from: a status, a person, a team. A tap picks and closes. */
@Composable
fun PickerContent(title: String, options: List<PickerOption>, onPick: (PickerOption) -> Unit) {
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("picker")) {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(options, key = { it.id }) { o ->
                    MenuRow(o.label, checked = o.selected, selected = o.selected, tag = "pick-${o.id}", onClick = { onPick(o) })
                }
            }
        }
    }
}

/** The picker in a sheet: closes on a tap outside and on Back or Escape. */
@Composable
fun PickerDialog(title: String, options: List<PickerOption>, onPick: (PickerOption) -> Unit, onDismiss: () -> Unit) {
    OdSheet(onDismiss) {
        SheetHeader(title, onClose = onDismiss)
        androidx.compose.foundation.layout.Box(Modifier.testTag("picker").padding(horizontal = 16.dp, vertical = 8.dp)) {
            Panel {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(options, key = { it.id }) { o -> MenuRow(o.label, checked = o.selected, selected = o.selected, tag = "pick-${o.id}", onClick = { onPick(o) }) }
                }
            }
        }
    }
}
