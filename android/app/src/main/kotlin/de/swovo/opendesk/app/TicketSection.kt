package de.swovo.opendesk.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import de.swovo.opendesk.R
import de.swovo.opendesk.core.files.AttachmentRefused
import de.swovo.opendesk.core.files.ContentResolverSource
import de.swovo.opendesk.core.files.ShareAttachment
import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.ReplyFrom
import de.swovo.opendesk.core.model.ReplyRecipients
import de.swovo.opendesk.core.stores.replySignature
import de.swovo.opendesk.core.stores.sendStatuses
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.ui.ticket.AnswersGoToUi
import de.swovo.opendesk.core.model.SideThread
import de.swovo.opendesk.core.model.ThreadStatus
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.PresenceState
import de.swovo.opendesk.ui.ticket.LiveStrip
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.ui.components.ConfirmContent
import de.swovo.opendesk.ui.components.OdSheet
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
import de.swovo.opendesk.ui.ticket.ReplyPreviewContent
import de.swovo.opendesk.ui.ticket.ReplyPreviewData
import de.swovo.opendesk.ui.ticket.ReplyRecipientsUi
import de.swovo.opendesk.ui.ticket.ReplyingAs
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
    data object From : Over
    /** The time sheet: [change] moves the scheduled reply, otherwise it schedules the reply in the bar. */
    data class Schedule(val change: Boolean) : Over
    data object Templates : Over
    data class Preview(val data: ReplyPreviewData) : Over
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
    val features by container.features.state.collectAsState()
    val sessionRole = container.session.state.collectAsState().value.role
    val sessionWorkspaceSetting = container.session.state.collectAsState().value.workspace?.workspace?.settings?.collabTicketReplies
    val sessionWorkspaceReplyTo = container.session.state.collectAsState().value.workspace?.workspace?.settings?.collabTicketReplyTo
    LaunchedEffect(id, features.collabOn) { store.loadMailAccounts(features.collabOn) }
    // Ollie on the ticket: only while the workspace has AI; its requests carry only what the person asked for.
    val ai = remember(id) { de.swovo.opendesk.core.stores.TicketAi(id, container.session.api) }
    val aiState by ai.state.collectAsState()
    var aiDialog by remember(id) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    LaunchedEffect(state.ticket?.custom) {
        ai.setSummary((state.ticket?.custom?.get("ai_summary") as? kotlinx.serialization.json.JsonObject)?.let { runCatching { de.swovo.opendesk.core.net.ApiJson.decodeFromJsonElement(de.swovo.opendesk.core.model.AISummary.serializer(), it) }.getOrNull() })
    }
    LaunchedEffect(id, features.ai.enabled, state.messages.lastOrNull()?.id) { if (features.assistantOn) ai.loadSuggestedReply() else ai.dropSuggestedReply() }
    LaunchedEffect(id, state.ticket?.contact?.id) { if (state.ticket != null) container.realtime.setActiveTicket(id, state.ticket?.contact?.id) }
    var notice by remember { mutableStateOf<String?>(null) }
    var over by remember { mutableStateOf<Over?>(null) }
    // A scheduled reply (Send now, Change time, Cancel) and a WhatsApp template reply: what they ask of the server runs here, the words come back through the store.
    var scheduleBusy by remember(id) { mutableStateOf(false) }
    var templates by remember(id) { mutableStateOf<List<de.swovo.opendesk.core.model.WhatsAppTemplate>?>(null) }
    var templateError by remember(id) { mutableStateOf<String?>(null) }
    var templateSending by remember(id) { mutableStateOf(false) }
    var headerFile by remember(id) { mutableStateOf<de.swovo.opendesk.ui.ticket.WhatsAppMediaUi?>(null) }
    var headerKind by remember(id) { mutableStateOf<String?>(null) }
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

    fun scheduled(block: suspend () -> Unit) { scheduleBusy = true; guard { try { block() } finally { scheduleBusy = false } } }
    val headerTooLarge = stringResource(R.string.wa_media_too_large)
    val headerPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val kind = headerKind
        if (uri != null && kind != null) {
            val source = ContentResolverSource(context.contentResolver)
            val name = source.name(uri.toString())
            val size = source.size(uri.toString()) ?: 0L
            templateError = null
            if (size > de.swovo.opendesk.core.support.WhatsAppTemplates.mediaLimit(kind)) {
                templateError = String.format(headerTooLarge, de.swovo.opendesk.core.support.WhatsAppTemplates.mediaLimit(kind) shr 20)
            } else {
                headerFile = de.swovo.opendesk.ui.ticket.WhatsAppMediaUi(name, size, true, null)
                scope.launch {
                    try {
                        when (val r = de.swovo.opendesk.core.files.AttachmentUploader(container.session.api, source).upload(uri.toString(), 0, 0)) {
                            is de.swovo.opendesk.core.files.UploadResult.Done -> headerFile = de.swovo.opendesk.ui.ticket.WhatsAppMediaUi(name, size, false, r.attachment.id)
                            is de.swovo.opendesk.core.files.UploadResult.Refused -> { headerFile = null; templateError = r.reason.message }
                        }
                    } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) { headerFile = null; templateError = error.userMessage }
                }
            }
        }
    }

    val patch: (TicketPatch) -> Unit = { change -> guard { store.patch(change, lookups.members, me)?.let(container.inbox::place) } }
    val controller = remember(id) { TicketActionsController(patch, { store.state.value.ticket }, { container.meRef()?.id }) }
    DisposableEffect(controller) { container.ticketActions = controller; onDispose { if (container.ticketActions === controller) container.ticketActions = null } }

    // Others on the ticket see that a reply is being written.
    LaunchedEffect(id, composerState.open && composerState.text.isNotBlank()) {
        container.realtime.setPresenceState(if (composerState.open && composerState.text.isNotBlank()) PresenceState.Replying else PresenceState.Viewing)
    }

    val send: (TicketStatus?) -> Unit = { status -> scope.launch { composer.send(status) } }
    DisposableEffect(id) {
        container.composerKeys = { action ->
            when (action) {
                ShortcutAction.Reply -> { composer.setKind(MessageKind.Reply); composer.open(); true }
                ShortcutAction.Note -> { composer.setKind(MessageKind.Note); composer.open(); true }
                ShortcutAction.Send -> { send(null); true }
                ShortcutAction.SendAndClose -> { send(TicketStatus.Solved); true }
                else -> false
            }
        }
        onDispose { container.composerKeys = null }
    }

    // "Replying as": the address the reply goes out as (the alias the customer wrote to by default) and the addresses it may go out from.
    val ticket = state.ticket
    val emailTicket = ticket?.channel == Channel.Email
    val replyBox = lookups.mailboxes.firstOrNull { it.id == (composerState.mailboxId ?: ticket?.mailboxId) }
    val personal = if (features.collabOn) store.personalSenders(replyBox, sessionWorkspaceSetting, emailTicket && !ticket?.contact?.email.isNullOrBlank(), sessionRole.canWrite) else emptyList()
    // A new reply starts from the personal address the member last answered this ticket from, where they may still use it; a pick in the bar wins.
    val sticky = store.defaultPersonalFrom(me?.id, personal)
    LaunchedEffect(sticky) { composer.setDefaultFrom(sticky) }
    val personalFrom = composerState.personalFrom
    val chosenPersonal = personalFrom?.let { f -> personal.firstOrNull { it.matches(f) } }
    val fromChoices: List<Pair<PickerOption, () -> Unit>> = if (ticket == null || replyBox == null || !emailTicket) emptyList() else buildList<Pair<PickerOption, () -> Unit>> {
        val current = ReplyFrom.alias(replyBox, composerState.fromAlias ?: ticket.replyAlias, ticket.receivedAt)
        val mine = personalFrom == null
        // The ticket's own mailbox sends no mailbox_id; its main address names itself as the alias so the server forgets an earlier alias.
        fun pick(m: de.swovo.opendesk.core.model.ReplyAddress, alias: String?) {
            val other = m.id != ticket.mailboxId
            composer.setFrom(m.id.takeIf { other }, alias ?: m.email.takeIf { !other && m.aliases.isNotEmpty() })
        }
        val boxes = ReplyFrom.addresses(lookups.mailboxes, ticket.brandId, lookups.myTeamIds(me?.id)).let { l -> if (l.any { it.id == replyBox.id }) l else listOf(replyBox) + l }
        for (m in boxes) {
            val here = m.id == replyBox.id && mine
            add(PickerOption("m:${m.id}", ReplyFrom.addressLabel(m), here && current == null) to { pick(m, null) })
            for (a in m.aliases) add(PickerOption("a:${m.id}:$a", "${ReplyFrom.aliasLabel(m, a)} <$a>", here && current == a.lowercase()) to { pick(m, a) })
        }
        for (snd in personal) {
            val chosen = personalFrom?.let { snd.matches(it) } == true
            add(PickerOption("p:${snd.id}", snd.label, chosen) to { composer.pickPersonal(snd.account.id, snd.email) })
        }
    }
    val replyingAs: ReplyingAs? = run {
        val chosen = personalFrom
        when {
            // Where answers go is the "Answers go to" row's, so this line does not say it again.
            chosen != null -> ReplyingAs(chosenPersonal?.name?.ifEmpty { null } ?: me?.name.orEmpty(), chosen.email, pickable = fromChoices.size > 1)
            ticket != null && replyBox != null && emailTicket -> {
                val line = ReplyFrom.line(replyBox, ReplyFrom.alias(replyBox, composerState.fromAlias ?: ticket.replyAlias, ticket.receivedAt), me?.name.orEmpty(), lookups.teams.firstOrNull { it.id == ticket.teamId }?.name.orEmpty())
                ReplyingAs(line.name, line.email, line.replyTo, pickable = fromChoices.size > 1)
            }
            else -> null
        }
    }

    // To, Cc and Bcc: the customer's reply address, and the others on their latest email that Reply all copies.
    val contactEmail = ticket?.contact?.email.orEmpty()
    val defaultTo = if (emailTicket && contactEmail.isNotBlank()) ReplyRecipients.replyRecipient(contactEmail, state.messages) else null
    val replyAllExtras = remember(state.messages, lookups.mailboxes, me?.email, contactEmail, composerState.to, composerState.bcc, defaultTo) {
        ReplyRecipients.replyAllExtras(ReplyRecipients.latestInbound(state.messages), ReplyRecipients.ownAddresses(lookups.mailboxes, me?.email), contactEmail, composerState.to ?: listOfNotNull(defaultTo), composerState.bcc)
    }
    val recipients = defaultTo?.let { ReplyRecipientsUi(it, replyAllExtras) }

    // A WhatsApp ticket: the window (free-form replies only inside it) and the limits of a free-form message.
    val whatsappUi = if (ticket?.channel == Channel.Whatsapp) state.whatsApp?.let { de.swovo.opendesk.ui.ticket.WhatsAppBarUi(de.swovo.opendesk.core.model.WhatsAppWindow.mode(it, System.currentTimeMillis()), de.swovo.opendesk.core.model.WhatsAppWindow.closesAtMs(it)) } else null
    val whatsappBlock = if (whatsappUi != null && composerState.kind == MessageKind.Reply) de.swovo.opendesk.core.support.WhatsAppLimits.problem(composerState.text, composerState.attachments.count { it.error == null })?.let(de.swovo.opendesk.core.support.WhatsAppLimits::words) else null

    // Where answers go: this address (its own reply-to, else itself), the ticket's address or one typed; the rule of the reply address, else the workspace's, until chosen.
    val replyToRule = replyBox?.personalReplies?.replyTo ?: sessionWorkspaceReplyTo ?: "address"
    val answers = if (personalFrom != null && chosenPersonal != null) AnswersGoToUi(
        ReplyFrom.answersGoTo(personalFrom.replyTo, replyToRule, chosenPersonal.ownReplyTo, replyBox?.email), personalFrom.replyTo.ifEmpty { replyToRule }, chosenPersonal.ownReplyTo, replyBox?.email,
    ) else null

    // The signature follows the From choice: the personal address's own, else the server's for the chosen team address or alias (an alias, or the address itself to drop an earlier alias).
    val fromAlias = replyBox?.let { ReplyFrom.alias(it, composerState.fromAlias ?: ticket?.replyAlias, ticket?.receivedAt.orEmpty()) }
    val fromAddress = fromAlias ?: replyBox?.email
    LaunchedEffect(id, ticket != null && emailTicket, composerState.mailboxId, fromAddress) { if (ticket != null && emailTicket) store.loadVariables(composerState.mailboxId, fromAddress) }
    val signature = if (emailTicket) replySignature(state.variables, chosenPersonal) else ""

    val demoFilesOff = androidx.compose.ui.res.stringResource(de.swovo.opendesk.R.string.demo_files_off)
    val env = remember(id, apiOrigin, me?.id, state.ticket?.channel) {
        MessageEnv(
            apiOrigin = apiOrigin, http = container.publicHttp,
            onLink = { LinkLauncher.open(context, it) },
            onLoadImages = container.imageGate::allow,
            onAttachment = { a ->
                scope.launch {
                    // In the demo no file is saved or shared: the demo's cache folder is not one the file provider serves.
                    if (container.env.isDemo) { notice = demoFilesOff; return@launch }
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

    val presence by container.realtime.presence.collectAsState()
    val toaster = de.swovo.opendesk.ui.components.LocalToaster.current
    val haptics = de.swovo.opendesk.ui.theme.rememberHaptics()
    val linkCopied = stringResource(R.string.ticket_link_copied)
    val templateSent = stringResource(R.string.wa_sent)
    // The configuration is read, so a change of the phone's language redraws the scheduled time.
    val deviceLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val copyLink = {
        // The address the web app opens the ticket at, in the list the person is in (`/inbox/<folder>/<id>`, `/teams/<team>/<id>`).
        container.session.state.value.instance.appOrigin.resolve(container.inbox.state.value.scope.webPath(state.ticket?.id ?: id))?.let { url ->
            de.swovo.opendesk.ui.components.copyPlain(context, url.toString())
            haptics.success()
            toaster.show(linkCopied)
        }
        Unit
    }
    TicketPane(
        state = state, lookups = lookups, env = env, viewers = presence[id].orEmpty(), onCopyLink = copyLink,
        imageMode = { if (it in allowed) ImageMode.All else ImageMode.OwnOnly },
        layout = layout, onClose = close, onRetry = { scope.launch { store.load(); store.loadAround() } }, modifier = modifier, notice = notice, onDismissNotice = { notice = null },
        actions = controller, onOpenTicket = open, onOpenThread = { over = Over.Thread(it.id) }, onNewThread = { over = Over.NewThread },
        composer = {
            Column {
            LiveStripHost(container, id)
            if (features.assistantOn) de.swovo.opendesk.ui.ticket.OllieCard(
                aiState, de.swovo.opendesk.core.model.AISuggestion.all(state.ticket?.custom), sessionRole.canWrite,
                de.swovo.opendesk.ui.ticket.OllieCardCallbacks(
                    onSummarize = { scope.launch { ai.summarize() } },
                    onDraft = { aiDialog = "draft" }, onRewrite = { aiDialog = "rewrite" }, onTranslate = { aiDialog = "translate" },
                    onTriage = { scope.launch { ai.triage(apply = false) } }, onAsk = { aiDialog = "ask" },
                    onUseSuggestedReply = { r -> scope.launch { composer.applyAi(MessageKind.Reply, HtmlText.toPlain(r.bodyHtml)); composer.open() } },
                    onSendSuggestedReply = { r -> scope.launch { ai.sendSuggestedReply(r)?.let { store.load() } } }, onDismissSuggestedReply = { r -> scope.launch { ai.dismissSuggestedReply(r) } },
                    onAcceptSuggestion = { sg -> sg.toPatch()?.let(patch) },
                    onDismissSuggestion = { sg -> scope.launch { ai.dismissSuggestion(sg.field) } }, onClearAnswer = ai::clearAnswer,
                    onUndo = composerState.undo?.let { { scope.launch { composer.undoAi() } } },
                ),
            )
            state.replyDraft?.let { d ->
                de.swovo.opendesk.ui.ticket.ScheduledReplyRow(
                    d, java.time.ZoneId.systemDefault(), deviceLocale, scheduleBusy,
                    onSendNow = { scheduled { store.sendScheduledNow() } }, onChange = { over = Over.Schedule(true) },
                    onCancel = { scheduled { store.cancelSchedule()?.let(composer::takeSchedule) } },
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            Composer(
                composerState, state.sharedDraft, statuses = sendStatuses(state.ticket?.status),
                callbacks = ComposerCallbacks(
                    onOpen = { kind -> composer.setKind(kind); composer.open() }, onClose = composer::close, onText = composer::edit, onSend = send,
                    onAttach = { picker.launch("*/*") }, onRemoveAttachment = composer::removeAttachment, onSavedReplies = { over = Over.SavedReplies },
                    onPreview = { guard {
                        val html = composer.html()
                        val to = (composerState.to ?: listOfNotNull(defaultTo)).joinToString(", ")
                        val subject = ticket?.subject.orEmpty().let { if (it.startsWith("Re:", ignoreCase = true)) it else "Re: $it" }
                        over = Over.Preview(
                            if (chosenPersonal != null) {
                                // From one of the member's own addresses it is personal mail: the reply filled, then the signature, no layout.
                                // The preview also says where answers go, when that is not the address itself.
                                val previewAs = replyingAs?.let { f -> ReplyingAs(f.name, f.email, answers?.shown?.takeIf { !it.equals(f.email, true) }) }
                                ReplyPreviewData(previewAs, to, composerState.cc, composerState.bcc, subject, store.render(html) + "<p></p>" + chosenPersonal.signatureHtml)
                            } else {
                                val p = store.previewReply(html, composerState.mailboxId ?: ticket?.mailboxId, fromAddress)
                                ReplyPreviewData(replyingAs, to, composerState.cc, composerState.bcc, p.subject.ifBlank { subject }, p.html, p.problems)
                            },
                        )
                    } },
                    onUseSharedDraft = { state.sharedDraft?.let { composer.takeText(it.text) } },
                    onDiscardSharedDraft = { guard { store.discardDraft() } },
                    onPickFrom = { over = Over.From },
                    onTo = { composer.setTo(it, defaultTo) }, onCc = composer::setCc, onBcc = composer::setBcc, onCopies = composer::setCopies,
                    onReplyAll = { on -> composer.setReplyAll(on, replyAllExtras) }, onReplyTo = { composer.setReplyTo(it, replyToRule) },
                    onFormat = composer::format, onLink = composer::link, onUnlink = composer::unlink, onCaretMoved = composer::moved,
                    onInsertVariable = { token, key -> composer.insertVariable(token, key) }, onInsertMention = { token, member -> composer.insertMention(token, member) },
                    onSendLater = { over = Over.Schedule(false) },
                    onTemplates = {
                        val connection = state.whatsApp?.connectionId
                        if (connection != null) {
                            templates = null; templateError = null; headerFile = null; headerKind = null; over = Over.Templates
                            guard { try { templates = store.loadWhatsAppTemplates(connection) } catch (e: Exception) { over = null; throw e } }
                        }
                    },
                    onSide = { over = state.threads.lastOrNull()?.let { Over.Thread(it.id) } ?: Over.NewThread },
                ),
                replyingAs = replyingAs, recipients = recipients, signature = signature, answers = answers,
                variables = state.variables?.values.orEmpty(), members = lookups.members,
                canSchedule = sessionRole.canWrite && ticket != null && ticket.channel != Channel.Whatsapp && state.replyDraft?.schedule == null,
                whatsapp = whatsappUi, sendBlock = whatsappBlock,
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

    aiDialog?.let { which ->
        OdSheet({ aiDialog = null }) {
            var text by remember { androidx.compose.runtime.mutableStateOf("") }
            if (which == "translate") PickerContent(stringResource(R.string.ollie_translate), de.swovo.opendesk.core.stores.TranslateTargets.all.map { PickerOption(it.first, it.second) }) { o ->
                aiDialog = null
                de.swovo.opendesk.core.stores.TranslateTargets.of(o.id)?.let { (code, _) -> scope.launch { ai.translate(composerState.text, code)?.let(composer::replaceWithAi) } }
            } else if (which == "rewrite") PickerContent(stringResource(R.string.ollie_rewrite), listOf(
                PickerOption("friendlier", stringResource(R.string.ollie_friendlier)), PickerOption("more_formal", stringResource(R.string.ollie_formal)), PickerOption("shorter", stringResource(R.string.ollie_shorter)),
                PickerOption("longer", stringResource(R.string.ollie_longer)), PickerOption("fix_grammar", stringResource(R.string.ollie_fix_grammar)),
            )) { o ->
                aiDialog = null
                de.swovo.opendesk.core.stores.RewriteMode.entries.firstOrNull { it.wire == o.id }?.let { mode -> scope.launch { ai.rewrite(composerState.text, mode)?.let(composer::replaceWithAi) } }
            } else {
                Column(androidx.compose.ui.Modifier.imePadding().padding(bottom = 24.dp), androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                    de.swovo.opendesk.ui.components.SheetHeader(stringResource(if (which == "ask") R.string.ollie_ask_ticket else R.string.ollie_draft), onClose = { aiDialog = null })
                    androidx.compose.material3.OutlinedTextField(text, { text = it }, modifier = androidx.compose.ui.Modifier.fillMaxWidth().padding(horizontal = 24.dp).testTag("ollie-dialog-input"))
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(horizontal = 24.dp)) { de.swovo.opendesk.ui.auth.PrimaryButton(stringResource(R.string.ollie_send), {
                        val typed = text; aiDialog = null
                        if (which == "ask") scope.launch { ai.ask(typed) } else scope.launch { ai.draft(typed)?.let { t -> composer.applyAi(MessageKind.Reply, t); composer.open() } }
                    }, tag = "ollie-dialog-go") }
                }
            }
        }
    }
    when (val dialog = over) {
        null -> Unit
        Over.NewThread -> OdSheet({ over = null }, full = true) {
            NewThreadContent(onCreate = { t -> over = null; guard { store.startThread(t.to, t.cc, t.subject, HtmlText.fromPlain(t.text), t.includeHistory, emptyList()) } }, onDismiss = { over = null })
        }
        is Over.Thread -> state.threads.firstOrNull { it.id == dialog.id }?.let { thread ->
            OdSheet({ over = null }, full = true) {
                ThreadContent(
                    thread, state.messages.filter { it.threadId == thread.id },
                    onReply = { text -> me?.let { guard { store.replyInThread(thread.id, HtmlText.fromPlain(text), it) } } },
                    onToggle = { guard { store.setThread(thread, if (thread.status == ThreadStatus.Open) ThreadStatus.Closed else ThreadStatus.Open) } },
                    onDismiss = { over = null },
                )
            }
        }
        is Over.EditNote -> OdSheet({ over = null }, full = true) {
            EditNoteContent(HtmlText.toPlain(dialog.message.bodyHtml), { text -> over = null; guard { store.editNote(dialog.message, HtmlText.fromPlain(text)) } }, { over = null })
        }
        is Over.DeleteMessage -> OdSheet({ over = null }) {
            ConfirmContent(stringResource(R.string.note_delete_title), stringResource(R.string.note_delete_body), stringResource(R.string.bulk_delete), { over = null; guard { store.deleteMessage(dialog.message) } }, { over = null }, destructive = true)
        }
        is Over.Retract -> OdSheet({ over = null }) {
            ConfirmContent(stringResource(R.string.retract_title), stringResource(R.string.retract_body), stringResource(R.string.action_take_back), { over = null; guard { store.retract(dialog.message) } }, { over = null })
        }
        is Over.Schedule -> OdSheet({ over = null }) {
            de.swovo.opendesk.ui.ticket.ScheduleSheetContent(
                java.time.Instant.now(), java.time.ZoneId.systemDefault(),
                if (dialog.change) state.replyDraft?.schedule?.sendAt?.let { runCatching { java.time.Instant.parse(it) }.getOrNull() } else null,
                onSchedule = { at -> over = null; guard { if (dialog.change) store.reschedule(at) else composer.schedule(at) } }, onDismiss = { over = null },
            )
        }
        Over.Templates -> OdSheet({ over = null }, full = true) {
            de.swovo.opendesk.ui.ticket.WhatsAppTemplateContent(
                templates, headerFile, templateSending, templateError,
                onPick = { t -> templateError = null; headerFile = null; headerKind = t?.let(de.swovo.opendesk.core.support.WhatsAppTemplates::mediaHeader) },
                onChooseMedia = { headerPicker.launch(when (headerKind) { "IMAGE" -> "image/*"; "VIDEO" -> "video/*"; else -> "*/*" }) },
                onRemoveMedia = { headerFile = null },
                onSend = { form ->
                    templateSending = true; templateError = null
                    scope.launch {
                        try { store.sendTemplate(form); over = null; toaster.show(templateSent) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) { templateError = error.userMessage }
                        finally { templateSending = false }
                    }
                },
                onDismiss = { over = null },
            )
        }
        Over.From -> de.swovo.opendesk.ui.components.PickerDialog(stringResource(R.string.composer_pick_from), fromChoices.map { it.first }, { o -> over = null; fromChoices.firstOrNull { it.first.id == o.id }?.second?.invoke() }, { over = null })
        Over.SavedReplies -> OdSheet({ over = null }) {
            PickerContent(stringResource(R.string.composer_pick_saved), lookups.savedReplies.map { PickerOption(it.id, it.title) }) { o ->
                over = null; lookups.savedReplies.firstOrNull { it.id == o.id }?.let(composer::useSavedReply)
            }
        }
        is Over.Preview -> OdSheet({ over = null }, full = true) {
            ReplyPreviewContent(dialog.data, env, { over = null })
        }
    }
}


/** Presence, typing and Ollie's live reply for the open ticket. The one-second clock of the realtime service is read here, in this small piece, so nothing above it redraws. */
@Composable
private fun LiveStripHost(container: AppContainer, id: String) {
    val typingMap by container.realtime.typing.collectAsState()
    val customer by container.realtime.customerTypingAt.collectAsState()
    val live by container.realtime.live.collectAsState()
    val now by container.realtime.tick.collectAsState()
    LiveStrip(
        // Who else is here shows on the top bar, as on the iPhone.
        viewers = emptyList(),
        // Reading the maps and the tick subscribes this piece to them; the answer is judged against the clock.
        typing = typingMap[id].orEmpty().let { container.realtime.typingAgents(id) },
        customerTyping = customer[id] != null && now >= 0 && container.realtime.isCustomerTyping(id),
        live = live[id],
    )
}
