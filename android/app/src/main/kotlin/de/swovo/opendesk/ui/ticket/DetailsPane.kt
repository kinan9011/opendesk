package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.SideThread
import de.swovo.opendesk.core.stores.TicketState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.inbox.priorityTone
import de.swovo.opendesk.ui.inbox.statusTone
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.JsonPrimitive

@OptIn(ExperimentalLayoutApi::class)
/** The fields rows of a ticket that the person can edit (the pickers live in [TicketActions]); read-only here when no action is given. */
@Composable
fun DetailsPane(state: TicketState, lookups: WorkspaceLookups, actions: TicketActions?, modifier: Modifier = Modifier, onOpenTicket: (String) -> Unit = {}, onOpenThread: (SideThread) -> Unit = {}, onNewThread: (() -> Unit)? = null) {
    val ticket = state.ticket ?: return
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).testTag("details"), Arrangement.spacedBy(16.dp)) {
        Section(stringResource(R.string.details_ticket)) {
            Row(Modifier.fillMaxWidth().clickable(enabled = actions != null) { actions?.pick(TicketActions.Field.Status) }, Arrangement.SpaceBetween, Alignment.CenterVertically) { Label(stringResource(R.string.details_status)); Pill(ticket.status.title, statusTone(ticket.status)) }
            Row(Modifier.fillMaxWidth().clickable(enabled = actions != null) { actions?.pick(TicketActions.Field.Priority) }, Arrangement.SpaceBetween, Alignment.CenterVertically) { Label(stringResource(R.string.details_priority)); Pill(ticket.priority.title, priorityTone(ticket.priority) ?: Tone.Neutral) }
            Value(stringResource(R.string.details_assignee), ticket.assignee?.displayName ?: stringResource(R.string.details_unassigned)) { actions?.pick(TicketActions.Field.Assignee) }
            Value(stringResource(R.string.details_team), lookups.teams.firstOrNull { it.id == ticket.teamId }?.name ?: stringResource(R.string.details_no_team)) { actions?.pick(TicketActions.Field.Team) }
            Value(stringResource(R.string.details_labels), ticket.tags.joinToString(", ") { it.name }.ifEmpty { stringResource(R.string.details_none) }) { actions?.pick(TicketActions.Field.Labels) }
            ticket.sla?.let { sla -> if (sla.breached) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Label("SLA"); Pill(stringResource(R.string.details_sla_breached), Tone.Danger) } }
        }
        if (actions != null) Section(stringResource(R.string.details_actions)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (ticket.status.isDone) de.swovo.opendesk.ui.components.Chip(stringResource(R.string.action_reopen), false, { actions.quick(TicketActions.Quick.Reopen) }, tag = "quick-reopen")
                else de.swovo.opendesk.ui.components.Chip(stringResource(R.string.action_solve), false, { actions.quick(TicketActions.Quick.Solve) }, tag = "quick-solve")
                de.swovo.opendesk.ui.components.Chip(stringResource(R.string.bulk_assign_me), false, { actions.quick(TicketActions.Quick.AssignMe) }, tag = "quick-assign-me")
                de.swovo.opendesk.ui.components.Chip(stringResource(R.string.action_snooze), false, { actions.quick(TicketActions.Quick.Snooze) }, tag = "quick-snooze")
                de.swovo.opendesk.ui.components.Chip(stringResource(if (ticket.spam) R.string.action_not_spam else R.string.bulk_spam), false, { actions.quick(if (ticket.spam) TicketActions.Quick.NotSpam else TicketActions.Quick.Spam) }, tag = "quick-spam")
                de.swovo.opendesk.ui.components.Chip(stringResource(R.string.action_merge), false, { actions.quick(TicketActions.Quick.Merge) }, tag = "quick-merge")
                de.swovo.opendesk.ui.components.Chip(stringResource(R.string.bulk_delete), false, { actions.quick(TicketActions.Quick.Delete) }, tag = "quick-delete")
            }
        }
        val fields = lookups.fields.filter { it.archived != true }
        if (fields.isNotEmpty()) Section(stringResource(R.string.details_fields)) {
            for (f in fields) {
                val raw = ticket.fields[f.key]
                val text = (raw as? JsonPrimitive)?.content?.let { v -> f.options.firstOrNull { it.id == v }?.label ?: v } ?: stringResource(R.string.details_none)
                Value(f.name.ifEmpty { f.key }, text) { actions?.editField(f) }
            }
        }
        state.contact?.let { contact ->
            Section(stringResource(R.string.details_contact)) {
                Text(contact.displayName, style = MaterialTheme.typography.bodyMedium)
                contact.email?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = c.fg3) }
                contact.company?.name?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = c.fg3) }
                for (t in state.contactTickets.take(5)) Text("#${t.number} ${t.displaySubject}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.clickable { onOpenTicket(t.id) }.padding(vertical = 4.dp).testTag("contact-ticket-${t.id}"), maxLines = 1)
            }
        } ?: ticket.contact?.let { Section(stringResource(R.string.details_contact)) { Text(it.displayName); it.email?.let { e -> Text(e, style = MaterialTheme.typography.labelMedium, color = c.fg3) } } }
        if (state.threads.isNotEmpty() || onNewThread != null) Section(stringResource(R.string.details_threads)) {
            if (onNewThread != null) de.swovo.opendesk.ui.components.Chip(stringResource(R.string.thread_start), false, onNewThread, tag = "new-thread-chip")
            for (t in state.threads) Row(Modifier.fillMaxWidth().clickable { onOpenThread(t) }.padding(vertical = 4.dp).testTag("thread-${t.id}"), Arrangement.SpaceBetween) {
                Text(t.displaySubject, style = MaterialTheme.typography.bodyMedium, maxLines = 1, modifier = Modifier.weight(1f))
                Pill(if (t.status == de.swovo.opendesk.core.model.ThreadStatus.Open) stringResource(R.string.thread_open) else stringResource(R.string.thread_closed), Tone.Neutral)
            }
        }
        if (state.links.isNotEmpty()) Section(stringResource(R.string.details_links)) { for (l in state.links) Text(l.title.ifEmpty { l.provider }, style = MaterialTheme.typography.bodyMedium) }
        for (panel in state.panels) {
            val data = state.panelData[panel.id] ?: continue
            Section(panel.name.ifEmpty { panel.kind }) {
                for (card in data.cards) { Text(card.title, style = MaterialTheme.typography.labelLarge); for ((k, v) in card.rows) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Label(k); Text(v, style = MaterialTheme.typography.bodySmall) } }
                for (section in data.sections) { Text(section.title, style = MaterialTheme.typography.labelLarge); for (i in section.items) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Label(i.label); Text(i.value, style = MaterialTheme.typography.bodySmall) } }
            }
        }
    }
}

@Composable private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3)
        content()
    }
}

@Composable private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)

@Composable private fun Value(label: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Label(label); Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    }
}

/** What the details pane can start; implemented by the screen that owns the pickers (W2-5). */
interface TicketActions {
    enum class Field { Status, Priority, Assignee, Team, Labels }
    enum class Quick { Solve, Reopen, AssignMe, Snooze, Spam, NotSpam, Merge, Delete }
    fun pick(field: Field)
    fun editField(def: de.swovo.opendesk.core.model.CustomFieldDef)
    fun quick(action: Quick)
}

