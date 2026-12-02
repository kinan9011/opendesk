package de.swovo.opendesk.ui.mail

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.files.AttachmentPolicy
import de.swovo.opendesk.core.model.CollabStatus
import de.swovo.opendesk.core.model.MailAccount
import de.swovo.opendesk.core.model.MailAttachment
import de.swovo.opendesk.core.model.MailBox
import de.swovo.opendesk.core.model.MailComment
import de.swovo.opendesk.core.model.MailMessage
import de.swovo.opendesk.core.model.MailThread
import de.swovo.opendesk.core.stores.MailState
import de.swovo.opendesk.core.stores.MailThreadState
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.core.support.MessageTime
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius
import de.swovo.opendesk.ui.ticket.emailTheme
import de.swovo.opendesk.ui.ticket.email.EmailDocument
import de.swovo.opendesk.ui.ticket.email.EmailWebView
import de.swovo.opendesk.ui.ticket.email.ImageMode
import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.ui.ticket.sizeText
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/** Why Collab is not available, by the reason the API gave. Never a plan's name. */
@Composable
fun collabOffText(status: CollabStatus?): String = stringResource(
    when (status?.reason) { "instance_disabled" -> R.string.mail_off_instance; "plan" -> R.string.mail_off_plan; "workspace_disabled" -> R.string.mail_off_workspace; else -> R.string.mail_off_unknown },
)

@Composable
private fun boxTitle(box: MailBox): String = when (box) {
    MailBox.Inbox -> "Inbox"; MailBox.Unread -> "Unread"; MailBox.Starred -> "Starred"; MailBox.Sent -> "Sent"; MailBox.Drafts -> stringResource(R.string.mail_drafts)
    MailBox.Archive -> "Archive"; MailBox.Trash -> "Trash"; MailBox.Spam -> "Spam"; MailBox.All -> "All mail"; MailBox.Shared -> "Shared with me"
    MailBox.Assigned -> "Assigned to me"; MailBox.Mentions -> "Mentions"; MailBox.Snoozed -> "Snoozed"; MailBox.NeedsAction -> stringResource(R.string.mail_needs_action)
}

class MailListCallbacks(
    val onBox: (MailBox) -> Unit, val onAccount: (String?) -> Unit, val onSearch: (String) -> Unit, val onLoadMore: () -> Unit, val onRetry: () -> Unit,
    val onConnect: () -> Unit, val onCompose: (() -> Unit)?, val onOpen: (String) -> Unit,
    val onFolder: (de.swovo.opendesk.core.model.MailFolder) -> Unit = {}, val onCategory: (String) -> Unit = {},
)

/** A conversation in the list: who wrote, the subject, a line of the last message; bold while unread. Only the API's names and text are shown. */
@Composable
fun MailRow(thread: MailThread, accountLabel: String?, own: Set<String>, selected: Boolean, cursor: Boolean = false, onClick: () -> Unit) {
    val c = OpendeskTheme.colors
    val who = thread.participants.filter { it.email.lowercase() !in own }.ifEmpty { thread.participants }.take(3).joinToString(", ") { it.short }
    Column(
        Modifier.fillMaxWidth().background(if (selected) c.active else if (cursor) c.hover else c.surface).tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp).testTag("mail-row-${thread.id}"),
        Arrangement.spacedBy(2.dp),
    ) {
        val weight = if (thread.unread) FontWeight.SemiBold else FontWeight.Normal
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(who, style = MaterialTheme.typography.labelLarge, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (thread.starred) Text("★", color = c.warnText)
            Text(MessageTime.format(thread.lastMessageAt), style = MaterialTheme.typography.labelSmall, color = c.fg3)
        }
        Text(thread.displaySubject, style = MaterialTheme.typography.bodyMedium, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (thread.snippet.isNotEmpty()) Text(thread.snippet, style = MaterialTheme.typography.bodySmall, color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            accountLabel?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.fg3, maxLines = 1) }
            if (thread.needsAction) Pill(stringResource(R.string.mail_needs_action), Tone.Warn)
            if (thread.commentCount > 0) Pill("${thread.commentCount}", Tone.Violet)
            if (thread.hasAttachments) Text("📎", style = MaterialTheme.typography.labelSmall)
            thread.assignees.firstOrNull()?.let { Text(it.displayName, style = MaterialTheme.typography.labelSmall, color = c.fg3, maxLines = 1) }
        }
    }
}

