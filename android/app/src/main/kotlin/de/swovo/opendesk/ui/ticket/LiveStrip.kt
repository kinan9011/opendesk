package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.realtime.LiveReply
import de.swovo.opendesk.core.realtime.PresenceState
import de.swovo.opendesk.core.realtime.PresenceViewer
import de.swovo.opendesk.core.realtime.TypingAgent
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** Who else is on this ticket right now, who is typing, and what Ollie is writing as it streams; shown between the thread and the reply bar. */
@Composable
fun LiveStrip(
    viewers: List<PresenceViewer>,
    typing: List<TypingAgent>,
    customerTyping: Boolean,
    live: LiveReply?,
    modifier: Modifier = Modifier,
) {
    if (viewers.isEmpty() && typing.isEmpty() && !customerTyping && live == null) return
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("live-strip"), Arrangement.spacedBy(2.dp)) {
        live?.let {
            Text(
                if (it.displayText.isEmpty()) stringResource(R.string.live_ollie_thinking, it.bot.ifEmpty { "Ollie" }) else it.displayText,
                style = MaterialTheme.typography.bodySmall, color = c.violet, maxLines = 4, modifier = Modifier.testTag("live-reply"),
            )
        }
        if (customerTyping) Text(stringResource(R.string.live_customer_typing), style = MaterialTheme.typography.labelSmall, color = c.fg3, modifier = Modifier.testTag("live-customer-typing"))
        if (typing.isNotEmpty()) Text(stringResource(R.string.live_agents_typing, typing.joinToString(", ") { it.name }), style = MaterialTheme.typography.labelSmall, color = c.fg3, modifier = Modifier.testTag("live-agents-typing"))
        val others = viewers.filter { it.state != PresenceState.Idle }
        if (others.isNotEmpty()) Text(
            stringResource(if (others.any { it.state == PresenceState.Replying }) R.string.live_replying else R.string.live_viewing, others.joinToString(", ") { it.name }),
            style = MaterialTheme.typography.labelSmall, color = c.fg3, modifier = Modifier.testTag("live-viewers"),
        )
    }
}
