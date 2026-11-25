package de.swovo.opendesk.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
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
import de.swovo.opendesk.core.files.ContentResolverSource
import de.swovo.opendesk.core.files.ShareAttachment
import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.SideThread
import de.swovo.opendesk.core.model.ThreadStatus
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.PresenceState
import de.swovo.opendesk.ui.ticket.LiveStrip
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.ui.components.ConfirmContent
import de.swovo.opendesk.ui.components.PickerContent
import de.swovo.opendesk.ui.components.PickerOption
import de.swovo.opendesk.ui.inbox.InboxLayout
import de.swovo.opendesk.ui.shortcuts.ShortcutAction
import de.swovo.opendesk.ui.ticket.Composer
import de.swovo.opendesk.ui.ticket.ComposerCallbacks
import de.swovo.opendesk.ui.ticket.EditNoteContent
import de.swovo.opendesk.ui.ticket.LinkLauncher
import de.swovo.opendesk.ui.ticket.MessageEnv
import de.swovo.opendesk.ui.ticket.NewThreadContent
import de.swovo.opendesk.ui.ticket.ThreadContent
import de.swovo.opendesk.ui.ticket.TicketActionDialogs
import de.swovo.opendesk.ui.ticket.TicketActionsController
import de.swovo.opendesk.ui.ticket.TicketPane
import de.swovo.opendesk.ui.ticket.email.ImageMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What the person is doing in a dialog over the ticket. */
private sealed interface Over {
    data class Thread(val id: String) : Over
    data object NewThread : Over
    data class EditNote(val message: Message) : Over
    data class DeleteMessage(val message: Message) : Over
    data class Retract(val message: Message) : Over
    data object SavedReplies : Over
    data class Preview(val text: String) : Over
}