@Composable
fun MailListPane(state: MailState, selected: String?, cursor: String?, me: String?, cb: MailListCallbacks) {
    val c = OpendeskTheme.colors
    var query by remember { mutableStateOf(state.search) }
    Column(Modifier.fillMaxSize().testTag("mail-list")) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            for (box in MailBox.entries) {
                if (box == MailBox.NeedsAction && !(state.accounts.any { it.handles } || (state.counts.boxes["needs_action"] ?: 0) > 0)) continue
                val n = state.unread(box)?.takeIf { it > 0 }
                Chip(boxTitle(box) + (n?.let { " $it" } ?: ""), state.scope.box == box && state.scope.folderId == null, { cb.onBox(box) }, tag = "mail-box-${box.wire}")
            }
        }
        // A split inbox shows its tabs (Primary and the account's categories); the account's own folders and labels follow, so each is reachable.
        val tabs = state.categoryTabs
        if (tabs.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), Arrangement.spacedBy(6.dp)) {
            tabs.forEach { t -> Chip(t.category.name.ifEmpty { t.category.key } + (t.unread.takeIf { it > 0 }?.let { " $it" } ?: ""), state.activeCategory == t.category.key, { cb.onCategory(t.category.key) }, tag = "mail-category-${t.category.key}") }
        }
        val custom = state.folders.filterKeys { state.scope.accountId == null || it == state.scope.accountId }.values.flatten().filter { it.isCustom }
        if (custom.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), Arrangement.spacedBy(6.dp)) {
            custom.forEach { f -> Chip(f.name.ifEmpty { f.path } + (f.unread.takeIf { it > 0 }?.let { " $it" } ?: ""), state.scope.folderId == f.id, { cb.onFolder(f) }, tag = "mail-folder-${f.id}") }
        }
        if (state.accounts.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp)) {
            Chip(stringResource(R.string.mail_all_accounts), state.scope.accountId == null, { cb.onAccount(null) }, tag = "mail-account-all")
            state.accounts.forEach { a -> Chip(a.label, state.scope.accountId == a.id, { cb.onAccount(a.id) }, tag = "mail-account-${a.id}") }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it; cb.onSearch(it) }, singleLine = true, placeholder = { Text(stringResource(R.string.mail_search)) }, modifier = Modifier.weight(1f).trackTyping().testTag("mail-search"))
            cb.onCompose?.let { ActionChip(stringResource(R.string.mail_new), it, tag = "mail-compose") }
        }
        state.accounts.filter { it.reconnect || it.status == "error" }.take(1).forEach { a ->
            Text(stringResource(R.string.mail_account_trouble, a.label), style = MaterialTheme.typography.labelMedium, color = c.dangerFg, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("mail-account-trouble"))
        }
        val own = state.ownEmails
        when {
            state.error != null && state.threads.isEmpty() -> EmptyState(state.error, "", action = { SecondaryButton(stringResource(R.string.action_try_again), cb.onRetry, tag = "mail-retry") })
            state.accountsLoaded && state.accounts.isEmpty() -> EmptyState(stringResource(R.string.mail_no_accounts_title), stringResource(R.string.mail_no_accounts_body), action = { PrimaryButton(stringResource(R.string.mail_connect), cb.onConnect, tag = "mail-connect") })
            state.loadedOnce && state.threads.isEmpty() -> EmptyState(stringResource(R.string.mail_empty_title), stringResource(R.string.mail_empty_body))
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(state.threads, key = { it.id }) { t ->
                    MailRow(t, if (state.spansAccounts || state.scope.box.reachesBeyondAccounts) state.account(t.accountId)?.label else null, own, selected == t.id, cursor == t.id, onClick = { cb.onOpen(t.id) })
                    HorizontalDivider(color = c.line)
                }
                if (state.nextCursor != null) item { SecondaryButton(stringResource(R.string.mail_load_more), cb.onLoadMore, Modifier.padding(16.dp), tag = "mail-more") }
            }
        }
    }
}

/** What a message card needs from outside: where our own files live, the HTTP client for them, and what to do with a tap. */
class MailEnv(val apiOrigin: HttpUrl, val http: OkHttpClient, val onLink: (LinkAction) -> Unit, val onLoadImages: (messageId: String) -> Unit, val onAttachment: (MailMessage, MailAttachment) -> Unit)

/**
 * One message: who and when, then the body. Stored HTML goes only to the sandboxed [EmailWebView] (JavaScript off, a CSP, every
 * request answered by the app, images from other sites held back until this message's banner is tapped, links judged by the link
 * policy). A message with no HTML shows its text as a plain [Text]. Nothing else in the app renders mail.
 */
