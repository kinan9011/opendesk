package de.swovo.opendesk.ui.wiki

import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.TonePill
import de.swovo.opendesk.ui.theme.Hue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.WikiThread
import de.swovo.opendesk.core.stores.WikiPageState
import de.swovo.opendesk.core.support.RelativeTime
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.richhtml.RichHtml
import de.swovo.opendesk.ui.richhtml.RichKind
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** What a person can do with comments: reply (the text stays in the box until [done] says it was sent), resolve or reopen, delete their own. Null for a viewer. */
class CommentActions(
    val onReply: (threadId: String, text: String, done: (Boolean) -> Unit) -> Unit,
    val onResolve: (threadId: String, resolved: Boolean) -> Unit,
    val onDelete: (commentId: String) -> Unit,
    val meId: String?,
    val isAdmin: Boolean,
)

/** The comment threads of a page, open ones first. Every comment body goes to the sandboxed view; author names and the quote are text. */
@Composable
fun WikiCommentsContent(state: WikiPageState, env: RichEnv, nowMs: Long, onRetry: () -> Unit, modifier: Modifier = Modifier, highlight: String? = null, actions: CommentActions? = null, extra: @Composable () -> Unit = {}) {
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxWidth().testTag("wiki-comments"), Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.wiki_comments), style = MaterialTheme.typography.titleSmall)
        if (state.following) TonePill(stringResource(R.string.wiki_following), Hue.Blue)
        state.commentsError?.let { Text(it, color = c.dangerFg, style = MaterialTheme.typography.bodySmall); OutlineButton(stringResource(R.string.action_try_again), onRetry, tag = "wiki-comments-retry") }
        val (resolved, open) = state.threads.partition { it.resolved }
        if (state.threads.isEmpty() && state.commentsError == null && !state.commentsLoading) Text(stringResource(R.string.wiki_no_comments), style = MaterialTheme.typography.bodySmall, color = c.fg3, modifier = Modifier.testTag("wiki-no-comments"))
        open.forEach { Thread(it, env, nowMs, it.id == highlight, actions) }
        if (resolved.isNotEmpty()) { Text(stringResource(R.string.wiki_resolved), style = MaterialTheme.typography.labelMedium, color = c.fg3); resolved.forEach { Thread(it, env, nowMs, it.id == highlight, actions) } }
        extra()
    }
}

@Composable
private fun Thread(thread: WikiThread, env: RichEnv, nowMs: Long, highlighted: Boolean, actions: CommentActions?) {
    val c = OpendeskTheme.colors
    var replying by remember(thread.id) { mutableStateOf(false) }
    var reply by remember(thread.id) { mutableStateOf("") }
    var sending by remember(thread.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().then(if (highlighted) Modifier.background(c.sunken) else Modifier).testTag("wiki-thread-${thread.id}"), Arrangement.spacedBy(6.dp)) {
        if (thread.inline && thread.quote.isNotBlank()) Text("“${thread.quote.take(200)}”", style = MaterialTheme.typography.bodySmall, color = c.fg3)
        thread.comments.forEach { comment ->
            Column(Modifier.padding(start = 4.dp), Arrangement.spacedBy(2.dp)) {
                Text("${comment.author?.displayName ?: ""} ${RelativeTime.ago(comment.createdAt, nowMs)}".trim(), style = MaterialTheme.typography.labelSmall, color = c.fg3)
                RichHtml(comment.bodyHtml, "comment:${comment.id}", env, RichKind.Comment)
                if (actions != null && (comment.author?.id == actions.meId || actions.isAdmin)) ActionChip(stringResource(R.string.wiki_comment_delete), { actions.onDelete(comment.id) }, tag = "comment-delete-${comment.id}")
            }
        }
        if (actions != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(stringResource(R.string.wiki_comment_reply), replying, { replying = !replying }, tag = "thread-reply-${thread.id}")
                ActionChip(stringResource(if (thread.resolved) R.string.wiki_comment_reopen else R.string.wiki_comment_resolve), { actions.onResolve(thread.id, !thread.resolved) }, tag = "thread-resolve-${thread.id}")
            }
            if (replying) CommentComposer(reply, { reply = it }, sending, { sending = true; actions.onReply(thread.id, reply) { ok -> sending = false; if (ok) { reply = ""; replying = false } } }, tag = "thread-${thread.id}")
        }
        Hairline()
    }
}