/** One ticket: its store, its reply bar, the sandboxed message environment, the attachment share, and the dialogs over it. */
@Composable
fun TicketSection(container: AppContainer, id: String, layout: InboxLayout, close: () -> Unit, open: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(id) { container.openTicket(id) }
    val composer = remember(id) { container.composerFor(id, store) }
    DisposableEffect(id) { onDispose { container.closeTicket(id) } }
    LaunchedEffect(id) { store.load(); store.loadAround(); composer.restore() }
    val state by store.state.collectAsState()
    // A key pressed on a list row (reply, snooze) opened this ticket: it runs once the ticket has loaded and the bar and dialogs exist.
    LaunchedEffect(id, state.ticket != null) { if (state.ticket != null) container.ticketKeys.takePending().forEach { action -> if (container.composerKeys?.invoke(action) != true) container.ticketActions?.handle(action) } }
    val composerState by composer.state.collectAsState()
    val allowed by container.imageGate.allowed.collectAsState()
    val lookups by container.lookups.state.collectAsState()
    LaunchedEffect(id, state.ticket?.contact?.id) { if (state.ticket != null) container.realtime.setActiveTicket(id, state.ticket?.contact?.id) }
    var notice by remember { mutableStateOf<String?>(null) }
    var over by remember { mutableStateOf<Over?>(null) }
    val me = container.meRef()
    val apiOrigin = container.session.api.instance.apiUrl

    fun guard(block: suspend () -> Unit) {
        scope.launch {
            try { block() } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) { notice = error.userMessage }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        val source = ContentResolverSource(context.contentResolver)
        composer.attach(uris.map { it.toString() }) { uri -> source.name(uri) to source.size(uri) }
    }

    val patch: (TicketPatch) -> Unit = { change -> guard { store.patch(change, lookups.members, me)?.let(container.inbox::place) } }
    val controller = remember(id) { TicketActionsController(patch, { store.state.value.ticket }, { container.meRef()?.id }) }
    DisposableEffect(controller) { container.ticketActions = controller; onDispose { if (container.ticketActions === controller) container.ticketActions = null } }

    // Others on the ticket see that a reply is being written.
    LaunchedEffect(id, composerState.open && composerState.text.isNotBlank()) {
        container.realtime.setPresenceState(if (composerState.open && composerState.text.isNotBlank()) PresenceState.Replying else PresenceState.Viewing)
    }

    val send: (Boolean) -> Unit = { solve -> scope.launch { composer.send(solve) } }
    DisposableEffect(id) {
        container.composerKeys = { action ->
            when (action) {
                ShortcutAction.Reply -> { composer.setKind(MessageKind.Reply); composer.open(); true }
                ShortcutAction.Note -> { composer.setKind(MessageKind.Note); composer.open(); true }
                ShortcutAction.Send -> { send(false); true }
                ShortcutAction.SendAndClose -> { send(true); true }
                else -> false
            }
        }
        onDispose { container.composerKeys = null }
    }

    val env = remember(id, apiOrigin, me?.id, state.ticket?.channel) {
        MessageEnv(
            apiOrigin = apiOrigin, http = container.publicHttp,
            onLink = { LinkLauncher.open(context, it) },
            onLoadImages = container.imageGate::allow,
            onAttachment = { a ->
                scope.launch {
                    try {
                        context.startActivity(ShareAttachment.intent(context, container.attachments.download(a)))
                    } catch (error: AttachmentRefused) {
                        notice = error.message
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: java.io.IOException) {
                        notice = error.userMessage
                    }
                }
            },
            onRetry = { m -> guard { me?.let { store.retry(m, it) } } },
            onDiscard = store::discardFailed,
            onToggleOriginal = { m -> guard { if (store.state.value.originals.containsKey(m.id)) store.hideOriginal(m) else store.loadOriginal(m) } },
            meId = me?.id, canRetract = { m -> state.ticket?.channel == Channel.Chat && m.kind == MessageKind.Reply && m.direction == "outbound" },
            onEditNote = { over = Over.EditNote(it) }, onDelete = { over = Over.DeleteMessage(it) }, onRetract = { over = Over.Retract(it) },
        )
    }

    TicketPane(
        state = state, lookups = lookups, env = env,
        imageMode = { if (it in allowed) ImageMode.All else ImageMode.OwnOnly },
        layout = layout, onClose = close, onRetry = { scope.launch { store.load(); store.loadAround() } }, modifier = modifier, notice = notice, onDismissNotice = { notice = null },
        actions = controller, onOpenTicket = open, onOpenThread = { over = Over.Thread(it.id) }, onNewThread = { over = Over.NewThread },
        composer = {
            Column {
            LiveStripHost(container, id)
            Composer(
                composerState, state.sharedDraft, sendAndSolve = true,
                callbacks = ComposerCallbacks(
                    onOpen = { kind -> composer.setKind(kind); composer.open() }, onClose = composer::close, onText = composer::edit, onSend = send,
                    onAttach = { picker.launch("*/*") }, onRemoveAttachment = composer::removeAttachment, onSavedReplies = { over = Over.SavedReplies },
                    onPreview = { guard { over = Over.Preview(HtmlText.toPlain(store.previewReply(HtmlText.fromPlain(composerState.text), composerState.mailboxId).html)) } },
                    onUseSharedDraft = { state.sharedDraft?.let { composer.takeText(it.text) } },
                    onDiscardSharedDraft = { guard { store.discardDraft() } },
                ),
            )
            }
        },
    )

    state.ticket?.let { ticket ->
        TicketActionDialogs(
            controller, ticket, lookups, onPatch = patch,
            onMerge = { target -> guard { open(store.merge(target).id) } },
            onDelete = { guard { store.delete(); close() } },
            search = store::searchTickets,
        )
    }

    when (val dialog = over) {
        null -> Unit
        Over.NewThread -> Dialog(onDismissRequest = { over = null }) {
            NewThreadContent(onCreate = { t -> over = null; guard { store.startThread(t.to, t.cc, t.subject, HtmlText.fromPlain(t.text), t.includeHistory, emptyList()) } }, onDismiss = { over = null })
        }
        is Over.Thread -> state.threads.firstOrNull { it.id == dialog.id }?.let { thread ->
            Dialog(onDismissRequest = { over = null }) {
                ThreadContent(
                    thread, state.messages.filter { it.threadId == thread.id },
                    onReply = { text -> me?.let { guard { store.replyInThread(thread.id, HtmlText.fromPlain(text), it) } } },
                    onToggle = { guard { store.setThread(thread, if (thread.status == ThreadStatus.Open) ThreadStatus.Closed else ThreadStatus.Open) } },
                    onDismiss = { over = null },
                )
            }
        }
        is Over.EditNote -> Dialog(onDismissRequest = { over = null }) {
            EditNoteContent(HtmlText.toPlain(dialog.message.bodyHtml), { text -> over = null; guard { store.editNote(dialog.message, HtmlText.fromPlain(text)) } }, { over = null })
        }
        is Over.DeleteMessage -> Dialog(onDismissRequest = { over = null }) {
            ConfirmContent(stringResource(R.string.note_delete_title), stringResource(R.string.note_delete_body), stringResource(R.string.bulk_delete), { over = null; guard { store.deleteMessage(dialog.message) } }, { over = null }, destructive = true)
        }
        is Over.Retract -> Dialog(onDismissRequest = { over = null }) {
            ConfirmContent(stringResource(R.string.retract_title), stringResource(R.string.retract_body), stringResource(R.string.action_take_back), { over = null; guard { store.retract(dialog.message) } }, { over = null })
        }
        Over.SavedReplies -> Dialog(onDismissRequest = { over = null }) {
            PickerContent(stringResource(R.string.composer_pick_saved), lookups.savedReplies.map { PickerOption(it.id, it.title) }) { o ->
                over = null; lookups.savedReplies.firstOrNull { it.id == o.id }?.let(composer::useSavedReply)
            }
        }
        is Over.Preview -> Dialog(onDismissRequest = { over = null }) {
            ConfirmContent(stringResource(R.string.composer_preview_title), dialog.text, stringResource(R.string.action_done), { over = null }, { over = null })
        }
    }
}


/** Presence, typing and Ollie's live reply for the open ticket. The one-second clock of the realtime service is read here, in this small piece, so nothing above it redraws. */
@Composable
private fun LiveStripHost(container: AppContainer, id: String) {
    val presence by container.realtime.presence.collectAsState()
    val typingMap by container.realtime.typing.collectAsState()
    val customer by container.realtime.customerTypingAt.collectAsState()
    val live by container.realtime.live.collectAsState()
    val now by container.realtime.tick.collectAsState()
    LiveStrip(
        viewers = presence[id].orEmpty(),
        // Reading the maps and the tick subscribes this piece to them; the answer is judged against the clock.
        typing = typingMap[id].orEmpty().let { container.realtime.typingAgents(id) },
        customerTyping = customer[id] != null && now >= 0 && container.realtime.isCustomerTyping(id),
        live = live[id],
    )
}
