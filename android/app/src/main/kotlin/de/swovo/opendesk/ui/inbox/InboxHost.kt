package de.swovo.opendesk.ui.inbox

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.core.realtime.PresenceViewer
import de.swovo.opendesk.ui.components.OdSheet
import de.swovo.opendesk.ui.components.PickerDialog
import de.swovo.opendesk.ui.components.SheetHeader
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxFilters
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.Ref
import de.swovo.opendesk.core.model.TagRef
import de.swovo.opendesk.core.model.TicketCounts
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.stores.BulkSelection
import de.swovo.opendesk.ui.components.ConfirmContent
import de.swovo.opendesk.ui.components.PickerOption
import kotlinx.coroutines.launch
import de.swovo.opendesk.core.model.TicketSort
import de.swovo.opendesk.core.stores.InboxState
import de.swovo.opendesk.core.stores.InboxStore
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.components.CommandPaletteContent
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.PaletteItem
import de.swovo.opendesk.ui.shortcuts.LocalTypingTracker
import de.swovo.opendesk.ui.shortcuts.ShortcutAction
import de.swovo.opendesk.ui.shortcuts.ShortcutContext
import de.swovo.opendesk.ui.shortcuts.Shortcuts
import de.swovo.opendesk.ui.shortcuts.rememberTypingTracker
import de.swovo.opendesk.ui.shortcuts.toInput

/** The new-ticket form's state and what it asks of its store. [create] answers the id of the ticket it made, or null. */
class NewTicketUi(
    val state: de.swovo.opendesk.core.stores.NewTicketState,
    val callbacks: NewTicketCallbacks,
    val onStart: () -> Unit,
    val create: suspend () -> String?,
)

/** What opens the list's three pickers asks of the screen's owner. */
class InboxPickers(
    val onScope: (InboxScope) -> Unit,
    val onFilters: (InboxFilters) -> Unit,
    val onSort: (TicketSort) -> Unit,
)

/** What the palette and the keyboard can reach outside the inbox: other sections, a new ticket, a search. */
class InboxNavigation(
    val onGo: (ShortcutAction) -> Unit = {},
    val onNewTicket: () -> Unit = {},
    val onPaletteQuery: (String) -> Unit = {},
    val paletteResults: List<Ticket> = emptyList(),
    /** Articles and wiki pages found by the same query (`article:<id>`, `wiki:<id>`, `pages:<id>`), and what picking one does. */
    val paletteOthers: List<PaletteItem> = emptyList(),
    val onPaletteOther: (String) -> Unit = {},
    /** A ticket action the keyboard asked for (reply, status, assign…); true when it was handled. */
    val onTicketAction: (ShortcutAction, ticketId: String?) -> Boolean = { _, _ -> false },
    /** A section the palette opens. */
    val onSection: (de.swovo.opendesk.ui.shell.Section) -> Unit = {},
    /** The settings pages the person may open (`settings:<menu id>`), and what picking one does. */
    val settingsCommands: List<PaletteItem> = emptyList(),
    val onSettingsPage: (String) -> Unit = {},
)

