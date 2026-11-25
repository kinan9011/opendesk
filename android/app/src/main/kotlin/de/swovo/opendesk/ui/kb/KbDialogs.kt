package de.swovo.opendesk.ui.kb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.KbCollection
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** Create or edit a collection: a name and a description. [existing] is the one being edited (null: a new one); the change is the owner's to send. */
@Composable
fun CollectionFormContent(existing: KbCollection?, saving: Boolean, onSave: (name: String, description: String) -> Unit, onDelete: (() -> Unit)?, onCancel: () -> Unit) {
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var description by remember(existing?.id) { mutableStateOf(existing?.description.orEmpty()) }
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("collection-form")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (existing == null) R.string.kb_new_collection else R.string.kb_edit_collection), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.kb_collection_name)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("collection-name"))
            OutlinedTextField(description, { description = it }, minLines = 2, label = { Text(stringResource(R.string.kb_collection_description)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("collection-description"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(stringResource(R.string.kb_form_save), { onSave(name, description) }, Modifier.weight(1f), enabled = name.isNotBlank() && !saving, tag = "collection-save")
                SecondaryButton(stringResource(R.string.kb_form_cancel), onCancel, Modifier.weight(1f), tag = "collection-cancel")
            }
            onDelete?.let { SecondaryButton(stringResource(R.string.bulk_delete), it, tag = "collection-delete") }
        }
    }
}

/** Ollie's draft sheet: a topic, or tickets to draw on, then Write a draft. What comes back fills the form; nothing is saved by it. */
@Composable
fun KbDraftContent(
    topic: String, onTopic: (String) -> Unit, found: List<Ticket>, picked: Set<String>, onSearch: (String) -> Unit, onPick: (String) -> Unit,
    busy: Boolean, notice: String?, onMake: () -> Unit, onCancel: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("kb-draft")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.kb_draft_with_ollie), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.kb_draft_note), style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
            OutlinedTextField(topic, onTopic, minLines = 2, label = { Text(stringResource(R.string.kb_draft_topic)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("draft-topic"))
            Text(stringResource(R.string.kb_draft_tickets), style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(query, { query = it; onSearch(it) }, singleLine = true, label = { Text(stringResource(R.string.kb_draft_search)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("draft-search"))
            found.forEach { t -> Chip("#${t.number} ${t.displaySubject}", t.id in picked, { onPick(t.id) }, tag = "draft-ticket-${t.id}") }
            notice?.let { Text(it, color = OpendeskTheme.colors.dangerFg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("draft-notice")) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(stringResource(if (busy) R.string.kb_draft_working else R.string.kb_draft_make), onMake, Modifier.weight(1f), enabled = !busy && (topic.isNotBlank() || picked.isNotEmpty()), tag = "draft-make")
                SecondaryButton(stringResource(R.string.kb_form_cancel), onCancel, Modifier.weight(1f), tag = "draft-cancel")
            }
        }
    }
}
