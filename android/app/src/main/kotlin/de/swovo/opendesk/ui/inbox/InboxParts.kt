package de.swovo.opendesk.ui.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.InboxFilters
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.Severity
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.stores.InboxState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.PingDot
import de.swovo.opendesk.ui.components.PriorityIcon
import de.swovo.opendesk.ui.components.SeverityChip
import de.swovo.opendesk.ui.components.SlaState
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.components.tapPressed
import de.swovo.opendesk.ui.theme.Feel
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.animateOdDp
import de.swovo.opendesk.ui.theme.avatarHue
import de.swovo.opendesk.ui.theme.pressScale
import de.swovo.opendesk.ui.theme.rememberHaptics

/** One tab of a [GlideTabs] row: its words, the count beside them (if any) and the tag tests find it by. */
class GlideTab(val label: String, val count: Int?, val tag: String)

/**
 * A row of tabs with an underline that glides to the chosen one (`InboxTeamTabs`): a team inbox's Unassigned, Open, Pending and
 * All, a ticket inbox's folders. Each tab is a tab for a screen reader and says whether it is the open one.
 */
@Composable
fun GlideTabs(tabs: List<GlideTab>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val density = LocalDensity.current
    val spots = remember { mutableStateMapOf<Int, Pair<Int, Int>>() }
    val spot = spots[selected]
    val x by animateOdDp(with(density) { ((spot?.first ?: 0) + 8.dp.toPx()).toDp() }, Feel.Snappy, "tab-x")
    val w by animateOdDp(with(density) { (((spot?.second ?: 0) - 16.dp.toPx()).coerceAtLeast(0f)).toDp() }, Feel.Snappy, "tab-w")
    val haptics = rememberHaptics()
    Box(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEachIndexed { i, tab ->
                val active = i == selected
                Row(
                    Modifier.height(48.dp).onGloballyPositioned { spots[i] = it.positionInParent().x.toInt() to it.size.width }
                        .tap(role = Role.Tab) { if (!active) { haptics.selection(); onSelect(i) } }
                        .semantics { this.selected = active }.padding(horizontal = 10.dp).testTag(tab.tag),
                    horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tab.label, style = OdType.text(14f, if (active) FontWeight.SemiBold else FontWeight.Normal), color = if (active) c.fg else c.fg3, maxLines = 1)
                    if (tab.count != null && tab.count > 0) Text("${tab.count}", style = OdType.mono(11f), color = c.fg3)
                }
            }
        }
        if (spot != null) Box(Modifier.align(Alignment.BottomStart).offset(x = x, y = (-6).dp).width(w).height(2.dp).clip(CircleShape).background(c.fg))
    }
}

/** The strip's numbers: the server's over the whole list, or the loaded rows' as the web counts them. */
class InboxSummary(val total: Int, val awaiting: Int, val urgent: Int, val overdue: Int, val dueSoon: Int, val partial: Boolean) {
    companion object {
        fun of(state: InboxState, nowMs: Long): InboxSummary {
            state.summary?.let { s -> return InboxSummary(s.total, s.awaiting, s.urgent, s.overdue, s.dueSoon, partial = false) }
            val tickets: List<Ticket> = state.tickets
            var awaiting = 0; var urgent = 0; var overdue = 0; var soon = 0
            for (t in tickets) {
                if (t.awaitingReply()) awaiting++
                if (t.priority == Priority.Urgent) urgent++
                when (slaOf(t, nowMs)?.state) { SlaState.Breached -> overdue++; SlaState.DueSoon -> soon++; else -> Unit }
            }
            return InboxSummary(tickets.size, awaiting, urgent, overdue, soon, partial = state.nextCursor != null)
        }
    }
}

/**
 * What needs attention in this list (the web's `SummaryStrip`): urgent narrows the list, the SLA counts sort it by what is due
 * first, and Select sits at the end.
 */