/**
 * The inbox: a list and the ticket it opened, in one adaptive scaffold. On a phone the ticket takes the list's place
 * and Back returns to it; on a tablet they sit side by side. The open ticket, as a plain id, survives rotation,
 * folding and a resized window (`rememberSaveable`; the stores live in the app container). A hardware keyboard drives
 * the list and the ticket with the web's shortcuts ([Shortcuts]).
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun InboxHost(
    state: InboxState,
    counts: TicketCounts?,
    lookups: WorkspaceLookups,
    callbacks: InboxCallbacks,
    pickers: InboxPickers,
    modifier: Modifier = Modifier,
    adaptiveInfo: WindowAdaptiveInfo = currentWindowAdaptiveInfo(),
    nowMs: Long = System.currentTimeMillis(),
    selectedTicket: String? = null,
    onSelectedTicket: (String?) -> Unit = {},
    navigation: InboxNavigation = InboxNavigation(),
    bulk: InboxBulk = InboxBulk(),
    meId: String? = null,
    newTicket: NewTicketUi? = null,
    canWrite: Boolean = true,
    rowActions: InboxRowActions? = null,
    presence: Map<String, List<PresenceViewer>> = emptyMap(),
    chatBanner: @Composable (open: (String) -> Unit) -> Unit = {},
    detail: @Composable (ticketId: String, layout: InboxLayout, close: () -> Unit, open: (String) -> Unit) -> Unit,
) {
    val layout = inboxLayoutFor(adaptiveInfo.windowSizeClass)
    var openId by rememberSaveable { mutableStateOf(selectedTicket) }
    var cursor by remember { mutableStateOf<String?>(null) }
    // A link or a push names the ticket from outside. It is applied once, when it changes: the person's own taps and closes are theirs.
    var applied by remember { mutableStateOf(selectedTicket) }
    if (selectedTicket != applied) {
        applied = selectedTicket
        if (selectedTicket != null) openId = selectedTicket
    }
    fun open(id: String?) { openId = id; if (id != null) cursor = id; onSelectedTicket(id) }

    var selection by remember { mutableStateOf(BulkSelection()) }
    // Picking tickets is a mode of its own: it starts from a row's menu or the summary strip and ends with its close button.
    var selectMode by remember { mutableStateOf(false) }
    var searchRequest by remember { mutableIntStateOf(0) }
    val selecting = selectMode || selection.isActive
    var bulkPicker by remember { mutableStateOf<BulkPicker?>(null) }
    var confirm by remember { mutableStateOf<BulkRequest?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(state.tickets) { selection = selection.prune(state.tickets.map { it.id }) }
    var dialog by remember { mutableStateOf<String?>(null) }
    /** What the palette opens with: the text of the list's search when "Search everywhere" opened it. */
    var paletteSeed by remember { mutableStateOf("") }
    var detailFocused by remember { mutableStateOf(false) }
    val typing = rememberTypingTracker()
    val shortcuts = remember { Shortcuts() }
    val searchFocus = remember { FocusRequester() }
    val rootFocus = remember { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    // The first text field would take the focus on its own, and then every key would be typing: the keyboard starts on the screen.
    androidx.compose.runtime.LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; androidx.compose.runtime.withFrameNanos { }; runCatching { rootFocus.requestFocus() } }

    val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(adaptiveInfo)
    val value = calculateThreePaneScaffoldValue(
        directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(),
        openId?.let { ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail, it) } ?: ThreePaneScaffoldDestinationItem<String>(ListDetailPaneScaffoldRole.List),
    )
    BackHandler(enabled = openId != null && layout == InboxLayout.Compact) { open(null) }
    BackHandler(enabled = selecting) { selectMode = false; selection = selection.clear() }

    fun submit(request: BulkRequest, confirmed: Boolean = false) {
        if (request.needsConfirm && !confirmed) { confirm = request; return }
        scope.launch {
            busy = true
            notice = bulk.run(request)
            busy = false
            if (notice == null) { selection = selection.clear(); selectMode = false }
        }
    }

    fun move(by: Int) {
        val ids = state.tickets.map { it.id }
        if (ids.isEmpty()) return
        val at = ids.indexOf(cursor ?: openId)
        cursor = ids[(if (at < 0) (if (by > 0) 0 else ids.lastIndex) else (at + by).coerceIn(0, ids.lastIndex))]
    }

    fun act(action: ShortcutAction, context: ShortcutContext = ShortcutContext.List): Boolean {
        // In a ticket's own context the action is for that ticket; in the list it is for the row under the cursor.
        val target = if (context == ShortcutContext.List) cursor ?: openId else openId ?: cursor
        return when (action) {
            ShortcutAction.NextTicket -> { move(1); true }
            ShortcutAction.PreviousTicket -> { move(-1); true }
            ShortcutAction.OpenTicket -> { (cursor ?: state.tickets.firstOrNull()?.id)?.let { open(it) }; true }
            ShortcutAction.ToggleSelect -> { target?.let { selection = selection.toggle(it) }; true }
            ShortcutAction.SelectAll -> { selection = selection.selectAll(state.tickets.map { it.id }); true }
            ShortcutAction.Search -> { searchRequest++; runCatching { searchFocus.requestFocus() }; true }
            ShortcutAction.Palette -> { paletteSeed = ""; dialog = "palette"; true }
            ShortcutAction.Escape -> when {
                dialog != null -> { dialog = null; true }
                selecting -> { selectMode = false; selection = selection.clear(); true }
                openId != null && layout == InboxLayout.Compact -> { open(null); true }
                else -> false
            }
            ShortcutAction.NewTicket -> { if (newTicket != null) { newTicket.onStart(); dialog = "new" } else navigation.onNewTicket(); true }
            ShortcutAction.GoInbox, ShortcutAction.GoMine, ShortcutAction.GoContacts, ShortcutAction.GoKnowledgeBase, ShortcutAction.GoWiki, ShortcutAction.GoReports, ShortcutAction.GoSettings -> {
                if (action == ShortcutAction.GoMine) { pickers.onScope(InboxScope.FolderOf(Folder.Mine)); open(null) }
                if (action == ShortcutAction.GoInbox) { pickers.onScope(InboxScope.FolderOf(Folder.Unassigned)); open(null) }
                navigation.onGo(action); true
            }
            ShortcutAction.GoTeam -> { dialog = "scopes"; true }
            else -> navigation.onTicketAction(action, target)
        }
    }

    CompositionLocalProvider(LocalTypingTracker provides typing) {
        ListDetailPaneScaffold(
            directive = directive, value = value,
            modifier = modifier.fillMaxSize().onPreviewKeyEvent { event ->
                val input = event.toInput() ?: return@onPreviewKeyEvent false
                val context = when {
                    typing.typing -> ShortcutContext.Typing
                    openId != null && (layout == InboxLayout.Compact || detailFocused) -> ShortcutContext.Ticket
                    else -> ShortcutContext.List
                }
                val action = shortcuts.resolve(input, context) ?: return@onPreviewKeyEvent false
                // In a text field Escape only leaves the field, as on the web: it never closes the ticket under it.
                if (context == ShortcutContext.Typing && action == ShortcutAction.Escape) { focusManager.clearFocus(); runCatching { rootFocus.requestFocus() }; return@onPreviewKeyEvent true }
                act(action, context)
            }.focusRequester(rootFocus).focusable(),
            listPane = {
                AnimatedPane(Modifier.preferredWidth(listPaneDp(layout).dp).focusGroup().onFocusChanged { if (it.hasFocus) detailFocused = false }) {
                    InboxList(
                        state, lookups, openId, selection.ids, nowMs, androidxWithNew(callbacks) { act(ShortcutAction.NewTicket) },
                        onOpen = { id -> if (selecting) selection = selection.toggle(id) else open(id) },
                        onLongPress = { id -> selectMode = true; selection = selection.toggle(id) },
                        onShowScopes = { dialog = "scopes" }, onShowFilters = { dialog = "filters" }, onShowSort = { dialog = "sort" },
                        cursorId = cursor, searchFocus = searchFocus, notice = notice, banner = { chatBanner { open(it) } },
                        selecting = selecting,
                        onStartSelect = { id -> selectMode = true; if (id != null) selection = selection.toggle(id) },
                        onEndSelect = { selectMode = false; selection = selection.clear() },
                        onSelectAll = { selection = if (selection.count >= state.tickets.size && state.tickets.isNotEmpty()) selection.clear() else selection.selectAll(state.tickets.map { it.id }) },
                        allSelected = state.tickets.isNotEmpty() && selection.count >= state.tickets.size,
                        onFilters = pickers.onFilters, onSort = pickers.onSort,
                        canWrite = canWrite, meId = meId, rowActions = rowActions, presence = presence, searchRequest = searchRequest,
                        allMatching = selection.allMatching, onAllMatching = { selection = selection.matching(it) },
                        onSearchEverywhere = { q -> paletteSeed = q; navigation.onPaletteQuery(q); dialog = "palette" },
                        bottomBar = {
                            if (selecting) BulkBar(
                                selection, state.summary?.total, busy || !selection.isActive, onPick = { bulkPicker = it },
                                onSolve = { submit(BulkRequest.change(selection, TicketPatch(status = TicketStatus.Solved))) },
                                onAssignMe = { meId?.let { submit(BulkRequest.change(selection, TicketPatch.assign(it))) } },
                                onSpam = { submit(BulkRequest.change(selection, TicketPatch(spam = true))) },
                                onDelete = { submit(BulkRequest.delete(selection)) },
                                onAllMatching = { selection = selection.matching(it) }, onClear = { selectMode = false; selection = selection.clear() },
                            )
                        },
                    )
                }
            },
            detailPane = {
                AnimatedPane(Modifier.focusGroup().onFocusChanged { if (it.hasFocus) detailFocused = true }) {
                    val id = openId
                    if (id == null) EmptyState(stringResource(R.string.inbox_pick_title), stringResource(R.string.inbox_pick_body))
                    else detail(id, layout, { open(null) }, { open(it) })
                }
            },
        )

        bulkPicker?.let { which ->
            val (title, options) = bulkOptions(which, lookups, meId)
            PickerDialog(title, options, { o ->
                bulkPicker = null
                bulkChange(which, o.id, lookups)?.let { (patch, tags) -> submit(BulkRequest.change(selection, patch, tags)) }
            }, { bulkPicker = null })
        }
        confirm?.let { request ->
            val total = state.summary?.total ?: selection.count
            val destructive = request is BulkRequest.Delete || request is BulkRequest.DeleteMatching
            val count = if (request is BulkRequest.Delete) request.ids.size else total
            OdSheet({ confirm = null }) {
                ConfirmContent(
                    title = if (destructive) stringResource(R.string.bulk_delete_title, count) else stringResource(R.string.bulk_matching_title, count),
                    body = stringResource(if (destructive) R.string.bulk_delete_body else R.string.bulk_matching_body),
                    confirm = stringResource(if (destructive) R.string.bulk_confirm_delete else R.string.bulk_confirm_change),
                    onConfirm = { confirm = null; submit(request, confirmed = true) }, onCancel = { confirm = null }, destructive = destructive,
                )
            }
        }
        when (dialog) {
            "scopes" -> OdSheet({ dialog = null }) {
                SheetHeader(stringResource(R.string.ip_scopes_title), onClose = { dialog = null })
                ScopePickerContent(state.scope, counts, lookups) { pickers.onScope(it); dialog = null; open(null) }
            }
            "filters" -> OdSheet({ dialog = null }) { FilterContent(state.scope, state.filters, lookups, pickers.onFilters, { dialog = null }, state.sort, { dialog = "sort" }) }
            "sort" -> OdSheet({ dialog = null }) { SortContent(state.sort, lookups, { pickers.onSort(it); dialog = null }, { dialog = null }) }
            "new" -> if (newTicket != null) OdSheet({ dialog = null }, full = true) {
                val c = newTicket.callbacks
                NewTicketContent(
                    newTicket.state, lookups, meId,
                    NewTicketCallbacks(c.onChange, c.onSearchContacts, c.onRecipient, c.onUseAddress, c.onAttach, c.onRemoveAttachment, c.onSavedReplies, onCreate = { scope.launch { newTicket.create()?.let { id -> dialog = null; open(id) } } }),
                    onDismiss = { dialog = null },
                )
            }
            "palette" -> Dialog(onDismissRequest = { dialog = null }) {
                val commands = paletteCommands() + navigation.settingsCommands
                CommandPaletteContent(
                    commands = commands, results = navigation.paletteResults.map { PaletteItem("ticket:${it.id}", it.displaySubject, "#${it.number}") } + navigation.paletteOthers,
                    onQuery = navigation.onPaletteQuery, onDismiss = { dialog = null }, initialQuery = paletteSeed,
                    onPick = { item ->
                        dialog = null
                        when {
                            item.id.startsWith("ticket:") -> open(item.id.removePrefix("ticket:"))
                            item.id.startsWith("article:") || item.id.startsWith("wiki:") || item.id.startsWith("pages:") -> navigation.onPaletteOther(item.id)
                            item.id.startsWith("settings:") -> navigation.onSettingsPage(item.id)
                            item.id == "go-inbox" -> act(ShortcutAction.GoInbox)
                            item.id == "go-mine" -> act(ShortcutAction.GoMine)
                            item.id == "new" -> act(ShortcutAction.NewTicket)
                            item.id == "filter" -> dialog = "filters"
                            item.id == "sort" -> dialog = "sort"
                            item.id == "scopes" -> dialog = "scopes"
                            paletteSection(item.id) != null -> navigation.onSection(paletteSection(item.id)!!)
                        }
                    },
                )
            }
        }
    }
}