@Composable
fun MailMessageCard(message: MailMessage, images: ImageMode, env: MailEnv, own: Set<String>) {
    val c = OpendeskTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).background(c.surface, RoundedCornerShape(Radius.Control)).padding(12.dp).testTag("mail-message-${message.id}"),
        Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message.from.display, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            message.draftedByAi?.let { Pill("Ollie", Tone.Violet) }
            Text(MessageTime.format(message.sentAt), style = MaterialTheme.typography.labelSmall, color = c.fg3)
        }
        if (message.to.isNotEmpty()) Text(stringResource(R.string.mail_to, message.to.joinToString(", ") { it.display }), style = MaterialTheme.typography.labelSmall, color = c.fg3)
        if (message.cc.isNotEmpty()) Text(stringResource(R.string.mail_cc, message.cc.joinToString(", ") { it.display }), style = MaterialTheme.typography.labelSmall, color = c.fg3)
        val html = message.bodyHtml
        if (html.isNotBlank()) {
            if (images == ImageMode.OwnOnly && EmailDocument.mayHoldRemoteContent(html)) {
                Row(Modifier.fillMaxWidth().background(c.sunken, RoundedCornerShape(Radius.Small)).padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(stringResource(R.string.mail_images_hidden), style = MaterialTheme.typography.labelSmall, color = c.fg3, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.mail_load_images), style = MaterialTheme.typography.labelMedium, color = c.fg, modifier = Modifier.tap { env.onLoadImages(message.id) }.padding(4.dp).testTag("mail-load-images-${message.id}"))
                }
            }
            EmailWebView(html, images, env.apiOrigin, emailTheme(), env.http, env.onLink)
        } else if (message.bodyText.isNotBlank()) {
            Text(message.bodyText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("mail-text-${message.id}"))
        }
        for (a in message.files) {
            Row(Modifier.fillMaxWidth().background(c.sunken, RoundedCornerShape(Radius.Small)).tap { env.onAttachment(message, a) }.padding(horizontal = 10.dp, vertical = 8.dp).testTag("mail-attachment-${a.id}"), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(AttachmentPolicy.cleanFilename(a.filename), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(sizeText(a.size), style = MaterialTheme.typography.labelSmall, color = c.fg3)
            }
        }
    }
}

@Composable
private fun CommentView(comment: MailComment, onReply: () -> Unit, onDelete: (() -> Unit)?) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).background(c.violet.copy(alpha = 0.06f), RoundedCornerShape(Radius.Control)).padding(10.dp).testTag("mail-comment-${comment.id}")) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(comment.author?.displayName.orEmpty(), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text(MessageTime.format(comment.createdAt), style = MaterialTheme.typography.labelSmall, color = c.fg3)
        }
        comment.parent?.let { Text(it.excerpt, style = MaterialTheme.typography.labelSmall, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        // A comment is the team's own text, stored as the editor's HTML: shown as text, never rendered.
        Text(HtmlText.toPlain(comment.bodyHtml), style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.mail_reply), style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.tap(onClick = onReply).padding(4.dp).testTag("mail-comment-reply-${comment.id}"))
            if (onDelete != null) Text(stringResource(R.string.mail_comment_delete), style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.tap(onClick = onDelete).padding(4.dp).testTag("mail-comment-delete-${comment.id}"))
        }
    }
}

/**
 * The comment bar pinned under the conversation (web `CommentBar`): one line until it is used, the unsent comment kept per conversation
 * by the store, a quote of the comment being answered, and the reply buttons stepping aside while a reply to the mail is open.
 */
@Composable
fun CommentBar(text: String, replyTo: MailComment?, busy: Boolean, error: String?, count: Int, onText: (String) -> Unit, onCancelReply: () -> Unit, onSend: () -> Unit) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxWidth().background(c.raised).padding(horizontal = 12.dp, vertical = 6.dp).testTag("comment-bar"), Arrangement.spacedBy(4.dp)) {
        replyTo?.let { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.mail_comment_replying) + ": " + HtmlText.toPlain(r.bodyHtml).lines().firstOrNull().orEmpty(), style = MaterialTheme.typography.labelSmall, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.mail_comment_cancel_reply), style = MaterialTheme.typography.labelMedium, modifier = Modifier.tap(onClick = onCancelReply).padding(4.dp).testTag("comment-cancel-reply"))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(
                text, onText, placeholder = { Text(stringResource(R.string.mail_comment_hint)) }, minLines = 1, maxLines = if (text.isEmpty()) 1 else 5,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = true), modifier = Modifier.weight(1f).trackTyping().testTag("comment-input"),
            )
            if (count > 0 && text.isEmpty()) Pill("$count", Tone.Violet)
            if (text.isNotBlank()) PrimaryButton(stringResource(R.string.mail_comment_send), onSend, busy = busy, tag = "comment-send")
        }
        error?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.dangerFg, modifier = Modifier.testTag("comment-error")) }
    }
}

