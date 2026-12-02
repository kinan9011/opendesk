package de.swovo.opendesk.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.R
import de.swovo.opendesk.core.files.AttachmentRefused
import de.swovo.opendesk.core.files.ShareAttachment
import de.swovo.opendesk.core.model.MailAction
import de.swovo.opendesk.core.model.MailAudience
import de.swovo.opendesk.core.model.attachmentFor
import de.swovo.opendesk.core.model.MailThread

import de.swovo.opendesk.core.stores.MailComposeMode
import de.swovo.opendesk.core.stores.mailSenders
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.core.support.SnoozePresets
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.ListDetailHost
import de.swovo.opendesk.ui.components.PickerContent
import de.swovo.opendesk.ui.components.PickerOption
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import de.swovo.opendesk.ui.shortcuts.LocalTypingTracker
import de.swovo.opendesk.ui.shortcuts.ShortcutAction
import de.swovo.opendesk.ui.shortcuts.ShortcutContext
import de.swovo.opendesk.ui.shortcuts.Shortcuts
import de.swovo.opendesk.ui.shortcuts.rememberTypingTracker
import de.swovo.opendesk.ui.shortcuts.toInput
import de.swovo.opendesk.ui.mail.MailEnv
import de.swovo.opendesk.ui.mail.MailListCallbacks
import de.swovo.opendesk.ui.mail.MailListPane
import de.swovo.opendesk.ui.mail.MailThreadActions
import de.swovo.opendesk.ui.mail.MailThreadContent
import de.swovo.opendesk.ui.mail.collabOffText
import de.swovo.opendesk.ui.ticket.LinkLauncher
import de.swovo.opendesk.ui.ticket.email.ImageMode
import de.swovo.opendesk.ui.ticket.email.LinkAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

private sealed interface MailOver {
    data object More : MailOver
    data object Move : MailOver
    data object Label : MailOver
    data object Snooze : MailOver
    data object Assign : MailOver
}