@Composable
fun InboxSummaryStrip(
    summary: InboxSummary, urgentOnly: Boolean, byDue: Boolean, canSelect: Boolean,
    onUrgent: () -> Unit, onDue: () -> Unit, onSelect: () -> Unit, modifier: Modifier = Modifier,
) {
    val c = OpendeskTheme.colors
    Box(modifier.fillMaxWidth().testTag("summary")) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (summary.partial) Text("First ${summary.total} shown", style = OdType.text(12.5f), color = c.fg3, modifier = Modifier.padding(end = 6.dp))
                if (summary.awaiting > 0) StripItem(summary.awaiting, "awaiting reply", false, null, null) { Box(Modifier.size(6.dp).background(Hue.Blue.solid, CircleShape)) }
                if (summary.urgent > 0 || urgentOnly) StripItem(summary.urgent, "urgent", urgentOnly, if (urgentOnly) "Show all priorities" else "Show urgent only", onUrgent) { PriorityIcon(Priority.Urgent, size = 12.dp) }
                if (summary.overdue > 0) StripItem(summary.overdue, "overdue", byDue, if (byDue) "Sort by last activity" else "Sort by SLA due", onDue) { PingDot(Hue.Red.solid, size = 6.dp) }
                if (summary.dueSoon > 0) StripItem(summary.dueSoon, "due soon", byDue, if (byDue) "Sort by last activity" else "Sort by SLA due", onDue) { Box(Modifier.size(6.dp).background(Hue.Amber.solid, CircleShape)) }
            }
            if (canSelect) {
                val source = remember { MutableInteractionSource() }
                Box(Modifier.padding(end = 6.dp).pressScale(source).tapPressed(source, onClick = onSelect).testTag("summary-select"), contentAlignment = Alignment.Center) {
                    Text("Select", style = OdType.text(13f, FontWeight.Medium), color = c.fg2, modifier = Modifier.padding(horizontal = 10.dp))
                }
            }
        }
        Hairline(Modifier.align(Alignment.BottomStart))
    }
}

@Composable
private fun StripItem(n: Int, label: String, active: Boolean, hint: String?, action: (() -> Unit)?, mark: @Composable () -> Unit) {
    val c = OpendeskTheme.colors
    val source = remember { MutableInteractionSource() }
    val content: @Composable () -> Unit = {
        Row(
            Modifier.height(26.dp).clip(RoundedCornerShape(7.dp)).background(if (active) c.active else androidx.compose.ui.graphics.Color.Transparent).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            mark()
            Text("$n", style = OdType.mono(12f, FontWeight.Medium), color = c.fg2)
            Text(label, style = OdType.text(12.5f), color = if (active) c.fg else c.fg3, maxLines = 1)
        }
    }
    if (action == null) content()
    else Box(Modifier.pressScale(source).tapPressed(source, onClick = action).semantics { contentDescription = "$n $label. ${hint.orEmpty()}"; selected = active }, contentAlignment = Alignment.Center) { content() }
}

/** One removable chip per active filter, under the header; a "Clear" at the end. */
@Composable
fun InboxActiveFilters(scope: InboxScope, filters: InboxFilters, lookups: WorkspaceLookups, onChange: (InboxFilters) -> Unit, modifier: Modifier = Modifier) {
    val chips = remember(scope, filters, lookups) { filterChips(scope, filters, lookups) }
    if (chips.isEmpty()) return
    val c = OpendeskTheme.colors
    val haptics = rememberHaptics()
    Box(modifier.fillMaxWidth().testTag("filter-chips")) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.CenterVertically) {
            for (chip in chips) {
                Box(Modifier.tap { haptics.selection(); onChange(chip.remove(filters)) }.semantics { contentDescription = "Remove filter ${chip.title}" }.testTag("filter-chip-${chip.id}"), contentAlignment = Alignment.Center) {
                    Row(
                        Modifier.height(28.dp).clip(RoundedCornerShape(7.dp)).background(c.hover).padding(horizontal = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        chip.mark()
                        Text(chip.title, style = OdType.text(12.5f, FontWeight.Medium), color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("×", style = OdType.text(13f, FontWeight.Medium), color = c.fg3)
                    }
                }
            }
            Box(Modifier.tap { haptics.selection(); onChange(InboxFilters()) }.testTag("filters-clear-chip"), contentAlignment = Alignment.Center) {
                Text("Clear", style = OdType.text(12.5f, FontWeight.Medium), color = c.fg3, modifier = Modifier.padding(horizontal = 6.dp))
            }
        }
        Hairline(Modifier.align(Alignment.BottomStart))
    }
}

class FilterChipModel(val id: String, val title: String, val mark: @Composable () -> Unit, val remove: (InboxFilters) -> InboxFilters)

@Composable
private fun NotMark() { Icon(Icons.Outlined.RemoveCircleOutline, contentDescription = null, tint = Hue.Red.text, modifier = Modifier.size(11.dp)) }

@Composable
private fun TextMark(icon: androidx.compose.ui.graphics.vector.ImageVector) { Icon(icon, contentDescription = null, tint = OpendeskTheme.colors.fg3, modifier = Modifier.size(11.dp)) }

@Composable
private fun Dot(hue: Hue) { Box(Modifier.size(7.dp).background(hue.solid, CircleShape)) }

