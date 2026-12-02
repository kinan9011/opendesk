package de.swovo.opendesk.app

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import de.swovo.opendesk.core.stores.UndoResult
import de.swovo.opendesk.core.stores.undoMessage
import de.swovo.opendesk.core.support.WikiPlace
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.KbMode
import de.swovo.opendesk.core.support.DeepLink
import de.swovo.opendesk.core.support.Destination
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.core.support.knowledgeSection
import de.swovo.opendesk.ui.components.ConfirmDialog
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.copyPlain
import de.swovo.opendesk.ui.components.copySensitive
import de.swovo.opendesk.ui.components.ListDetailHost
import de.swovo.opendesk.ui.kb.ChangelogEntryContent
import de.swovo.opendesk.ui.kb.KbArticleContent
import de.swovo.opendesk.ui.kb.KbListActions
import de.swovo.opendesk.ui.kb.KbListPane
import de.swovo.opendesk.ui.kb.RecordActions
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.shell.Section
import de.swovo.opendesk.ui.ticket.LinkLauncher
import de.swovo.opendesk.ui.ticket.email.LinkAction
import kotlinx.coroutines.launch

/** What stored documents (articles, entries, pages, comments) need from the app: the instance's origins, the one public-only client, the per-document image gate, and where links go. */
@Composable
fun rememberRichEnv(container: AppContainer): RichEnv {
    val context = LocalContext.current
    val state by container.session.state.collectAsState()
    return remember(state.instance, state.activeAccountId) {
        RichEnv(
            apiOrigin = container.session.api.instance.apiUrl, appOrigin = state.instance.appOrigin, http = container.publicHttp, gate = container.docGate,
            onLink = { LinkLauncher.open(context, it) }, onApp = { link -> container.pendingLink.value = DeepLink.Target(link, null, null) },
        )
    }
}

/** An address of the web app built from validated segments only (an id never builds anything else), opened in a Custom Tab. */
fun openOnTheWeb(container: AppContainer, context: Context, vararg segments: String) {
    if (segments.drop(1).any { !Ids.ok(it) }) return
    val builder = container.session.state.value.instance.appOrigin.newBuilder().encodedPath("/")
    segments.forEach { builder.addPathSegment(it) }
    LinkLauncher.open(context, LinkAction.Tab(builder.build()))
}

/** Starts the hub for the open workspace and re-starts it when the workspace changes (a switch resets it from the session callback). */
@Composable
fun rememberKnowledgeReady(container: AppContainer): Boolean {
    val workspaceKey = container.session.state.collectAsState().value.workspace?.id
    var ready by remember(workspaceKey) { mutableStateOf(false) }
    LaunchedEffect(workspaceKey) { ready = container.ensureKnowledge() }
    return ready
}