/** The section a palette command opens, when it is one (the others act inside the inbox). */
internal fun paletteSection(id: String): de.swovo.opendesk.ui.shell.Section? = if (id == "go-spaces") de.swovo.opendesk.ui.shell.Section.Spaces else null

@Composable
internal fun paletteCommandsForTest() = paletteCommands()

@Composable
private fun paletteCommands() = listOf(
    PaletteItem("go-inbox", stringResource(R.string.palette_go_inbox), "g i"), PaletteItem("go-mine", stringResource(R.string.palette_go_mine), "g m"),
    PaletteItem("new", stringResource(R.string.palette_new_ticket), "c"), PaletteItem("filter", stringResource(R.string.palette_filter)),
    PaletteItem("sort", stringResource(R.string.palette_sort)), PaletteItem("scopes", stringResource(R.string.palette_scopes), "g t"),
    PaletteItem("go-spaces", stringResource(R.string.palette_go_spaces)),
)

@Composable
private fun bulkOptions(which: BulkPicker, lookups: WorkspaceLookups, meId: String?): Pair<String, List<PickerOption>> = when (which) {
    BulkPicker.Status -> stringResource(R.string.pick_status) to statusChoices().map { PickerOption(it.first.name, it.second) }
    BulkPicker.Priority -> stringResource(R.string.pick_priority) to priorityChoices().map { PickerOption(it.first.name, it.second) }
    BulkPicker.Assignee -> stringResource(R.string.pick_assignee) to (listOf(PickerOption("none", stringResource(R.string.pick_unassigned))) + lookups.members.map { PickerOption(it.id, it.user.name.ifEmpty { it.user.email ?: it.id }) })
    BulkPicker.Team -> stringResource(R.string.pick_team) to (listOf(PickerOption("none", stringResource(R.string.pick_no_team))) + lookups.teams.map { PickerOption(it.id, it.name) })
    BulkPicker.Label -> stringResource(R.string.pick_label) to lookups.tags.map { PickerOption(it.id, it.name) }
}

/** The patch a bulk pick means (and the labels to show on the rows at once). */
internal fun bulkChange(which: BulkPicker, id: String, lookups: WorkspaceLookups): Pair<TicketPatch, List<TagRef>>? = when (which) {
    BulkPicker.Status -> TicketStatus.entries.firstOrNull { it.name == id }?.let { TicketPatch(status = it) to emptyList() }
    BulkPicker.Priority -> Priority.entries.firstOrNull { it.name == id }?.let { TicketPatch(priority = it) to emptyList() }
    BulkPicker.Assignee -> TicketPatch.assign(id.takeIf { it != "none" }) to emptyList()
    BulkPicker.Team -> TicketPatch(teamId = if (id == "none") Ref.Clear else Ref.Set(id)) to emptyList()
    BulkPicker.Label -> lookups.tags.firstOrNull { it.id == id }?.let { TicketPatch(addTags = listOf(it.name)) to listOf(it.ref) }
}

private fun androidxWithNew(c: InboxCallbacks, onNew: () -> Unit) = InboxCallbacks(c.onSearch, c.onLoadMore, c.onRetry, c.onTeamTab, c.onMailboxFolder, onNew)