/** The chips of the filters in force; a team inbox is already one team and a ticket inbox one address, so those are left out. */
fun filterChips(scope: InboxScope, f: InboxFilters, lookups: WorkspaceLookups): List<FilterChipModel> = buildList {
    for (p in Priority.entries) if (p in f.priorities) add(FilterChipModel("p.${p.name}", p.title, { PriorityIcon(p, size = 12.dp) }) { it.copy(priorities = it.priorities - p) })
    for (raw in Severity.entries.map { it.name.lowercase() } + InboxFilters.NO_SEVERITY) if (raw in f.severities) {
        val sev = Severity.entries.firstOrNull { it.name.lowercase() == raw }
        add(FilterChipModel("s.$raw", sev?.title ?: "No severity", { if (sev != null) SeverityChip(sev) }) { it.copy(severities = it.severities - raw) })
    }
    f.channel?.let { ch -> add(FilterChipModel("c", ch.title, { TextMark(channelIcon(ch)) }) { it.copy(channel = null) }) }
    for (ch in Channel.entries) if (ch in f.channelsNot) add(FilterChipModel("c!.${ch.name}", "Not ${ch.title.lowercase()}", { NotMark() }) { it.copy(channelsNot = it.channelsNot - ch) })
    if (scope !is InboxScope.Team) {
        fun teamTitle(v: String) = when (v) { InboxScope.MY_TEAMS -> "My teams"; InboxFilters.NO_TEAM -> "No team"; else -> lookups.teams.firstOrNull { it.id == v }?.name ?: "Team" }
        for (v in f.teams.sorted()) { val t = teamTitle(v); add(FilterChipModel("t.$v", t, { Dot(avatarHue(if (v == InboxScope.MY_TEAMS) "mine" else t)) }) { it.copy(teams = it.teams - v) }) }
        for (v in f.teamsNot.sorted()) {
            val t = teamTitle(v)
            add(FilterChipModel("t!.$v", if (v == InboxScope.MY_TEAMS) "Not my teams" else if (v == InboxFilters.NO_TEAM) "Has a team" else "Not $t", { NotMark() }) { it.copy(teamsNot = it.teamsNot - v) })
        }
    }
    for (tag in f.tags.sorted()) add(FilterChipModel("l.${tag.lowercase()}", tag, { Dot(labelHue(lookups.tags.firstOrNull { it.name.equals(tag, true) }?.color)) }) { it.copy(tags = it.tags - tag) })
    for (tag in f.tagsNot.sorted()) add(FilterChipModel("l!.${tag.lowercase()}", "Without $tag", { NotMark() }) { it.copy(tagsNot = it.tagsNot - tag) })
    if (f.untagged) add(FilterChipModel("l0", "No label", { NotMark() }) { it.copy(untagged = false) })
    if (scope !is InboxScope.Mailbox) {
        f.mailboxId?.let { id -> add(FilterChipModel("m", lookups.mailboxes.firstOrNull { it.id == id }?.label ?: "Address", { TextMark(Icons.Outlined.AlternateEmail) }) { it.copy(mailboxId = null) }) }
        for (id in f.mailboxesNot.sorted()) add(FilterChipModel("m!.$id", "Not " + (lookups.mailboxes.firstOrNull { it.id == id }?.label ?: "an address"), { NotMark() }) { it.copy(mailboxesNot = it.mailboxesNot - id) })
    }
    f.receivedAt?.let { address -> add(FilterChipModel("r", address, { TextMark(Icons.Outlined.AlternateEmail) }) { it.copy(receivedAt = null) }) }
    for (field in f.fields) {
        val def = lookups.fields.firstOrNull { it.key == field.key }
        add(FilterChipModel("f.${field.key}", (def?.name?.ifEmpty { null } ?: field.key) + ": " + field.value, {}) { it.copy(fields = it.fields.filter { x -> x.key != field.key }) })
    }
}

/** "2 customers waiting in live chat": a red line above the list while someone waits for a person. */
@Composable
fun WaitingBanner(count: Int, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val red = Hue.Red
    val shape = RoundedCornerShape(10.dp)
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp).clip(shape).background(red.soft).border(1.dp, red.line, shape)
            .pressScale(source).tapPressed(source, onClick = onOpen).testTag("waiting-banner"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.padding(start = 12.dp)) { PingDot(red.solid, size = 7.dp) }
        Text(if (count == 1) "1 customer waiting in live chat" else "$count customers waiting in live chat", style = OdType.text(13.5f, FontWeight.Medium), color = red.text, maxLines = 1, modifier = Modifier.weight(1f))
        Text("Reply now", style = OdType.text(13f, FontWeight.SemiBold), color = red.text)
        Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, tint = red.text, modifier = Modifier.padding(end = 12.dp).size(13.dp))
    }
}
