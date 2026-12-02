package de.swovo.opendesk.ui.inbox

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.TagRef
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.stores.BulkSelection
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.tapPressed
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.glass
import de.swovo.opendesk.ui.theme.pressScale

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

/**
 * The floating glass bar of bulk actions (`InboxBulkBar.swift`), over the foot of the list while tickets are picked: how many,
 * "select all", and each change as an icon over its word. Every change is one tap; nothing runs while a request is in flight.
 */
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
    val on = !busy
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("bulk-bar"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(50)).padding(start = 18.dp, end = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (selection.allMatching && listTotal != null) stringResource(R.string.bulk_all_selected, listTotal) else stringResource(R.string.bulk_selected, selection.count),
                style = OdType.text(15f, FontWeight.SemiBold), color = c.fg, modifier = Modifier.weight(1f).testTag("bulk-count"),
            )
            if (listTotal != null && listTotal > selection.count) Chip(stringResource(if (selection.allMatching) R.string.bulk_only_picked else R.string.bulk_select_all, listTotal), selection.allMatching, { onAllMatching(!selection.allMatching) }, tag = "bulk-all")
            ActionChip(stringResource(R.string.action_cancel), onClear, tag = "bulk-clear")
        }
        Row(
            Modifier.fillMaxWidth().glass(RoundedCornerShape(50)).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            BulkAction(Icons.Outlined.Check, TicketStatus.Solved.title, "bulk-solve") { if (on) onSolve() }
            BulkAction(Icons.Outlined.PersonAddAlt, stringResource(R.string.bulk_assign_me), "bulk-assign-me") { if (on) onAssignMe() }
            BulkAction(Icons.Outlined.RadioButtonUnchecked, stringResource(R.string.details_status), "bulk-status") { if (on) onPick(BulkPicker.Status) }
            BulkAction(Icons.Outlined.SignalCellularAlt, stringResource(R.string.details_priority), "bulk-priority") { if (on) onPick(BulkPicker.Priority) }
            BulkAction(Icons.Outlined.People, stringResource(R.string.details_assignee), "bulk-assignee") { if (on) onPick(BulkPicker.Assignee) }
            BulkAction(Icons.Outlined.Groups, stringResource(R.string.details_team), "bulk-team") { if (on) onPick(BulkPicker.Team) }
            BulkAction(Icons.Outlined.LocalOffer, stringResource(R.string.bulk_add_label), "bulk-label") { if (on) onPick(BulkPicker.Label) }
            BulkAction(Icons.Outlined.Report, stringResource(R.string.bulk_spam), "bulk-spam") { if (on) onSpam() }
            BulkAction(Icons.Outlined.DeleteOutline, stringResource(R.string.bulk_delete), "bulk-delete", danger = true) { if (on) onDelete() }
        }
    }
}

@Composable
private fun BulkAction(icon: ImageVector, label: String, tag: String, danger: Boolean = false, onClick: () -> Unit) {
    val c = OpendeskTheme.colors
    val source = remember { MutableInteractionSource() }
    val ink = if (danger) c.dangerFg else c.fg2
    Column(
        Modifier.defaultMinSize(minHeight = 52.dp).widthIn(min = 62.dp).pressScale(source, 0.94f).tapPressed(source, onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
        Text(label, style = OdType.text(11f, FontWeight.Medium), color = ink, maxLines = 1)
    }
}

/** The options a bulk or ticket picker shows for a field. Pure, so the choices are tested without a screen. */
fun statusChoices(): List<Pair<TicketStatus, String>> = TicketStatus.entries.map { it to it.title }
fun priorityChoices(): List<Pair<Priority, String>> = Priority.entries.sortedByDescending { it.rank }.map { it to it.title }
