package de.swovo.opendesk.ui.mail

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Reply
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import de.swovo.opendesk.ui.components.AITag
import de.swovo.opendesk.ui.components.Avatar
import de.swovo.opendesk.ui.components.ChipButton
import de.swovo.opendesk.ui.components.ChromeScreen
import de.swovo.opendesk.ui.components.GlassHeaderBar
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.HeaderPrimaryButton
import de.swovo.opendesk.ui.components.HeaderSearch
import de.swovo.opendesk.ui.components.HideTabBar
import de.swovo.opendesk.ui.components.InkButton
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.Panel
import de.swovo.opendesk.ui.components.SectionLabel
import de.swovo.opendesk.ui.components.SkeletonRows
import de.swovo.opendesk.ui.components.TonePill
import de.swovo.opendesk.ui.directory.DetailFrame
import de.swovo.opendesk.ui.directory.DetailScreen
import de.swovo.opendesk.ui.directory.ListRow
import de.swovo.opendesk.ui.directory.PullRefresh
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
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

/** A conversation in the list (`MailThreadRow`): the sender's avatar with a blue dot while unread, who and when, the subject and a star, a line of the last message, and the marks. Only the API's names and text are shown. */
@Composable
fun MailRow(thread: MailThread, accountLabel: String?, own: Set<String>, selected: Boolean, cursor: Boolean = false, onClick: () -> Unit) {
    val c = OpendeskTheme.colors
    val lead = thread.participants.firstOrNull { it.email.lowercase() !in own } ?: thread.participants.firstOrNull()
    val who = thread.participants.filter { it.email.lowercase() !in own }.ifEmpty { thread.participants }.take(3).joinToString(", ") { it.short }
    val weight = if (thread.unread) FontWeight.SemiBold else FontWeight.Normal
    Box(Modifier.background(if (selected || cursor) c.hover else androidx.compose.ui.graphics.Color.Transparent)) {
        ListRow(
            tag = "mail-row-${thread.id}", onClick = onClick,
            leading = { Avatar(lead?.display?.ifEmpty { null } ?: thread.displaySubject, size = 38.dp, seed = lead?.email ?: thread.id) },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(who, style = OdType.text(15f, weight), color = if (thread.unread) c.fg else c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (thread.hasAttachments) Icon(Icons.Outlined.AttachFile, contentDescription = "Has attachments", tint = c.fg3, modifier = Modifier.size(13.dp))
                Text(MessageTime.format(thread.lastMessageAt), style = OdType.text(12.5f, weight), color = if (thread.unread) c.fg else c.fg3, maxLines = 1)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(thread.displaySubject, style = OdType.text(14f, if (thread.unread) FontWeight.SemiBold else FontWeight.Medium), color = if (thread.unread) c.fg else c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (thread.starred) Icon(Icons.Filled.Star, contentDescription = "Starred", tint = Hue.Amber.solid, modifier = Modifier.size(13.dp))
            }
            if (thread.snippet.isNotEmpty()) Text(thread.snippet, style = OdType.subheadline, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (accountLabel != null || thread.needsAction || thread.commentCount > 0 || thread.assignees.isNotEmpty()) Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                accountLabel?.let { Text(it, style = OdType.mono(11.5f), color = c.fg3, maxLines = 1) }
                if (thread.needsAction) TonePill(stringResource(R.string.mail_needs_action), Hue.Amber)
                if (thread.commentCount > 0) TonePill("${thread.commentCount}", Hue.Violet, icon = Icons.Outlined.ChatBubbleOutline)
                thread.assignees.firstOrNull()?.let { Text(it.displayName, style = OdType.text(12f), color = c.fg3, maxLines = 1) }
            }
        }
        if (thread.unread) Box(Modifier.padding(start = 4.dp, top = 24.dp).size(7.dp).clip(CircleShape).background(Hue.Blue.solid))
    }
}

/** The list pane (`MailView`): the glass header with the search and the new mail button, the boxes, tabs, folders and accounts as chips on the grey, the conversations on the white panel. */
@Composable
fun MailListPane(state: MailState, selected: String?, cursor: String?, me: String?, cb: MailListCallbacks, onRefresh: (suspend () -> Unit)? = null) {
    val c = OpendeskTheme.colors
    var query by remember { mutableStateOf(state.search) }
    ChromeScreen(
        modifier = Modifier.testTag("mail-list"),
        header = {
            Column {
                GlassHeaderBar(
                    title = boxTitle(state.scope.box), subtitle = state.accounts.firstOrNull { it.id == state.scope.accountId }?.label,
                    search = HeaderSearch(query, { query = it; cb.onSearch(it) }, stringResource(R.string.mail_search)),
                    trailing = { cb.onCompose?.let { HeaderPrimaryButton(Icons.Outlined.Edit, stringResource(R.string.mail_new), it, tag = "mail-compose") } },
                )
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    for (box in MailBox.entries) {
                        if (box == MailBox.NeedsAction && !(state.accounts.any { it.handles } || (state.counts.boxes["needs_action"] ?: 0) > 0)) continue
                        val n = state.unread(box)?.takeIf { it > 0 }
                        Chip(boxTitle(box) + (n?.let { " $it" } ?: ""), state.scope.box == box && state.scope.folderId == null, { cb.onBox(box) }, tag = "mail-box-${box.wire}")
                    }
                }
                // A split inbox shows its tabs (Primary and the account's categories); the account's own folders and labels follow, so each is reachable.
                val tabs = state.categoryTabs
                if (tabs.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp)) {
                    tabs.forEach { t -> Chip(t.category.name.ifEmpty { t.category.key } + (t.unread.takeIf { it > 0 }?.let { " $it" } ?: ""), state.activeCategory == t.category.key, { cb.onCategory(t.category.key) }, tag = "mail-category-${t.category.key}") }
                }
                val custom = state.folders.filterKeys { state.scope.accountId == null || it == state.scope.accountId }.values.flatten().filter { it.isCustom }
                if (custom.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp)) {
                    custom.forEach { f -> Chip(f.name.ifEmpty { f.path } + (f.unread.takeIf { it > 0 }?.let { " $it" } ?: ""), state.scope.folderId == f.id, { cb.onFolder(f) }, tag = "mail-folder-${f.id}") }
                }
                if (state.accounts.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp)) {
                    Chip(stringResource(R.string.mail_all_accounts), state.scope.accountId == null, { cb.onAccount(null) }, tag = "mail-account-all")
                    state.accounts.forEach { a -> Chip(a.label, state.scope.accountId == a.id, { cb.onAccount(a.id) }, tag = "mail-account-${a.id}") }
                }
                state.accounts.filter { it.reconnect || it.status == "error" }.take(1).forEach { a ->
                    Notice(stringResource(R.string.mail_account_trouble, a.label), Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("mail-account-trouble"), hue = Hue.Red, icon = Icons.Outlined.ErrorOutline)
                }
            }
        },
    ) {
        val own = state.ownEmails
        when {
            !state.loadedOnce && state.error == null && !(state.accountsLoaded && state.accounts.isEmpty()) -> SkeletonRows()
            state.error != null && state.threads.isEmpty() -> EmptyState(state.error, "", icon = Icons.Outlined.MailOutline, action = { OutlineButton(stringResource(R.string.action_try_again), cb.onRetry, fullWidth = false, height = 38.dp, tag = "mail-retry") })
            state.accountsLoaded && state.accounts.isEmpty() -> EmptyState(stringResource(R.string.mail_no_accounts_title), stringResource(R.string.mail_no_accounts_body), icon = Icons.Outlined.MailOutline, action = { InkButton(stringResource(R.string.mail_connect), cb.onConnect, fullWidth = false, tag = "mail-connect") })
            state.loadedOnce && state.threads.isEmpty() -> EmptyState(stringResource(R.string.mail_empty_title), stringResource(R.string.mail_empty_body), icon = Icons.Outlined.MailOutline)
            else -> PullRefresh(onRefresh) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalTabBarInset.current + 16.dp)) {
                    items(state.threads, key = { it.id }) { t ->
                        MailRow(t, if (state.spansAccounts || state.scope.box.reachesBeyondAccounts) state.account(t.accountId)?.label else null, own, selected == t.id, cursor == t.id, onClick = { cb.onOpen(t.id) })
                        Hairline(inset = 66.dp)
                    }
                    if (state.nextCursor != null) item { OutlineButton(stringResource(R.string.mail_load_more), cb.onLoadMore, Modifier.padding(16.dp), height = 40.dp, tag = "mail-more") }
                }
            }
        }
    }
}

