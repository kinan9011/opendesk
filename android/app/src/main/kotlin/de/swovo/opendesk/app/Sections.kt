package de.swovo.opendesk.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import de.swovo.opendesk.core.net.userMessage
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import de.swovo.opendesk.ui.inbox.InboxCallbacks
import de.swovo.opendesk.ui.inbox.InboxHost
import de.swovo.opendesk.ui.inbox.InboxPickers
import kotlinx.coroutines.launch

/** The Inbox section: the list and the ticket beside or after it. The glue between the container's stores and the screens. */
@Composable
fun InboxSection(container: AppContainer, onSection: (de.swovo.opendesk.ui.shell.Section) -> Unit = {}, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val state by container.inbox.state.collectAsState()
    val counts by container.ticketCounts.state.collectAsState()
    val lookups by container.lookups.state.collectAsState()
    val requestedTicket by container.ticketRequest.collectAsState()
    var savedPicker by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val newState by container.newTicket.state.collectAsState()
    val chat by container.chatAlerts.state.collectAsState()
    val search by container.search.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val newPicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents()) { uris ->
        val source = de.swovo.opendesk.core.files.ContentResolverSource(context.contentResolver)
        container.newTicket.attach(uris.map { it.toString() }) { uri -> source.name(uri) to source.size(uri) }
    }
    val presence by container.realtime.presence.collectAsState()
    val session by container.session.state.collectAsState()
    val featuresNow by container.features.state.collectAsState()
    val settingsCtx = session.workspace?.let { de.swovo.opendesk.core.settings.SettingsContext(session.role, it.workspace.ticketsOn, featuresNow.ai.enabled, featuresNow.collabOn, only = if (container.env.isDemo) de.swovo.opendesk.ui.demo.DemoCatalog.ids else null) }
    InboxHost(
        state = state, counts = counts.counts, lookups = lookups, modifier = modifier,
        callbacks = InboxCallbacks(
            onSearch = container.inbox::setSearch,
            onLoadMore = { scope.launch { container.inbox.loadMore() } },
            onRetry = container.inbox::reload,
            onTeamTab = container.inbox::setTeamTab,
            onMailboxFolder = container.inbox::setMailboxFolder,
        ),
        pickers = InboxPickers(container.inbox::setScope, container.inbox::setFilters, container.inbox::setSort),
        navigation = de.swovo.opendesk.ui.inbox.InboxNavigation(onSection = onSection, onPaletteQuery = container.search::setQuery, paletteResults = search.hits?.tickets.orEmpty().take(6), paletteOthers = knowledgeHits(search.hits), onPaletteOther = { id -> openKnowledgeHit(container, id) }, onTicketAction = { action, id -> ticketKeyboardAction(container, action, id, lookups) }, settingsCommands = settingsCtx?.let { c -> de.swovo.opendesk.core.settings.SettingsPalette.entries(c).map { de.swovo.opendesk.ui.components.PaletteItem(it.first, it.second) } }.orEmpty(), onSettingsPage = { paletteId -> settingsCtx?.let { c -> openSettingsFromPalette(container, paletteId, c); onSection(de.swovo.opendesk.ui.shell.Section.Settings) } }, onGo = { action ->
            when (action) {
                de.swovo.opendesk.ui.shortcuts.ShortcutAction.GoMail -> onSection(de.swovo.opendesk.ui.shell.Section.Mail)
                de.swovo.opendesk.ui.shortcuts.ShortcutAction.GoContacts -> onSection(de.swovo.opendesk.ui.shell.Section.Contacts)
                de.swovo.opendesk.ui.shortcuts.ShortcutAction.GoKnowledgeBase -> onSection(de.swovo.opendesk.ui.shell.Section.KnowledgeBase)
                de.swovo.opendesk.ui.shortcuts.ShortcutAction.GoWiki -> onSection(de.swovo.opendesk.ui.shell.Section.Wiki)
                de.swovo.opendesk.ui.shortcuts.ShortcutAction.GoReports -> onSection(de.swovo.opendesk.ui.shell.Section.Reports)
                de.swovo.opendesk.ui.shortcuts.ShortcutAction.GoSettings -> onSection(de.swovo.opendesk.ui.shell.Section.Settings)
                else -> Unit
            }
        }),
        bulk = de.swovo.opendesk.ui.inbox.InboxBulk { request ->
            try {
                val members = lookups.members
                when (request) {
                    is de.swovo.opendesk.ui.inbox.BulkRequest.Change -> container.inbox.bulk(request.ids, request.patch, request.tags, members, container.meRef())
                    is de.swovo.opendesk.ui.inbox.BulkRequest.Delete -> container.inbox.bulkDelete(request.ids)
                    is de.swovo.opendesk.ui.inbox.BulkRequest.ChangeMatching -> container.inbox.bulkMatching(request.patch)
                    de.swovo.opendesk.ui.inbox.BulkRequest.DeleteMatching -> container.inbox.bulkDeleteMatching()
                }
                null
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                error.userMessage
            }
        },
        meId = container.meRef()?.id,
        canWrite = session.role.canWrite,
        presence = presence,
        rowActions = de.swovo.opendesk.ui.inbox.InboxRowActions { ticket, change ->
            try {
                container.inbox.patch(ticket, change, lookups.members, container.meRef())
                null
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                error.userMessage
            }
        },
        selectedTicket = requestedTicket, onSelectedTicket = { container.ticketRequest.value = it },
        newTicket = de.swovo.opendesk.ui.inbox.NewTicketUi(
            state = newState,
            callbacks = de.swovo.opendesk.ui.inbox.NewTicketCallbacks(
                onChange = container.newTicket::update, onSearchContacts = container.newTicket::searchContacts, onRecipient = container.newTicket::setRecipient,
                onUseAddress = container.newTicket::useAddress, onAttach = { newPicker.launch("*/*") }, onRemoveAttachment = container.newTicket::removeAttachment,
                onSavedReplies = { savedPicker = true },
            ),
            onStart = { container.newTicket.start(container.session.api, container.meRef()?.id, lookups.mailboxes) },
            create = { container.newTicket.create()?.also(container.inbox::place)?.id },
        ),
        chatBanner = { open ->
            chat.banner?.let { b ->
                de.swovo.opendesk.ui.inbox.ChatAlertBanner(b, chat.quiet, onOpen = { container.chatAlerts.hideBanner(); open(b.id) },
                    onQuiet = { container.chatAlerts.setQuiet(!chat.quiet); scope.launch { container.prefs.setChatAlertsQuiet(!chat.quiet) } }, onClose = container.chatAlerts::hideBanner)
            }
        },
        detail = { id, layout, close, open -> TicketSection(container, id, layout, close, open) },
    )
    androidx.compose.runtime.LaunchedEffect(state.tickets) { container.realtime.setWatched(state.tickets.take(30).map { it.id }) }
    if (savedPicker) androidx.compose.ui.window.Dialog(onDismissRequest = { savedPicker = false }) {
        de.swovo.opendesk.ui.components.PickerContent(androidx.compose.ui.res.stringResource(de.swovo.opendesk.R.string.composer_pick_saved), lookups.savedReplies.map { de.swovo.opendesk.ui.components.PickerOption(it.id, it.title) }) { o ->
            savedPicker = false; lookups.savedReplies.firstOrNull { it.id == o.id }?.let(container.newTicket::insert)
        }
    }
}

