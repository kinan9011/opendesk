package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlarmAdd
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.CallMerge
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Activity
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.stores.InboxStore
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.odItemPlacement
import de.swovo.opendesk.ui.theme.rememberTypingPhase
import de.swovo.opendesk.ui.ticket.email.ImageMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed interface ThreadItem {
    val atMs: Long
    val key: String
    data class Msg(val message: Message) : ThreadItem { override val atMs = InboxStore.ms(message.createdAt); override val key = "m-${message.id}" }
    data class Act(val activity: Activity) : ThreadItem { override val atMs = InboxStore.ms(activity.createdAt); override val key = "a-${activity.id}" }
}

/** The main conversation: messages (not side conversations') and the history entries between them, oldest first. */
fun threadItems(messages: List<Message>, activities: List<Activity>): List<ThreadItem> =
    (messages.filter { it.threadId == null }.map { ThreadItem.Msg(it) } + activities.map { ThreadItem.Act(it) }).sortedBy { it.atMs }

/** The latest messages are open, older ones one line until tapped. */
const val OPEN_MESSAGES = 3

/** One row of the thread's list: a day's separator, or an item of the conversation. */
private sealed interface Row2 {
    data class Day(val epochDay: Long, val atMs: Long) : Row2
    data class Item(val item: ThreadItem) : Row2
}

private fun rowsOf(items: List<ThreadItem>, zone: ZoneId): List<Row2> {
    val rows = ArrayList<Row2>(items.size + 4)
    var day: Long? = null
    for (item in items) {
        val d = Instant.ofEpochMilli(item.atMs).atZone(zone).toLocalDate().toEpochDay()
        if (d != day) { rows += Row2.Day(d, item.atMs); day = d }
        rows += Row2.Item(item)
    }
    return rows
}

/** "Today", "Yesterday", or "Mon, Jan 5" (with the year once it is not this one). */
internal fun dayLabel(epochDay: Long, today: LocalDate, today1: String, yesterday: String, locale: Locale = Locale.getDefault()): String {
    val date = LocalDate.ofEpochDay(epochDay)
    return when {
        date == today -> today1
        date == today.minusDays(1) -> yesterday
        date.year == today.year -> date.format(DateTimeFormatter.ofPattern("EEE, MMM d", locale))
        else -> date.format(DateTimeFormatter.ofPattern("MMM d, yyyy", locale))
    }
}

/**
 * The main conversation, scrolling on the grey chrome under the floating bars: the ticket's own [header] (subject, fields, banners),
 * then day separators, history rows and message cards. Opens at the newest message. [contentPadding] is the room the top bar and the
 * floating composer take.
 */
@Composable
fun Thread(
    messages: List<Message>,
    activities: List<Activity>,
    originals: Map<String, String>,
    imageMode: (String) -> ImageMode,
    env: MessageEnv,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    customerTyping: Boolean = false,
) {
    val items = remember(messages, activities) { threadItems(messages, activities) }
    val zone = remember { ZoneId.systemDefault() }
    val rows = remember(items) { rowsOf(items, zone) }
    val firstOpen = items.filterIsInstance<ThreadItem.Msg>().let { it.size - OPEN_MESSAGES }.coerceAtLeast(0)
    val msgIndex = items.filterIsInstance<ThreadItem.Msg>().withIndex().associate { it.value.message.id to it.index }
    var toggled by remember { mutableStateOf(emptySet<String>()) }
    val state = rememberLazyListState()
    val extra = (if (header != null) 1 else 0) + (if (customerTyping) 1 else 0)
    LaunchedEffect(items.size) { if (items.isNotEmpty()) state.scrollToItem(rows.size + extra - 1) }
    val today = LocalDate.now(zone)
    val todayText = stringResource(R.string.tp_today)
    val yesterdayText = stringResource(R.string.tp_yesterday)
    LazyColumn(modifier.fillMaxSize().testTag("thread"), state, contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(0.dp)) {
        if (header != null) item(key = "header") { header() }
        items(rows, key = { r -> when (r) { is Row2.Day -> "d-${r.epochDay}"; is Row2.Item -> r.item.key } }) { row ->
            when (row) {
                is Row2.Day -> DaySeparator(dayLabel(row.epochDay, today, todayText, yesterdayText), odItemPlacement())
                is Row2.Item -> when (val item = row.item) {
                    is ThreadItem.Msg -> {
                        val open = (msgIndex[item.message.id] ?: 0) >= firstOpen
                        val expanded = if (item.message.id in toggled) !open else open
                        MessageCard(item.message, expanded, imageMode(item.message.id), originals[item.message.id], env, { toggled = if (item.message.id in toggled) toggled - item.message.id else toggled + item.message.id }, odItemPlacement())
                    }
                    is ThreadItem.Act -> ActivityRow(item.activity, odItemPlacement())
                }
            }
        }
        if (customerTyping) item(key = "typing") { TypingDots(Modifier.padding(start = 24.dp, top = 6.dp, bottom = 6.dp)) }
    }
}

@Composable
private fun DaySeparator(text: String, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    Box(modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), Alignment.Center) {
        Text(text, style = OdType.text(12f, FontWeight.Medium), color = c.fg3, modifier = Modifier.clip(CircleShape).background(c.active).padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

/** A history entry: an 18 dp circle with the kind of change, the sentence, and the time in mono. */
@Composable
private fun ActivityRow(activity: Activity, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    Row(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).testTag("activity-${activity.id}"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(Modifier.size(18.dp).clip(CircleShape).background(c.active), Alignment.Center) {
            Icon(activityIcon(activity.type), contentDescription = null, tint = c.fg3, modifier = Modifier.size(11.dp))
        }
        Text(activityText(activity), style = OdType.text(12.5f), color = c.fg3, modifier = Modifier.weight(1f))
        Text(de.swovo.opendesk.core.support.MessageTime.format(activity.createdAt), style = OdType.mono(10.5f), color = c.fg3, maxLines = 1)
    }
}

private fun activityIcon(type: String): ImageVector = when (type) {
    "status_changed" -> Icons.Outlined.CheckCircleOutline
    "priority_changed", "severity_changed" -> Icons.Outlined.SignalCellularAlt
    "assigned", "assignee_changed" -> Icons.Outlined.PersonOutline
    "tag_added", "tag_removed" -> Icons.Outlined.LocalOffer
    "merged" -> Icons.Outlined.CallMerge
    "snoozed" -> Icons.Outlined.AlarmAdd
    else -> Icons.Outlined.History
}

/** Three dots rising in turn while the customer types. */
@Composable
internal fun TypingDots(modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val phase = rememberTypingPhase().value
    Row(modifier.testTag("typing-dots"), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        for (i in 0 until 3) {
            val lift = kotlin.math.max(0f, kotlin.math.sin((phase - i * 0.18f) * 2f * Math.PI.toFloat()))
            Box(Modifier.offset(y = (-3f * lift).dp).size(6.dp).clip(CircleShape).background(c.fg3.copy(alpha = 0.45f + 0.45f * lift)))
        }
    }
}