/** What a message card needs from outside: where our own files live, the HTTP client for them, and what to do with a tap. */
class MailEnv(val apiOrigin: HttpUrl, val http: OkHttpClient, val onLink: (LinkAction) -> Unit, val onLoadImages: (messageId: String) -> Unit, val onAttachment: (MailMessage, MailAttachment) -> Unit)

/**
 * One message: who and when, then the body, on a white card. Stored HTML goes only to the sandboxed [EmailWebView] (JavaScript off, a CSP, every
 * request answered by the app, images from other sites held back until this message's banner is tapped, links judged by the link
 * policy). A message with no HTML shows its text as a plain [Text]. Nothing else in the app renders mail.
 */
@Composable
fun MailMessageCard(message: MailMessage, images: ImageMode, env: MailEnv, own: Set<String>) {
    val c = OpendeskTheme.colors
    Panel(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).testTag("mail-message-${message.id}")) {
        Column(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(message.from.display, size = 30.dp, seed = message.from.email)
                Text(message.from.display, style = OdType.text(14.5f, FontWeight.SemiBold), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                message.draftedByAi?.let { AITag() }
                Text(MessageTime.format(message.sentAt), style = OdType.text(12f), color = c.fg3)
            }
            if (message.to.isNotEmpty()) Text(stringResource(R.string.mail_to, message.to.joinToString(", ") { it.display }), style = OdType.footnote, color = c.fg3)
            if (message.cc.isNotEmpty()) Text(stringResource(R.string.mail_cc, message.cc.joinToString(", ") { it.display }), style = OdType.footnote, color = c.fg3)
            val html = message.bodyHtml
            if (html.isNotBlank()) {
                if (images == ImageMode.OwnOnly && EmailDocument.mayHoldRemoteContent(html)) {
                    Row(Modifier.fillMaxWidth().background(c.sunken, RoundedCornerShape(OdRadius.Control)).padding(start = 10.dp, top = 2.dp, bottom = 2.dp, end = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text(stringResource(R.string.mail_images_hidden), style = OdType.footnote, color = c.fg3, modifier = Modifier.weight(1f))
                        ChipButton(stringResource(R.string.mail_load_images), { env.onLoadImages(message.id) }, tag = "mail-load-images-${message.id}")
                    }
                }
                EmailWebView(html, images, env.apiOrigin, emailTheme(), env.http, env.onLink)
            } else if (message.bodyText.isNotBlank()) {
                Text(message.bodyText, style = OdType.body, color = c.fg, modifier = Modifier.testTag("mail-text-${message.id}"))
            }
            for (a in message.files) {
                Row(Modifier.fillMaxWidth().background(c.sunken, RoundedCornerShape(OdRadius.Control)).tap { env.onAttachment(message, a) }.padding(horizontal = 10.dp, vertical = 8.dp).testTag("mail-attachment-${a.id}"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Icon(Icons.Outlined.AttachFile, contentDescription = null, tint = c.fg3, modifier = Modifier.size(15.dp))
                    Text(AttachmentPolicy.cleanFilename(a.filename), style = OdType.callout, color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(sizeText(a.size), style = OdType.mono(11.5f), color = c.fg3)
                }
            }
        }
    }
}

@Composable
private fun CommentView(comment: MailComment, onReply: () -> Unit, onDelete: (() -> Unit)?) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).background(Hue.Violet.soft, RoundedCornerShape(OdRadius.Control)).border(1.dp, Hue.Violet.line, RoundedCornerShape(OdRadius.Control)).padding(10.dp).testTag("mail-comment-${comment.id}"), Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(comment.author?.displayName.orEmpty(), style = OdType.text(14f, FontWeight.SemiBold), color = c.fg, modifier = Modifier.weight(1f))
            Text(MessageTime.format(comment.createdAt), style = OdType.text(12f), color = c.fg3)
        }
        comment.parent?.let { Text(it.excerpt, style = OdType.footnote, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        // A comment is the team's own text, stored as the editor's HTML: shown as text, never rendered.
        Text(HtmlText.toPlain(comment.bodyHtml), style = OdType.callout, color = c.fg)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.mail_reply), style = OdType.text(13f, FontWeight.Medium), color = c.fg2, modifier = Modifier.tap(onClick = onReply).padding(4.dp).testTag("mail-comment-reply-${comment.id}"))
            if (onDelete != null) Text(stringResource(R.string.mail_comment_delete), style = OdType.text(13f, FontWeight.Medium), color = c.fg2, modifier = Modifier.tap(onClick = onDelete).padding(4.dp).testTag("mail-comment-delete-${comment.id}"))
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
    Column(Modifier.fillMaxWidth().background(c.surface).testTag("comment-bar")) {
        Hairline()
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp)) {
            replyTo?.let { r ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.mail_comment_replying) + ": " + HtmlText.toPlain(r.bodyHtml).lines().firstOrNull().orEmpty(), style = OdType.footnote, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.mail_comment_cancel_reply), style = OdType.text(13f, FontWeight.Medium), color = c.fg, modifier = Modifier.tap(onClick = onCancelReply).padding(4.dp).testTag("comment-cancel-reply"))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                OutlinedTextField(
                    text, onText, placeholder = { Text(stringResource(R.string.mail_comment_hint)) }, minLines = 1, maxLines = if (text.isEmpty()) 1 else 5, shape = RoundedCornerShape(OdRadius.Control),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = true), modifier = Modifier.weight(1f).trackTyping().testTag("comment-input"),
                )
                if (count > 0 && text.isEmpty()) TonePill("$count", Hue.Violet, Modifier.padding(bottom = 14.dp), icon = Icons.Outlined.ChatBubbleOutline)
                if (text.isNotBlank()) InkButton(stringResource(R.string.mail_comment_send), onSend, busy = busy, fullWidth = false, tag = "comment-send")
            }
            error?.let { Text(it, style = OdType.footnote, color = c.dangerFg, modifier = Modifier.testTag("comment-error")) }
        }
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
        state.gone -> DetailScreen(stringResource(R.string.nav_mail), actions.onClose) { EmptyState(stringResource(R.string.mail_gone_title), stringResource(R.string.mail_gone_body), icon = Icons.Outlined.MailOutline) }
        d == null -> if (state.error != null) DetailScreen(stringResource(R.string.nav_mail), actions.onClose) { EmptyState(state.error, "", icon = Icons.Outlined.MailOutline) } else Unit
        else -> DetailFrame(stringResource(R.string.nav_mail), actions.onClose) {
            // The comment bar and the reply buttons are pinned at the bottom of the window: the floating tab bar steps aside.
            HideTabBar(true)
            Column(Modifier.weight(1f).fillMaxWidth().testTag("mail-thread")) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
                        Text(d.thread.displaySubject, style = OdType.text(22f, FontWeight.SemiBold, -0.02f), color = c.fg, modifier = Modifier.semantics { heading() })
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(d.account.label, style = OdType.mono(12f), color = c.fg3)
                            val shared = account?.isPrivate == false || d.thread.shared
                            TonePill(stringResource(if (shared) R.string.mail_shared else R.string.mail_private), if (shared) Hue.Teal else Hue.Gray)
                        }
                    }
                    if (d.canAct) ActionRow(d.thread, actions)
                    state.messages.forEach { m -> MailMessageCard(m, images(m.id), env, own) }
                    // A draft is continued in the composer, never shown through the mail view.
                    if (d.canAct) state.drafts.forEach { dm ->
                        Text(stringResource(R.string.mail_continue_draft, dm.subject.ifEmpty { stringResource(R.string.mail_no_subject) }), style = OdType.text(14f, FontWeight.SemiBold), color = c.info,
                            modifier = Modifier.fillMaxWidth().tap { actions.onDraft(dm) }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("mail-draft-${dm.id}"))
                    }
                    if (d.comments.isNotEmpty()) SectionLabel(stringResource(R.string.mail_comments), Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    d.comments.forEach { cm -> CommentView(cm, { actions.onReplyToComment(cm.id) }, if (cm.author?.id == meId) ({ actions.onDeleteComment(cm) }) else null) }
                }
                if (d.canAct) {
                    CommentBar(state.commentText, d.comments.firstOrNull { it.id == state.replyTo }, state.commentBusy, state.commentError, d.comments.size, actions.onCommentText, actions.onCancelReply, actions.onSendComment)
                    // The reply buttons step aside while a reply is open.
                    if (!replyOpen) Row(Modifier.fillMaxWidth().background(c.surface).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
                        InkButton(stringResource(R.string.mail_reply), actions.onReply, Modifier.weight(1f), icon = Icons.Outlined.Reply, tag = "mail-reply")
                        OutlineButton(stringResource(R.string.mail_reply_all), actions.onReplyAll, Modifier.weight(1f), tag = "mail-reply-all")
                        OutlineButton(stringResource(R.string.mail_forward), actions.onForward, Modifier.weight(1f), tag = "mail-forward")
                    }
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