/** The router of keys the list or the ticket pane did not take itself (see [TicketKeyRouter]). */
private fun ticketKeyboardAction(container: AppContainer, action: de.swovo.opendesk.ui.shortcuts.ShortcutAction, id: String?, lookups: de.swovo.opendesk.core.stores.WorkspaceLookups): Boolean =
    container.ticketKeys.handle(action, id)

/** The Notifications section: the list, marking read, and where a tap goes. */
@Composable
fun NotificationsSection(container: AppContainer, onTicket: (String) -> Unit, onSection: (de.swovo.opendesk.ui.shell.Section) -> Unit, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val state by container.notifications.state.collectAsState()
    de.swovo.opendesk.ui.notifications.NotificationsScreen(
        state = state, nowMs = System.currentTimeMillis(), modifier = modifier,
        callbacks = de.swovo.opendesk.ui.notifications.NotificationCallbacks(
            onOpen = { n ->
                scope.launch { container.notifications.markRead(n) }
                when (val target = de.swovo.opendesk.ui.notifications.NotificationStyle.target(n)) {
                    is de.swovo.opendesk.ui.notifications.NotificationTarget.Ticket -> onTicket(target.id)
                    is de.swovo.opendesk.ui.notifications.NotificationTarget.Wiki -> {
                        // The page (and its comment thread) open once, for the open workspace; ids were checked when the target was read.
                        container.session.state.value.workspace?.id?.let { ws -> if (target.pageId != null) container.knowledgeRequest.value = de.swovo.opendesk.core.support.KnowledgeRequest(ws, de.swovo.opendesk.core.support.Destination.WikiPage(null, target.pageId, null, target.threadId)) }
                        onSection(de.swovo.opendesk.ui.shell.Section.Wiki)
                    }
                    // A mention or an assignment in Collab mail: the conversation, by a validated id; the mail section says so when it is gone.
                    de.swovo.opendesk.ui.notifications.NotificationTarget.Mail -> {
                        (n.data as? kotlinx.serialization.json.JsonObject)?.get("thread_id")?.let { it as? kotlinx.serialization.json.JsonPrimitive }?.takeIf { it.isString }?.content?.takeIf(de.swovo.opendesk.core.support.Ids::ok)?.let { container.mailRequest.value = it }
                        onSection(de.swovo.opendesk.ui.shell.Section.Mail)
                    }
                    is de.swovo.opendesk.ui.notifications.NotificationTarget.Web ->
                        container.session.state.value.instance.appOrigin.newBuilder().encodedPath("/").build().resolve(target.path.removePrefix("/"))
                            ?.let { de.swovo.opendesk.ui.ticket.LinkLauncher.open(context, de.swovo.opendesk.ui.ticket.email.LinkAction.Tab(it)) }
                    else -> Unit
                }
            },
            onMarkAllRead = { scope.launch { container.notifications.markAllRead() } },
            onUnreadOnly = container.notifications::setUnreadOnly,
            onLoadMore = { scope.launch { container.notifications.loadMore() } },
            onRetry = { scope.launch { container.notifications.load() } },
        ),
    )
}

