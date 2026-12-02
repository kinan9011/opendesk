package de.swovo.opendesk.ui.inbox

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** The banner a new waiting chat brings: who, what, and a way in. */
@Composable
fun ChatAlertBanner(ticket: Ticket, quiet: Boolean, onOpen: () -> Unit, onQuiet: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).background(c.raised, RoundedCornerShape(Radius.Panel)).padding(horizontal = 12.dp, vertical = 10.dp).testTag("chat-banner"),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).tap(onClick = onOpen).testTag("chat-banner-open"), Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.chat_waiting, ticket.contactName), style = MaterialTheme.typography.labelLarge, color = c.dangerFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(ticket.lastMessagePreview.ifEmpty { ticket.displaySubject }, style = MaterialTheme.typography.bodySmall, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        ActionChip(stringResource(R.string.composer_reply), onOpen, tag = "chat-banner-reply", emphasised = true)
        ActionChip(stringResource(if (quiet) R.string.chat_sound_on else R.string.chat_sound_off), onQuiet, tag = "chat-banner-quiet")
        ActionChip("×", onClose, tag = "chat-banner-close")
    }
}
