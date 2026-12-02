package de.swovo.opendesk.ui.kb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.DangerButton
import de.swovo.opendesk.ui.components.InkButton
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.SectionLabel
import de.swovo.opendesk.ui.components.SheetHeader
import de.swovo.opendesk.ui.directory.ChipFlow
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.shortcuts.trackTyping

/** Create or edit a collection: a name and a description. [existing] is the one being edited (null: a new one); the change is the owner's to send. */
@Composable
fun CollectionFormContent(existing: KbCollection?, saving: Boolean, onSave: (name: String, description: String) -> Unit, onDelete: (() -> Unit)?, onCancel: () -> Unit) {
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var description by remember(existing?.id) { mutableStateOf(existing?.description.orEmpty()) }
    Column(Modifier.fillMaxWidth().testTag("collection-form")) {
        SheetHeader(stringResource(if (existing == null) R.string.kb_new_collection else R.string.kb_edit_collection), onClose = onCancel)
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.kb_collection_name)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("collection-name"))
            OutlinedTextField(description, { description = it }, minLines = 2, label = { Text(stringResource(R.string.kb_collection_description)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("collection-description"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InkButton(stringResource(R.string.kb_form_save), { onSave(name, description) }, Modifier.weight(1f), enabled = name.isNotBlank() && !saving, tag = "collection-save")
                OutlineButton(stringResource(R.string.kb_form_cancel), onCancel, Modifier.weight(1f), tag = "collection-cancel")
            }
            onDelete?.let { DangerButton(stringResource(R.string.bulk_delete), it, tag = "collection-delete") }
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
    Column(Modifier.fillMaxWidth().testTag("kb-draft")) {
        SheetHeader(stringResource(R.string.kb_draft_with_ollie), onClose = onCancel)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
            Notice(stringResource(R.string.kb_draft_note), hue = Hue.Violet)
            OutlinedTextField(topic, onTopic, minLines = 2, label = { Text(stringResource(R.string.kb_draft_topic)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("draft-topic"))
            SectionLabel(stringResource(R.string.kb_draft_tickets))
            OutlinedTextField(query, { query = it; onSearch(it) }, singleLine = true, label = { Text(stringResource(R.string.kb_draft_search)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("draft-search"))
            ChipFlow { found.forEach { t -> Chip("#${t.number} ${t.displaySubject}", t.id in picked, { onPick(t.id) }, tag = "draft-ticket-${t.id}") } }
            notice?.let { Notice(it, Modifier.testTag("draft-notice"), hue = Hue.Red) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InkButton(stringResource(if (busy) R.string.kb_draft_working else R.string.kb_draft_make), onMake, Modifier.weight(1f), enabled = !busy && (topic.isNotBlank() || picked.isNotEmpty()), tag = "draft-make")
                OutlineButton(stringResource(R.string.kb_form_cancel), onCancel, Modifier.weight(1f), tag = "draft-cancel")
            }
        }
    }
}