/** Articles and wiki pages the palette's query found, as palette rows (text only: the title and which kind it is). */
private fun knowledgeHits(hits: de.swovo.opendesk.core.model.SearchResults?): List<de.swovo.opendesk.ui.components.PaletteItem> {
    hits ?: return emptyList()
    return hits.articles.filter { de.swovo.opendesk.core.support.Ids.ok(it.id) }.take(4).map { de.swovo.opendesk.ui.components.PaletteItem("article:${it.id}", it.displayTitle, "Article") } +
        hits.wikiPages.filter { de.swovo.opendesk.core.support.Ids.ok(it.id) }.take(4).map { de.swovo.opendesk.ui.components.PaletteItem("${it.area.wire}:${it.id}", it.displayTitle, it.area.title) }
}

/** A palette pick of an article or a page: a link into the app, by an id that passed the id check, consumed once like any other link. */
internal fun openKnowledgeHit(container: AppContainer, paletteId: String) {
    val kind = paletteId.substringBefore(':'); val id = paletteId.substringAfter(':', "")
    if (!de.swovo.opendesk.core.support.Ids.ok(id)) return
    val link = when (kind) {
        "article" -> de.swovo.opendesk.core.support.DeepLink.Article(id)
        "wiki" -> de.swovo.opendesk.core.support.DeepLink.Wiki(id, null)
        "pages" -> de.swovo.opendesk.core.support.DeepLink.Pages(id, null)
        else -> return
    }
    container.pendingLink.value = de.swovo.opendesk.core.support.DeepLink.Target(link, null, null)
}

/** A palette pick of a settings page: only a page the person may open now, asked of the settings through the container (stamped with the workspace, consumed once). */
internal fun openSettingsFromPalette(container: AppContainer, paletteId: String, ctx: de.swovo.opendesk.core.settings.SettingsContext) {
    val page = de.swovo.opendesk.core.settings.SettingsPalette.pageFor(paletteId, ctx) ?: return
    val workspace = container.session.state.value.workspace?.id ?: return
    container.settingsRequest.value = de.swovo.opendesk.core.settings.SettingsRequest(workspace, page, null)
}
