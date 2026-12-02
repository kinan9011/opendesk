package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlarmAdd
import androidx.compose.material.icons.outlined.CallMerge
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.SideThread
import de.swovo.opendesk.core.stores.TicketState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.MenuTone
import de.swovo.opendesk.ui.components.Panel
import de.swovo.opendesk.ui.components.PriorityIcon
import de.swovo.opendesk.ui.components.SectionLabel
import de.swovo.opendesk.ui.components.StatusIcon
import de.swovo.opendesk.ui.components.TonePill
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.JsonPrimitive

/**
 * The fields rows of a ticket that the person can edit (the pickers live in [TicketActions]); read-only here when no action is given.
 * White panels on the grey chrome, a row each, the value on the right and a hairline between (`TicketDetailsView.swift`).
 */
@Composable
fun DetailsPane(state: TicketState, lookups: WorkspaceLookups, actions: TicketActions?, modifier: Modifier = Modifier, onOpenTicket: (String) -> Unit = {}, onOpenThread: (SideThread) -> Unit = {}, onNewThread: (() -> Unit)? = null) {
    val ticket = state.ticket ?: return
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).testTag("details"), Arrangement.spacedBy(16.dp)) {
        Section(stringResource(R.string.details_ticket)) {
            DetailRow(stringResource(R.string.details_status), actions != null, { actions?.pick(TicketActions.Field.Status) }) {
                StatusIcon(ticket.status, size = 14.dp); Text(ticket.status.title, style = OdType.callout, color = c.fg)
            }
            DetailRow(stringResource(R.string.details_priority), actions != null, { actions?.pick(TicketActions.Field.Priority) }) {
                PriorityIcon(ticket.priority, size = 14.dp); Text(ticket.priority.title, style = OdType.callout, color = c.fg)
            }
            DetailRow(stringResource(R.string.details_assignee), actions != null, { actions?.pick(TicketActions.Field.Assignee) }) { ValueText(ticket.assignee?.displayName ?: stringResource(R.string.details_unassigned)) }
            DetailRow(stringResource(R.string.details_team), actions != null, { actions?.pick(TicketActions.Field.Team) }) { ValueText(lookups.teams.firstOrNull { it.id == ticket.teamId }?.name ?: stringResource(R.string.details_no_team)) }
            DetailRow(stringResource(R.string.details_labels), actions != null, { actions?.pick(TicketActions.Field.Labels) }, last = ticket.sla?.breached != true) { ValueText(ticket.tags.joinToString(", ") { it.name }.ifEmpty { stringResource(R.string.details_none) }) }
            ticket.sla?.let { sla -> if (sla.breached) DetailRow("SLA", false, {}, last = true) { TonePill(stringResource(R.string.details_sla_breached), Hue.Red) } }
        }
        if (actions != null) Section(stringResource(R.string.details_actions)) {
            if (ticket.status.isDone) MenuRow(stringResource(R.string.action_reopen), icon = Icons.AutoMirrored.Outlined.Undo, hue = Hue.Blue, tag = "quick-reopen", onClick = { actions.quick(TicketActions.Quick.Reopen) })
            else MenuRow(stringResource(R.string.action_solve), icon = Icons.Outlined.Check, hue = Hue.Green, tag = "quick-solve", onClick = { actions.quick(TicketActions.Quick.Solve) })
            Hairline()
            MenuRow(stringResource(R.string.bulk_assign_me), icon = Icons.Outlined.PersonAddAlt, tag = "quick-assign-me", onClick = { actions.quick(TicketActions.Quick.AssignMe) })
            Hairline()
            MenuRow(stringResource(R.string.action_snooze), icon = Icons.Outlined.AlarmAdd, hue = Hue.Violet, tag = "quick-snooze", onClick = { actions.quick(TicketActions.Quick.Snooze) })
            Hairline()
            MenuRow(stringResource(if (ticket.spam) R.string.action_not_spam else R.string.bulk_spam), icon = Icons.Outlined.Report, tag = "quick-spam", onClick = { actions.quick(if (ticket.spam) TicketActions.Quick.NotSpam else TicketActions.Quick.Spam) })
            Hairline()
            MenuRow(stringResource(R.string.action_merge), icon = Icons.Outlined.CallMerge, tag = "quick-merge", onClick = { actions.quick(TicketActions.Quick.Merge) })
            Hairline()
            MenuRow(stringResource(R.string.bulk_delete), icon = Icons.Outlined.DeleteOutline, tone = MenuTone.Danger, tag = "quick-delete", onClick = { actions.quick(TicketActions.Quick.Delete) })
        }
        val fields = lookups.fields.filter { it.archived != true }
        if (fields.isNotEmpty()) Section(stringResource(R.string.details_fields)) {
            fields.forEachIndexed { i, f ->
                val raw = ticket.fields[f.key]
                val text = (raw as? JsonPrimitive)?.content?.let { v -> f.options.firstOrNull { it.id == v }?.label ?: v } ?: stringResource(R.string.details_none)
                DetailRow(f.name.ifEmpty { f.key }, actions != null, { actions?.editField(f) }, last = i == fields.lastIndex) { ValueText(text) }
            }
        }
        state.contact?.let { contact ->
            Section(stringResource(R.string.details_contact)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(2.dp)) {
                    Text(contact.displayName, style = OdType.text(15f, FontWeight.Medium), color = c.fg)
                    contact.email?.let { Text(it, style = OdType.footnote, color = c.fg3) }
                    contact.company?.name?.takeIf { it.isNotEmpty() }?.let { Text(it, style = OdType.footnote, color = c.fg3) }
                }
                for (t in state.contactTickets.take(5)) {
                    Hairline()
                    Text("#${t.number} ${t.displaySubject}", style = OdType.callout, color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().tap { onOpenTicket(t.id) }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("contact-ticket-${t.id}"))
                }
            }
        } ?: ticket.contact?.let {
            Section(stringResource(R.string.details_contact)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(2.dp)) {
                    Text(it.displayName, style = OdType.text(15f, FontWeight.Medium), color = c.fg)
                    it.email?.let { e -> Text(e, style = OdType.footnote, color = c.fg3) }
                }
            }
        }
        if (state.threads.isNotEmpty() || onNewThread != null) Section(stringResource(R.string.details_threads)) {
            if (onNewThread != null) MenuRow(stringResource(R.string.thread_start), icon = Icons.Outlined.ChatBubbleOutline, tag = "new-thread-chip", onClick = onNewThread)
            for (t in state.threads) {
                Hairline()
                Row(Modifier.fillMaxWidth().tap { onOpenThread(t) }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("thread-${t.id}"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Text(t.displaySubject, style = OdType.callout, color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TonePill(if (t.status == de.swovo.opendesk.core.model.ThreadStatus.Open) stringResource(R.string.thread_open) else stringResource(R.string.thread_closed), Hue.Gray)
                }
            }
        }
        if (state.links.isNotEmpty()) Section(stringResource(R.string.details_links)) {
            state.links.forEachIndexed { i, l ->
                if (i > 0) Hairline()
                Text(l.title.ifEmpty { l.provider }, style = OdType.callout, color = c.fg, modifier = Modifier.fillMaxWidth().padding(14.dp))
            }
        }
        for (panel in state.panels) {
            val data = state.panelData[panel.id] ?: continue
            Section(panel.name.ifEmpty { panel.kind }) {
                for (card in data.cards) {
                    Text(card.title, style = OdType.text(13.5f, FontWeight.SemiBold), color = c.fg, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp))
                    for ((k, v) in card.rows) DetailRow(k, false, {}, last = false) { ValueText(v) }
                }
                for (section in data.sections) {
                    Text(section.title, style = OdType.text(13.5f, FontWeight.SemiBold), color = c.fg, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp))
                    for (i in section.items) DetailRow(i.label, false, {}, last = false) { ValueText(i.value) }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(title)
        Panel(content = content)
    }
}

@Composable
private fun ValueText(text: String) = Text(text, style = OdType.callout, color = OpendeskTheme.colors.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** One row of a panel: the field's name in grey on the left, its value (with its mark) on the right, a hairline under it unless it is [last]. */
@Composable
private fun DetailRow(label: String, enabled: Boolean, onClick: () -> Unit, last: Boolean = false, value: @Composable () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().then(if (enabled) Modifier.tap(onClick = onClick) else Modifier).defaultMinSize(minHeight = 46.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Text(label, style = OdType.callout, color = OpendeskTheme.colors.fg3, modifier = Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { value() }
        }
        if (!last) Hairline(Modifier.padding(start = 14.dp))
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