class MailThreadActions(
    val onAction: (de.swovo.opendesk.core.model.MailAction) -> Unit,
    val onMore: () -> Unit,
    val onReply: () -> Unit, val onReplyAll: () -> Unit, val onForward: () -> Unit,
    val onCommentText: (String) -> Unit, val onCancelReply: () -> Unit, val onReplyToComment: (String) -> Unit, val onSendComment: () -> Unit, val onDeleteComment: (MailComment) -> Unit,
    val onClose: (() -> Unit)?,
    val onDraft: (MailMessage) -> Unit = {},
)

/** The conversation: header, actions, messages, comments, and under them the pinned comment bar and the reply buttons. */
@Composable
fun MailThreadContent(state: MailThreadState, account: MailAccount?, images: (String) -> ImageMode, env: MailEnv, own: Set<String>, meId: String?, replyOpen: Boolean, actions: MailThreadActions) {
    val c = OpendeskTheme.colors
    val d = state.detail
    when {
        state.gone -> EmptyState(stringResource(R.string.mail_gone_title), stringResource(R.string.mail_gone_body))
        d == null -> if (state.error != null) EmptyState(state.error, "") else Unit
        else -> Column(Modifier.fillMaxSize().testTag("mail-thread")) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
                    Text(d.thread.displaySubject, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(d.account.label, style = MaterialTheme.typography.labelSmall, color = c.fg3)
                        Pill(stringResource(if (account?.isPrivate == false || d.thread.shared) R.string.mail_shared else R.string.mail_private))
                    }
                }
                if (d.canAct) ActionRow(d.thread, actions)
                state.messages.forEach { m -> MailMessageCard(m, images(m.id), env, own) }
                // A draft is continued in the composer, never shown through the mail view.
                if (d.canAct) state.drafts.forEach { dm ->
                    Text(stringResource(R.string.mail_continue_draft, dm.subject.ifEmpty { stringResource(R.string.mail_no_subject) }), style = MaterialTheme.typography.labelLarge, color = c.info,
                        modifier = Modifier.fillMaxWidth().tap { actions.onDraft(dm) }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("mail-draft-${dm.id}"))
                }
                if (d.comments.isNotEmpty()) Text(stringResource(R.string.mail_comments), style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                d.comments.forEach { cm -> CommentView(cm, { actions.onReplyToComment(cm.id) }, if (cm.author?.id == meId) ({ actions.onDeleteComment(cm) }) else null) }
            }
            if (d.canAct) {
                CommentBar(state.commentText, d.comments.firstOrNull { it.id == state.replyTo }, state.commentBusy, state.commentError, d.comments.size, actions.onCommentText, actions.onCancelReply, actions.onSendComment)
                // The reply buttons step aside while a reply is open.
                if (!replyOpen) Row(Modifier.fillMaxWidth().background(c.raised).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(stringResource(R.string.mail_reply), actions.onReply, Modifier.weight(1f), tag = "mail-reply")
                    SecondaryButton(stringResource(R.string.mail_reply_all), actions.onReplyAll, Modifier.weight(1f), tag = "mail-reply-all")
                    SecondaryButton(stringResource(R.string.mail_forward), actions.onForward, Modifier.weight(1f), tag = "mail-forward")
                }
            }
        }
    }
}

@Composable
private fun ActionRow(t: MailThread, a: MailThreadActions) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp)) {
        ActionChip(stringResource(R.string.mail_archive), { a.onAction(de.swovo.opendesk.core.model.MailAction.Archive) }, tag = "mail-act-archive")
        ActionChip(stringResource(R.string.mail_trash), { a.onAction(de.swovo.opendesk.core.model.MailAction.Trash) }, tag = "mail-act-trash")
        ActionChip(stringResource(R.string.mail_spam), { a.onAction(de.swovo.opendesk.core.model.MailAction.Spam) }, tag = "mail-act-spam")
        Chip(stringResource(if (t.starred) R.string.mail_unstar else R.string.mail_star), t.starred, { a.onAction(if (t.starred) de.swovo.opendesk.core.model.MailAction.Unstar else de.swovo.opendesk.core.model.MailAction.Star) }, tag = "mail-act-star")
        ActionChip(stringResource(if (t.unread) R.string.mail_mark_read else R.string.mail_mark_unread), { a.onAction(if (t.unread) de.swovo.opendesk.core.model.MailAction.Read else de.swovo.opendesk.core.model.MailAction.Unread) }, tag = "mail-act-read")
        ActionChip(stringResource(R.string.mail_more), a.onMore, tag = "mail-act-more")
    }
}
