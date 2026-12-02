package de.swovo.opendesk.ui.inbox

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.TagRef
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.stores.BulkSelection
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** One bulk change, as the screen asks the store for it. Deleting and changing every match are confirmed first. */
sealed interface BulkRequest {
    data class Change(val ids: List<String>, val patch: TicketPatch, val tags: List<TagRef> = emptyList()) : BulkRequest
    data class Delete(val ids: List<String>) : BulkRequest
    data class ChangeMatching(val patch: TicketPatch) : BulkRequest
    data object DeleteMatching : BulkRequest

    val needsConfirm: Boolean get() = this !is Change

    companion object {
        fun change(selection: BulkSelection, patch: TicketPatch, tags: List<TagRef> = emptyList()): BulkRequest =
            if (selection.allMatching) ChangeMatching(patch) else Change(selection.ids.toList(), patch, tags)

        fun delete(selection: BulkSelection): BulkRequest = if (selection.allMatching) DeleteMatching else Delete(selection.ids.toList())
    }
}

/** Runs a request; answers the person-facing message when it failed, null when it worked. */
class InboxBulk(val run: suspend (BulkRequest) -> String? = { null })

/** Which list a bulk picker chooses from. */
enum class BulkPicker { Status, Priority, Assignee, Team, Label }

/** The bar under the list while tickets are picked: how many, "select all", and the changes. */
@Composable
fun BulkBar(
    selection: BulkSelection,
    listTotal: Int?,
    busy: Boolean,
    onPick: (BulkPicker) -> Unit,
    onSolve: () -> Unit,
    onAssignMe: () -> Unit,
    onSpam: () -> Unit,
    onDelete: () -> Unit,
    onAllMatching: (Boolean) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxWidth().testTag("bulk-bar")) {
        HorizontalDivider(color = c.line)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(
                if (selection.allMatching && listTotal != null) stringResource(R.string.bulk_all_selected, listTotal) else stringResource(R.string.bulk_selected, selection.count),
                style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).testTag("bulk-count"),
            )
            if (listTotal != null && listTotal > selection.count) Chip(stringResource(if (selection.allMatching) R.string.bulk_only_picked else R.string.bulk_select_all, listTotal), selection.allMatching, { onAllMatching(!selection.allMatching) }, tag = "bulk-all")
            ActionChip(stringResource(R.string.action_cancel), onClear, tag = "bulk-clear")
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
            val on = !busy
            ActionChip(TicketStatus.Solved.title, { if (on) onSolve() }, tag = "bulk-solve")
            ActionChip(stringResource(R.string.bulk_assign_me), { if (on) onAssignMe() }, tag = "bulk-assign-me")
            ActionChip(stringResource(R.string.details_status), { if (on) onPick(BulkPicker.Status) }, tag = "bulk-status")
            ActionChip(stringResource(R.string.details_priority), { if (on) onPick(BulkPicker.Priority) }, tag = "bulk-priority")
            ActionChip(stringResource(R.string.details_assignee), { if (on) onPick(BulkPicker.Assignee) }, tag = "bulk-assignee")
            ActionChip(stringResource(R.string.details_team), { if (on) onPick(BulkPicker.Team) }, tag = "bulk-team")
            ActionChip(stringResource(R.string.bulk_add_label), { if (on) onPick(BulkPicker.Label) }, tag = "bulk-label")
            ActionChip(stringResource(R.string.bulk_spam), { if (on) onSpam() }, tag = "bulk-spam")
            ActionChip(stringResource(R.string.bulk_delete), { if (on) onDelete() }, tag = "bulk-delete")
        }
    }
}

/** The options a bulk or ticket picker shows for a field. Pure, so the choices are tested without a screen. */
fun statusChoices(): List<Pair<TicketStatus, String>> = TicketStatus.entries.map { it to it.title }
fun priorityChoices(): List<Pair<Priority, String>> = Priority.entries.sortedByDescending { it.rank }.map { it to it.title }