/** The Knowledge base section: articles and the changelog, a list beside the record on a tablet. */
@Composable
fun KnowledgeBaseSection(container: AppContainer, modifier: Modifier = Modifier, onSection: (Section) -> Unit = {}) {
    val context = LocalContext.current
    val ready = rememberKnowledgeReady(container)
    val scope = rememberCoroutineScope()
    val hub = container.knowledge
    val epoch by hub.epoch.collectAsState()
    val kb by hub.kb.state.collectAsState()
    val log by hub.changelog.state.collectAsState()
    val role = container.session.state.collectAsState().value.role
    val workspaceKey = container.session.state.collectAsState().value.workspace?.id
    var modeName by rememberSaveable { mutableStateOf(KbMode.Articles.name) }
    val mode = KbMode.valueOf(modeName)
    var selected by remember(workspaceKey) { mutableStateOf<String?>(null) }
    val request by container.knowledgeRequest.collectAsState()
    LaunchedEffect(request, workspaceKey) {
        val r = request ?: return@LaunchedEffect
        if (r.destination.knowledgeSection() != Section.KnowledgeBase || !r.forWorkspace(workspaceKey)) return@LaunchedEffect
        container.knowledgeRequest.value = null
        when (val d = r.destination) {
            is Destination.Article -> { modeName = KbMode.Articles.name; selected = "a:${d.id}" }
            is Destination.Changelog -> { modeName = KbMode.Changelog.name; selected = d.id?.let { "e:$it" } }
            else -> Unit
        }
    }
    DisposableEffect(Unit) { onDispose { container.docGate.clear() } }
    val env = rememberRichEnv(container)
    val nowMs = System.currentTimeMillis()
    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var collectionDialog by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var deletingCollection by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var collectionBusy by remember(workspaceKey) { mutableStateOf(false) }

    de.swovo.opendesk.ui.shortcuts.KnowledgeKeyScope(onSection, { action -> if (action == de.swovo.opendesk.ui.shortcuts.ShortcutAction.PageSearch) { runCatching { searchFocus.requestFocus() }.isSuccess } else false }) {
    ListDetailHost(
        selected = selected, onSelected = { selected = it }, listWidthDp = 360f, modifier = modifier,
        empty = { EmptyState(stringResource(R.string.kb_pick_title), stringResource(R.string.kb_pick_body)) },
        list = { open ->
            KbListPane(
                mode, kb, log, nowMs, selected?.substringAfter(':'),
                KbListActions(
                    onMode = { modeName = it.name }, onSearch = { if (mode == KbMode.Articles) hub.kb.setSearch(it) else hub.changelog.setSearch(it) },
                    onCollection = hub.kb::setCollection, onStatus = hub.kb::setStatus, onFilter = hub.changelog::setFilter, onCategory = hub.changelog::setCategory,
                    onLoadMore = { scope.launch { hub.kb.loadMore() } }, onRetry = { if (mode == KbMode.Articles) hub.kb.reload() else hub.changelog.reload() },
                    onOpenArticle = { open("a:$it") }, onOpenEntry = { open("e:$it") },
                    onNewArticle = if (role.canWrite) ({ open("a:new") }) else null, onNewEntry = if (role.canWrite) ({ open("e:new") }) else null,
                    onNewCollection = if (role.canWrite) ({ collectionDialog = "new" }) else null, onEditCollection = if (role.canWrite) ({ collectionDialog = it.id }) else null,
                    onRefresh = { m -> if (m == KbMode.Articles) hub.kb.refresh() else hub.changelog.refresh() },
                ),
                searchFocus = searchFocus,
            )
        },
        detail = { id, _, close ->
            val kind = id.substringBefore(':', ""); val rid = id.substringAfter(':', "")
            if (!ready || !Ids.ok(rid) || (kind != "a" && kind != "e")) { EmptyState(stringResource(R.string.kb_gone_title), stringResource(R.string.kb_gone_body)); return@ListDetailHost }
            if (kind == "a") ArticleDetail(container, rid, env, nowMs, close, onOpen = { selected = it })
            else EntryDetail(container, rid, env, nowMs, close, onOpen = { selected = it })
        },
    )
    collectionDialog?.let { which ->
        val existing = kb.collections.firstOrNull { it.id == which }
        de.swovo.opendesk.ui.components.OdSheet(onDismiss = { collectionDialog = null }) {
            de.swovo.opendesk.ui.kb.CollectionFormContent(
                existing, collectionBusy,
                onSave = { name, description ->
                    collectionBusy = true
                    container.scope.launch {
                        val ok = if (existing == null) hub.kb.createCollection(name, description) != null else hub.kb.updateCollection(existing.id, name, description)
                        collectionBusy = false
                        if (ok) collectionDialog = null
                    }
                },
                onDelete = existing?.let { { deletingCollection = it.id } }, onCancel = { collectionDialog = null },
            )
        }
    }
    deletingCollection?.let { id ->
        val target = kb.collections.firstOrNull { it.id == id }
        if (target != null) ConfirmDialog(stringResource(R.string.kb_delete_collection_title), stringResource(R.string.kb_delete_collection_body), stringResource(R.string.bulk_delete), { deletingCollection = null; collectionDialog = null; container.scope.launch { hub.kb.deleteCollection(target) } }, { deletingCollection = null }, destructive = true)
    }
    }
}

