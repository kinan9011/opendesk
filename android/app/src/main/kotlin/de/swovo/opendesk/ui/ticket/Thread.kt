package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.model.Activity
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.stores.InboxStore
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.ImageMode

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

/**
 * The thread scrolls above the reply bar, which the pane pins under it. Opens at the newest message.
 */
@Composable
fun Thread(
    messages: List<Message>,
    activities: List<Activity>,
    originals: Map<String, String>,
    imageMode: (String) -> ImageMode,
    env: MessageEnv,
    modifier: Modifier = Modifier,
) {
    val items = remember(messages, activities) { threadItems(messages, activities) }
    val firstOpen = items.filterIsInstance<ThreadItem.Msg>().let { it.size - OPEN_MESSAGES }.coerceAtLeast(0)
    val msgIndex = items.filterIsInstance<ThreadItem.Msg>().withIndex().associate { it.value.message.id to it.index }
    var toggled by remember { mutableStateOf(emptySet<String>()) }
    val state = rememberLazyListState()
    LaunchedEffect(items.size) { if (items.isNotEmpty()) state.scrollToItem(items.lastIndex) }
    LazyColumn(modifier.fillMaxSize().testTag("thread"), state, verticalArrangement = Arrangement.spacedBy(0.dp)) {
        items(items, key = { it.key }) { item ->
            when (item) {
                is ThreadItem.Msg -> {
                    val open = (msgIndex[item.message.id] ?: 0) >= firstOpen
                    val expanded = if (item.message.id in toggled) !open else open
                    MessageCard(item.message, expanded, imageMode(item.message.id), originals[item.message.id], env, { toggled = if (item.message.id in toggled) toggled - item.message.id else toggled + item.message.id })
                }
                is ThreadItem.Act -> Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), Alignment.Center) {
                    Text(activityText(item.activity), style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3)
                }
            }
        }
    }
}