/** The Mail section: boxes, the list and the conversation beside it. Absent while Collab is not available (the shell hides it; a link says why). */
@Composable
fun MailSection(container: AppContainer, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val scope = rememberCoroutineScope()
    val features by container.features.state.collectAsState()
    val state by container.mail.state.collectAsState()
    val request by container.mailRequest.collectAsState()
    val allowed by container.imageGate.allowed.collectAsState()
    val lookups by container.lookups.state.collectAsState()
    val me = container.meRef()
    var selected by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(request) { request?.let { if (Ids.ok(it)) selected = it; container.mailRequest.value = null } }
    var over by remember { mutableStateOf<MailOver?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val sessionState by container.session.state.collectAsState()
    val webBase = sessionState.instance.appOrigin

    if (features.loaded && !features.collabOn) { EmptyState(stringResource(R.string.nav_mail), collabOffText(features.collab), modifier); return }

    fun openCompose(mode: MailComposeMode, t: de.swovo.opendesk.core.stores.MailThreadState, draft: de.swovo.opendesk.core.model.MailMessage? = null) {
        val d = t.detail ?: return
        // Reply to the newest message the person did not write, as the web does; a forward starts from the newest message.
        val last = t.messages.lastOrNull { m -> mode == MailComposeMode.Forward || m.from.email.lowercase() !in state.ownEmails } ?: t.messages.lastOrNull()
        container.openMailCompose(mode, d.thread.id, last, mailSenders(d.account), draft)
    }
    // Hardware keyboard: the list and the open conversation take the web's mail keys; a text field takes its own typing.
    val typing = rememberTypingTracker()
    val shortcuts = remember { Shortcuts() }
    val rootFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keys = remember {
        MailKeyboard(
            ids = { container.mail.state.value.threads.map { it.id } }, openId = { selected }, open = { selected = it },
            starred = { id -> container.mail.state.value.thread(id)?.starred == true }, unread = { id -> container.mail.state.value.thread(id)?.unread == true },
            act = { a, id -> container.scope.launch { try { if (id == selected) container.mailThread(id).act(a) else container.mail.act(listOf(id), a) } catch (c: CancellationException) { throw c } catch (_: Exception) { notice = resources.getString(R.string.mail_action_failed) } } },
            compose = { action, id -> if (id == selected) {
                val t = container.mailThread(id).state.value
                when (action) {
                    de.swovo.opendesk.ui.shortcuts.ShortcutAction.MailReply -> openCompose(MailComposeMode.Reply, t)
                    de.swovo.opendesk.ui.shortcuts.ShortcutAction.MailReplyAll -> openCompose(MailComposeMode.ReplyAll, t)
                    de.swovo.opendesk.ui.shortcuts.ShortcutAction.MailForward -> openCompose(MailComposeMode.Forward, t)
                    else -> Unit
                }
            } },
            focusSearch = { }, close = { selected = null }, picker = { action, id -> if (id == selected) over = if (action == de.swovo.opendesk.ui.shortcuts.ShortcutAction.MailMove) MailOver.Move else MailOver.Label },
        )
    }
    val connect = { LinkLauncher.open(context, LinkAction.Tab(webBase.newBuilder().encodedPath("/settings/mail-accounts").build())) }
    androidx.compose.runtime.CompositionLocalProvider(LocalTypingTracker provides typing) {
    ListDetailHost(
        selected = selected, onSelected = { selected = it; it?.let(keys::opened) }, listWidthDp = 360f,
        modifier = modifier.onPreviewKeyEvent { event ->
            val input = event.toInput() ?: return@onPreviewKeyEvent false
            val context = if (typing.typing) ShortcutContext.Typing else ShortcutContext.Mail
            val action = shortcuts.resolve(input, context) ?: return@onPreviewKeyEvent false
            // In a text field Escape only leaves the field; it never closes the conversation under it.
            if (context == ShortcutContext.Typing && action == ShortcutAction.Escape) { focusManager.clearFocus(); return@onPreviewKeyEvent true }
            keys.handle(action)
        }.focusRequester(rootFocus).focusable(),
        empty = { EmptyState(stringResource(R.string.mail_pick_title), stringResource(R.string.mail_pick_body)) },
        list = { open ->
            MailListPane(state, selected, null, me?.id, MailListCallbacks(
                onBox = container.mail::setBox, onAccount = container.mail::setAccount, onSearch = container.mail::setSearch, onFolder = container.mail::setFolder, onCategory = container.mail::setCategory,
                onLoadMore = { scope.launch { container.mail.loadMore() } }, onRetry = container.mail::reload, onConnect = connect, onCompose = if (me != null && state.accounts.isNotEmpty()) ({ container.openMailCompose(MailComposeMode.New, null, null, mailSenders(state.accounts)) }) else null, onOpen = open,
            ), onRefresh = { container.mail.refresh() })
        },
        detail = { id, _, close ->
            LaunchedEffect(id) { keys.opened(id) }
            if (!Ids.ok(id)) { EmptyState(stringResource(R.string.mail_gone_title), stringResource(R.string.mail_gone_body)); return@ListDetailHost }
            val store = remember(id) { container.mailThread(id) }
            LaunchedEffect(id) { store.restoreDraft(); store.load() }
            DisposableEffect(id) { onDispose { container.closeMailThread(id) } }
            val t by store.state.collectAsState()
            val env = remember(id) {
                MailEnv(
                    apiOrigin = container.session.api.instance.apiUrl, http = container.publicHttp, onLink = { LinkLauncher.open(context, it) }, onLoadImages = { container.imageGate.allow("mail:$it") },
                    onAttachment = { m, a ->
                        val file = m.attachmentFor(a)
                        if (file == null) notice = AttachmentRefused.Reason.Unavailable.message
                        else scope.launch {
                            try { context.startActivity(ShareAttachment.intent(context, container.attachments.download(file))) }
                            catch (e: AttachmentRefused) { notice = e.message } catch (c: CancellationException) { throw c } catch (e: java.io.IOException) { notice = e.userMessage }
                        }
                    },
                )
            }
            fun run(block: suspend () -> Unit) { container.scope.launch { try { block() } catch (c: CancellationException) { throw c } catch (_: Exception) { notice = resources.getString(R.string.mail_action_failed) } } }
            val actions = MailThreadActions(
                onAction = { a -> run { store.act(a); if (a == MailAction.Archive || a == MailAction.Trash || a == MailAction.Spam) close() } }, onMore = { over = MailOver.More },
                onReply = { openCompose(MailComposeMode.Reply, t) }, onReplyAll = { openCompose(MailComposeMode.ReplyAll, t) }, onForward = { openCompose(MailComposeMode.Forward, t) },
                onCommentText = store::setCommentText, onCancelReply = { store.setReplyTo(null) }, onReplyToComment = { store.setReplyTo(it) },
                onSendComment = { store.postComment(emptyList()) }, onDeleteComment = { c -> run { store.deleteComment(c) } }, onClose = close,
                onDraft = { dm -> openCompose(MailComposeMode.Reply, t, draft = dm) },
            )
            MailThreadContent(t, state.account(t.detail?.account?.id), { if ("mail:$it" in allowed) ImageMode.All else ImageMode.OwnOnly }, env, state.ownEmails, me?.id, replyOpen = false, actions = actions)
            val thread = t.thread
            val handles = state.account(t.detail?.account?.id)?.handles == true
            when (over) {
                MailOver.More -> if (thread != null) de.swovo.opendesk.ui.components.OdSheet(onDismiss = { over = null }) {
                    val opts = buildList {
                        add(PickerOption("move", resources.getString(R.string.mail_move))); add(PickerOption("label", resources.getString(R.string.mail_label)))
                        if (handles) { add(PickerOption("done", resources.getString(R.string.mail_done))); add(PickerOption("needs", resources.getString(R.string.mail_needs_action))); add(PickerOption("snooze", resources.getString(R.string.mail_snooze))) }
                        add(PickerOption("assign", resources.getString(R.string.mail_assign)))
                        add(PickerOption("share", resources.getString(if (t.detail?.shares?.isEmpty == false) R.string.mail_unshare else R.string.mail_share_everyone)))
                        add(PickerOption("follow", resources.getString(if (t.detail?.following == true) R.string.mail_unfollow else R.string.mail_follow)))
                    }
                    PickerContent(stringResource(R.string.mail_more), opts) { o ->
                        over = null
                        when (o.id) {
                            "move" -> over = MailOver.Move; "label" -> over = MailOver.Label; "snooze" -> over = MailOver.Snooze; "assign" -> over = MailOver.Assign
                            "done" -> run { store.act(MailAction.Done) }; "needs" -> run { store.act(MailAction.NeedsAction) }
                            "share" -> run { store.share(if (t.detail?.shares?.isEmpty == false) MailAudience() else MailAudience(everyone = true)) }
                            "follow" -> run { store.setFollowing(t.detail?.following != true) }
                        }
                    }
                }
                MailOver.Move -> if (thread != null) de.swovo.opendesk.ui.components.OdSheet(onDismiss = { over = null }) {
                    val folders = state.foldersOf(thread.accountId).filter { !it.isLabel }
                    PickerContent(stringResource(R.string.mail_move), folders.map { PickerOption(it.id, it.name) }) { o -> over = null; run { store.act(MailAction.Move, folderId = o.id) } }
                }
                MailOver.Label -> if (thread != null) de.swovo.opendesk.ui.components.OdSheet(onDismiss = { over = null }) {
                    val labels = state.foldersOf(thread.accountId).filter { it.isLabel }
                    PickerContent(stringResource(R.string.mail_label), labels.map { PickerOption(it.id, it.name, it.id in thread.folderIds) }) { o -> over = null; run { store.act(if (o.selected) MailAction.Unlabel else MailAction.Label, folderId = o.id) } }
                }
                MailOver.Snooze -> de.swovo.opendesk.ui.components.OdSheet(onDismiss = { over = null }) {
                    val presets = SnoozePresets.options(Instant.now(), ZoneId.systemDefault())
                    PickerContent(stringResource(R.string.mail_snooze), presets.map { PickerOption(it.id, resources.getString(when (it.id) { "later" -> R.string.snooze_later; "tomorrow" -> R.string.snooze_tomorrow; else -> R.string.snooze_monday })) }) { o ->
                        over = null; presets.firstOrNull { it.id == o.id }?.let { p -> run { store.act(MailAction.Snooze, until = p.until.toString()) } }
                    }
                }
                MailOver.Assign -> if (thread != null) de.swovo.opendesk.ui.components.OdSheet(onDismiss = { over = null }) {
                    val mine = thread.assignees.map { it.id }
                    PickerContent(stringResource(R.string.mail_assign), lookups.members.filter { it.role.canWrite }.map { PickerOption(it.id, it.user.name.ifEmpty { it.user.email ?: it.id }, it.id in mine) }) { o ->
                        over = null; run { store.assign(if (o.selected) mine - o.id else mine + o.id, lookups.members) }
                    }
                }
                null -> Unit
            }
        },
    )
    }
    LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; androidx.compose.runtime.withFrameNanos { }; runCatching { rootFocus.requestFocus() } }
    val compose by container.mailCompose.collectAsState()
    compose?.let { store ->
        val cs by store.state.collectAsState()
        val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents()) { uris ->
            val source = de.swovo.opendesk.core.files.ContentResolverSource(context.contentResolver)
            store.attach(uris.map { it.toString() }) { uri -> source.name(uri) to source.size(uri) }
        }
        var confirmDiscard by remember(store) { mutableStateOf(false) }
        de.swovo.opendesk.ui.components.OdSheet(onDismiss = { container.closeMailCompose() }, full = true) {
            de.swovo.opendesk.ui.mail.MailComposeContent(store.mode, cs, de.swovo.opendesk.ui.mail.ComposeCallbacks(
                onTo = store::setTo, onCc = store::setCc, onBcc = store::setBcc, onSubject = store::setSubject, onBody = store::setBody,
                onSender = { id -> cs.senders.firstOrNull { it.id == id }?.let(store::setSender) }, onRemoveSignature = store::removeSignature, onAttach = { picker.launch("*/*") },
                onRemoveFile = store::removeFile, onForwardFiles = store::setForwardAttachments,
                onSend = { container.scope.launch { if (store.send().await()) container.closeMailCompose() } }, onDiscard = { confirmDiscard = true }, onClose = { container.closeMailCompose() },
            ))
        }
        if (confirmDiscard) de.swovo.opendesk.ui.components.ConfirmDialog(stringResource(R.string.mail_compose_discard_title), stringResource(R.string.mail_compose_discard_body), stringResource(R.string.mail_compose_discard), { confirmDiscard = false; container.closeMailCompose(discard = true) }, { confirmDiscard = false }, destructive = true)
    }
    notice?.let { n -> de.swovo.opendesk.ui.components.OdSheet(onDismiss = { notice = null }) { de.swovo.opendesk.ui.components.ConfirmContent(stringResource(R.string.nav_mail), n, stringResource(R.string.action_close), { notice = null }, { notice = null }) } }
}