/** The wiki and Pages: the tree beside the page on a tablet, the page after the tree on a phone. Both areas are one screen with a switch. */
@Composable
fun WikiScreen(container: AppContainer, modifier: Modifier = Modifier, onSection: (Section) -> Unit = {}) {
    val context = LocalContext.current
    val ready = rememberKnowledgeReady(container)
    val hub = container.knowledge
    val epoch by hub.epoch.collectAsState()
    val wiki by hub.wiki.state.collectAsState()
    val session by container.session.state.collectAsState()
    val lookups by container.lookups.state.collectAsState()
    val workspaceKey = session.workspace?.id
    val pagesOn = session.workspace?.workspace?.pagesOn != false
    var areaName by rememberSaveable { mutableStateOf(de.swovo.opendesk.core.model.WikiArea.Wiki.name) }
    val area = if (pagesOn) de.swovo.opendesk.core.model.WikiArea.valueOf(areaName) else de.swovo.opendesk.core.model.WikiArea.Wiki
    var selected by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var focusThread by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var focusTeam by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var trashOpen by remember(workspaceKey) { mutableStateOf(false) }
    var templatesOpen by remember(workspaceKey) { mutableStateOf(false) }
    var pageCommand by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var trashMessage by remember(workspaceKey) { mutableStateOf<String?>(null) }
    // One search state: it goes with the workspace and with the area (a text typed in one area never shows or searches in the other).
    var query by remember(workspaceKey, area) { mutableStateOf("") }
    var hits by remember(workspaceKey) { mutableStateOf<List<de.swovo.opendesk.core.model.WikiSearchHit>?>(null) }
    // A search is the server's, debounced; an answer to an older text is dropped, and the text is never kept.
    LaunchedEffect(query, area, epoch) {
        val q = query.trim()
        if (q.length < 2) { hits = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(250)
        val found = hub.wiki.search(q, area)
        if (query.trim() == q) hits = found ?: emptyList()
    }
    val request by container.knowledgeRequest.collectAsState()
    LaunchedEffect(request, workspaceKey) {
        val r = request ?: return@LaunchedEffect
        if (r.destination.knowledgeSection() != Section.Wiki || !r.forWorkspace(workspaceKey)) return@LaunchedEffect
        container.knowledgeRequest.value = null
        (r.destination as? Destination.WikiPage)?.let { d ->
            d.area?.let { areaName = it.name }
            d.id?.takeIf(Ids::ok)?.let { selected = it; focusThread = d.threadId?.takeIf(Ids::ok) }
            // A place of the wiki a link named (consumed with the request, once): the trash, the templates, or a teamspace (its pages open and the list scrolls to it).
            when (val place = WikiPlace.parse(d.place)) {
                WikiPlace.Trash -> trashOpen = true
                WikiPlace.Templates -> templatesOpen = true
                is WikiPlace.Team -> { focusTeam = place.id; hub.wiki.expand(hub.wiki.state.value.nodes.filter { it.teamId == place.id && it.parentId == null }.map { it.id }) }
                WikiPlace.None -> Unit
            }
        }
    }
    DisposableEffect(Unit) { onDispose { container.docGate.clear() } }
    val env = rememberRichEnv(container)
    val nowMs = System.currentTimeMillis()
    val titles = remember(wiki.nodes) { wiki.nodes.associate { it.id to it.displayTitle } }
    val role = session.role
    var newPageParent by remember(workspaceKey) { mutableStateOf<String?>(null) }
    var creating by remember(workspaceKey) { mutableStateOf(false) }
    var fresh by remember(workspaceKey) { mutableStateOf<Set<String>>(emptySet()) }
    var undoMessage by remember(workspaceKey) { mutableStateOf<String?>(null) }
    val needsParent = stringResource(R.string.wiki_undo_needs_parent)
    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val openPage by (selected?.let { id -> remember(id, epoch) { hub.page(id) } }?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(de.swovo.opendesk.core.stores.WikiPageState()) }).collectAsState()
    val wikiKeys: (de.swovo.opendesk.ui.shortcuts.ShortcutAction) -> Boolean = { action ->
        val id = selected
        when (action) {
            de.swovo.opendesk.ui.shortcuts.ShortcutAction.PageSearch -> runCatching { searchFocus.requestFocus() }.isSuccess
            de.swovo.opendesk.ui.shortcuts.ShortcutAction.PageNew -> if (role.canWrite) { newPageParent = ""; true } else false
            de.swovo.opendesk.ui.shortcuts.ShortcutAction.PageNewSubpage -> if (role.canWrite && id != null && Ids.ok(id) && openPage.page?.isDatabase != true) { newPageParent = id; true } else false
            // The open page is the target of every page key.
            de.swovo.opendesk.ui.shortcuts.ShortcutAction.PageDuplicate -> if (role.canWrite && id != null && Ids.ok(id)) { pageCommand = "duplicate"; true } else false
            de.swovo.opendesk.ui.shortcuts.ShortcutAction.PageMove -> if (role.canWrite && id != null && Ids.ok(id)) { pageCommand = "move"; true } else false
            de.swovo.opendesk.ui.shortcuts.ShortcutAction.PageHistory -> if (id != null && Ids.ok(id)) { pageCommand = "history"; true } else false
            de.swovo.opendesk.ui.shortcuts.ShortcutAction.PageParent -> openPage.page?.parentId?.takeIf(Ids::ok)?.let { selected = it; true } ?: false
            de.swovo.opendesk.ui.shortcuts.ShortcutAction.PageFavorite -> if (id != null && Ids.ok(id)) { container.scope.launch { hub.wiki.setFavorite(id, !hub.wiki.isFavorite(id)) }; true } else false
            de.swovo.opendesk.ui.shortcuts.ShortcutAction.PageCopyLink -> if (id != null && Ids.ok(id)) {
                val area = openPage.page?.area?.wire ?: "wiki"
                container.session.state.value.instance.appOrigin.newBuilder().encodedPath("/").addPathSegment(area).addPathSegment(id).build().let { copyPlain(context, it.toString()) }; true
            } else false
            else -> false
        }
    }

    de.swovo.opendesk.ui.shortcuts.KnowledgeKeyScope(onSection, wikiKeys) {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    ListDetailHost(
        selected = selected, onSelected = { selected = it }, listWidthDp = 340f, modifier = modifier,
        empty = { EmptyState(stringResource(R.string.wiki_pick_title), stringResource(R.string.wiki_pick_body)) },
        list = { open ->
            de.swovo.opendesk.ui.wiki.WikiTreePane(
                wiki, area, pagesOn, lookups.teams.associate { it.id to it.name }, hits, selected,
                de.swovo.opendesk.ui.wiki.WikiTreeActions(
                    onArea = { areaName = it.name }, onSearch = { query = it }, onOpen = { open(it) }, onToggle = hub.wiki::toggle, onRetry = hub.wiki::reload,
                    onNewPage = if (role.canWrite) ({ newPageParent = "" }) else null, onTrash = { trashOpen = true }, onTemplates = if (role.canWrite) ({ templatesOpen = true }) else null,
                    onWeb = { openOnTheWeb(container, context, area.wire) },
                    onToday = if (role.canWrite) ({
                        container.scope.launch {
                            val now = java.time.LocalDate.now()
                            hub.wiki.daily(now.toString(), now.format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d", java.util.Locale.getDefault())), "Journal", area)?.let { selected = it.id }
                        }
                    }) else null,
                ),
                searchFocus = searchFocus, query = query, focusTeam = focusTeam,
                onRefresh = { hub.wiki.refresh() },
            )
        },
        detail = { id, _, close ->
            if (!ready || !Ids.ok(id)) { EmptyState(stringResource(R.string.wiki_gone_title), stringResource(R.string.wiki_gone_body)); return@ListDetailHost }
            val openStore = remember(id, epoch, ready) { hub.page(id) }
            val pageArea = openStore?.state?.collectAsState()?.value?.page?.area
            // The tree follows the page: a page of the other area (from a link or a notification) switches to it.
            LaunchedEffect(pageArea) { pageArea?.let { if (pagesOn || it == de.swovo.opendesk.core.model.WikiArea.Wiki) areaName = it.name } }
            de.swovo.opendesk.app.WikiPageDetail(
                container, id, env, titles, lookups.teams.map { it.id to it.name }, area, nowMs, startEditing = id in fresh, focusThread = focusThread,
                onOpen = { selected = it }, onClose = close, onNewSubpage = { newPageParent = it },
                command = pageCommand, onCommandDone = { pageCommand = null }, pagesOn = pagesOn,
            )
        },
    )
    de.swovo.opendesk.ui.wiki.UndoBanner(wiki.undo, undoMessage ?: wiki.message, { token ->
        container.scope.launch {
            val r = hub.wiki.undo(token)
            undoMessage = undoMessage(r, needsParent)
            if (r == UndoResult.Restored) selected = token.pageId
        }
    }, { undoMessage = null; hub.wiki.dismissUndo(); hub.wiki.clearMessage() }, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
    LaunchedEffect(wiki.undo) { if (wiki.undo != null) { kotlinx.coroutines.delay(10_000); hub.wiki.dismissUndo() } }
    newPageParent?.let { parent ->
        val key = remember(parent) { de.swovo.opendesk.core.stores.AttemptKey() }
        de.swovo.opendesk.ui.components.OdSheet(onDismiss = { newPageParent = null; creating = false }) {
            de.swovo.opendesk.ui.wiki.NewPageContent(
                parent.takeIf { it.isNotEmpty() }?.let { titles[it] }, lookups.teams.map { it.id to it.name }, area, creating, wiki.message,
                onCreate = { title, kind, space, team ->
                    creating = true
                    val parentId = parent.takeIf { it.isNotEmpty() && Ids.ok(it) }
                    val body = de.swovo.opendesk.core.model.WikiPageCreate(title, parentId = parentId, kind = kind.takeIf { it != "page" }, space = space.takeIf { parentId == null }, teamId = team?.takeIf(Ids::ok), area = area)
                    container.scope.launch {
                        val page = hub.wiki.create(body, key.forBody(body.json().toString()))
                        creating = false
                        if (page != null) { key.reset(); fresh = fresh + page.id; selected = page.id; newPageParent = null }
                    }
                },
                onCancel = { newPageParent = null; creating = false },
            )
        }
    }
    if (templatesOpen) {
        var templates by remember(area) { mutableStateOf<List<de.swovo.opendesk.core.model.WikiNode>?>(null) }
        val useKey = remember { de.swovo.opendesk.core.stores.AttemptKey() }
        LaunchedEffect(templatesOpen) { templates = hub.wiki.templates() ?: emptyList() }
        de.swovo.opendesk.ui.components.OdSheet(onDismiss = { templatesOpen = false }) {
            de.swovo.opendesk.ui.wiki.TemplatesContent(templates, { tid ->
                container.scope.launch {
                    if (Ids.ok(tid)) hub.wiki.duplicate(tid, de.swovo.opendesk.core.model.WikiDuplicate(space = "workspace", area = area), useKey.forBody("use:$tid:${area.wire}"))?.let { useKey.reset(); fresh = fresh + it.id; selected = it.id; templatesOpen = false }
                }
            }, { templatesOpen = false })
        }
    }
    if (trashOpen) {
        var trashed by remember(area) { mutableStateOf<List<de.swovo.opendesk.core.model.WikiTrashedPage>?>(null) }
        var purge by remember(area) { mutableStateOf<String?>(null) }
        LaunchedEffect(area, trashOpen, wiki.nodes.size) { trashed = hub.wiki.trashed(area) ?: emptyList() }
        de.swovo.opendesk.ui.components.OdSheet(onDismiss = { trashOpen = false }) {
            de.swovo.opendesk.ui.wiki.TrashContent(
                trashed, { page -> de.swovo.opendesk.core.stores.WikiTree.purgeRule(page.createdById, role, session.user?.id) },
                onRestore = { rid -> container.scope.launch { val account = session.activeAccount; if (account != null && workspaceKey != null && Ids.ok(rid)) { trashMessage = undoMessage(hub.wiki.undo(de.swovo.opendesk.core.stores.UndoToken(rid, area, account.id, workspaceKey)), needsParent); trashed = hub.wiki.trashed(area) ?: emptyList() } } }, onDelete = { purge = it }, onClose = { trashOpen = false; trashMessage = null }, message = trashMessage,
            )
        }
        purge?.let { pid -> ConfirmDialog(stringResource(R.string.wiki_trash_delete_title), stringResource(R.string.wiki_trash_delete_body), stringResource(R.string.wiki_trash_delete), { purge = null; container.scope.launch { hub.wiki.deleteForever(pid); trashed = hub.wiki.trashed(area) ?: emptyList() } }, { purge = null }, destructive = true) }
    }
    }
    }
}

/** Reports: figures, charts, tables and each agent's work for a period and team; the grid has more columns on a wider window. */
@Composable
fun ReportsScreen(container: AppContainer, modifier: Modifier = Modifier, onSection: (Section) -> Unit = {}) {
    rememberKnowledgeReady(container)
    val hub = container.knowledge
    val state by hub.reports.state.collectAsState()
    val lookups by container.lookups.state.collectAsState()
    val workspaceKey = container.session.state.collectAsState().value.workspace?.id
    val request by container.knowledgeRequest.collectAsState()
    LaunchedEffect(request, workspaceKey) {
        val r = request ?: return@LaunchedEffect
        if (r.destination.knowledgeSection() == Section.Reports && r.forWorkspace(workspaceKey)) container.knowledgeRequest.value = null
    }
    val size = androidx.compose.material3.adaptive.currentWindowAdaptiveInfo().windowSizeClass
    val today = java.time.LocalDate.now()
    de.swovo.opendesk.ui.shortcuts.KnowledgeKeyScope(onSection, { false }) {
    de.swovo.opendesk.ui.reports.ReportsContent(
        state, lookups.teams.map { it.id to it.name }, today, de.swovo.opendesk.ui.reports.ReportFormat.columns(size),
        de.swovo.opendesk.ui.reports.ReportsActions(
            onRange = { hub.reports.setRange(de.swovo.opendesk.core.model.ReportRange.preset(it, java.time.LocalDate.now())) },
            onTeam = { hub.reports.setTeam(it) }, onRetry = hub.reports::reload, onRetryAgents = hub.reports::reloadAgents, onRefresh = { hub.reports.refresh() },
        ),
        modifier,
    )
    }
}
