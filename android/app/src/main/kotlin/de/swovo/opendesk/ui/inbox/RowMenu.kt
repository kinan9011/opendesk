package de.swovo.opendesk.ui.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlarmAdd
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.Ref
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.core.support.SnoozePresets
import de.swovo.opendesk.ui.components.MenuGroup
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.MenuTone
import de.swovo.opendesk.ui.components.OdSheet
import de.swovo.opendesk.ui.components.PickerDialog
import de.swovo.opendesk.ui.components.PickerOption
import de.swovo.opendesk.ui.components.SheetHeader
import java.time.Instant
import java.time.ZoneId

/** Which list a row's long-press menu is choosing from for one ticket. */
internal enum class RowPicker { Status, Priority, Assignee, Snooze }

/**
 * A row's long-press menu: Select first, then the same changes a swipe makes and a few more. Every swipe action is here, so
 * nothing depends on a gesture.
 */
@Composable
internal fun RowMenu(
    ticket: Ticket, meId: String?, onSelect: () -> Unit, onAssignMe: () -> Unit, onPick: (RowPicker) -> Unit, onSpam: () -> Unit, onDismiss: () -> Unit,
) {
    OdSheet(onDismiss) {
        SheetHeader("#${ticket.number}", subtitle = ticket.displaySubject, onClose = onDismiss)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp).testTag("row-menu"), Arrangement.spacedBy(16.dp)) {
            MenuGroup(null) {
                MenuRow(stringResource(R.string.ip_row_select), icon = Icons.Outlined.CheckCircleOutline, tag = "row-menu-select", onClick = onSelect)
                if (meId != null && ticket.assignee?.id != meId) MenuRow(stringResource(R.string.ip_row_assign_me), icon = Icons.Outlined.PersonAddAlt, tag = "row-menu-assign-me", onClick = onAssignMe)
                MenuRow(stringResource(R.string.ip_row_assign_to), icon = Icons.Outlined.PersonOutline, chevron = true, tag = "row-menu-assignee", onClick = { onPick(RowPicker.Assignee) })
            }
            MenuGroup(null) {
                MenuRow(stringResource(R.string.ip_row_status), icon = Icons.Outlined.RadioButtonUnchecked, trailing = ticket.status.title, chevron = true, tag = "row-menu-status", onClick = { onPick(RowPicker.Status) })
                MenuRow(stringResource(R.string.ip_row_priority), icon = Icons.Outlined.SignalCellularAlt, trailing = ticket.priority.title, chevron = true, tag = "row-menu-priority", onClick = { onPick(RowPicker.Priority) })
                MenuRow(stringResource(R.string.ip_row_snooze), icon = Icons.Outlined.AlarmAdd, chevron = true, tag = "row-menu-snooze", onClick = { onPick(RowPicker.Snooze) })
            }
            MenuGroup(null) {
                MenuRow(
                    stringResource(if (ticket.spam) R.string.ip_row_not_spam else R.string.ip_row_spam), icon = Icons.Outlined.Report, tone = MenuTone.Danger,
                    tag = "row-menu-spam", onClick = onSpam,
                )
            }
        }
    }
}

/** The list a row menu's Status, Priority, Assign to or Snooze opens, as a picker sheet; a pick is one patch. */
@Composable
internal fun RowPickers(ticket: Ticket, which: RowPicker, lookups: WorkspaceLookups, onDismiss: () -> Unit, onPatch: (TicketPatch, String?) -> Unit) {
    when (which) {
        RowPicker.Status -> PickerDialog(
            stringResource(R.string.pick_status), statusChoices().map { PickerOption(it.first.name, it.second, selected = it.first == ticket.status) },
            { o -> TicketStatus.entries.firstOrNull { it.name == o.id }?.let { onPatch(TicketPatch(status = it), "#${ticket.number} is ${it.title.lowercase()}") } }, onDismiss,
        )
        RowPicker.Priority -> PickerDialog(
            stringResource(R.string.pick_priority), priorityChoices().map { PickerOption(it.first.name, it.second, selected = it.first == ticket.priority) },
            { o -> Priority.entries.firstOrNull { it.name == o.id }?.let { onPatch(TicketPatch(priority = it), "Priority set to ${it.title.lowercase()}") } }, onDismiss,
        )
        RowPicker.Assignee -> PickerDialog(
            stringResource(R.string.pick_assignee),
            listOf(PickerOption("none", stringResource(R.string.pick_unassigned), selected = ticket.assignee == null)) +
                lookups.members.map { PickerOption(it.id, it.user.name.ifEmpty { it.user.email ?: it.id }, selected = ticket.assignee?.id == it.id) },
            { o -> onPatch(TicketPatch.assign(o.id.takeIf { it != "none" }), if (o.id == "none") "Unassigned #${ticket.number}" else "Assigned #${ticket.number} to ${o.label}") }, onDismiss,
        )
        RowPicker.Snooze -> {
            val presets = SnoozePresets.options(Instant.now(), ZoneId.systemDefault())
            val names = mapOf("later" to stringResource(R.string.ip_snooze_later), "tomorrow" to stringResource(R.string.ip_snooze_tomorrow), "monday" to stringResource(R.string.ip_snooze_monday))
            PickerDialog(
                stringResource(R.string.ip_row_snooze), presets.map { PickerOption(it.id, names[it.id] ?: it.id) },
                { o -> presets.firstOrNull { it.id == o.id }?.let { onPatch(TicketPatch(snoozedUntil = Ref.Set(it.until.toString())), "Snoozed #${ticket.number}") } }, onDismiss,
            )
        }
    }
}
