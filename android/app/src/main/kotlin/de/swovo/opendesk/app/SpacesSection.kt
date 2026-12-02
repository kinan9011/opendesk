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
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.EverywhereList
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.MailBox
import de.swovo.opendesk.core.model.Space
import de.swovo.opendesk.core.model.SpaceItem
import de.swovo.opendesk.core.model.SpaceKinds
import de.swovo.opendesk.core.stores.MailScope
import de.swovo.opendesk.core.support.DeepLink
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.ui.components.ConfirmDialog
import de.swovo.opendesk.ui.spaces.AddableRow
import de.swovo.opendesk.ui.spaces.EverywhereContent
import de.swovo.opendesk.ui.spaces.SpaceEditorCallbacks
import de.swovo.opendesk.ui.spaces.SpaceEditorContent
import de.swovo.opendesk.ui.spaces.SpaceRowView
import de.swovo.opendesk.ui.spaces.SpaceScreenCallbacks
import de.swovo.opendesk.ui.spaces.SpaceScreenContent
import de.swovo.opendesk.ui.spaces.SpaceSwitcherContent
import kotlinx.coroutines.launch

/** The Spaces section: the picked Space, the switcher, the editor, and the Everywhere lists. */
@Composable
fun SpacesSection(container: AppContainer, onLink: (DeepLink) -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val spaces by container.spaces.state.collectAsState()
    val session by container.session.state.collectAsState()
    val lookups by container.lookups.state.collectAsState()
    val features by container.features.state.collectAsState()
    val mail by container.mail.state.collectAsState()
    val overview by container.overview.state.collectAsState()
    val everywhere by container.everywhere.state.collectAsState()
    var dialog by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Space?>(null) }
    var list by remember { mutableStateOf<EverywhereList?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val workspaces = session.memberships.map { it.id to it.workspace.name }
    val several = workspaces.size > 1
    val current = session.workspace?.id
    // Other workspaces' numbers stay live while this screen is up.
    DisposableEffect(several) { if (several) container.overview.follow(); onDispose { if (several) container.overview.unfollow() } }
    fun workspaceName(id: String) = workspaces.firstOrNull { it.first == id }?.second.orEmpty()
    val shown = overview.workspaces.map { it.id }.filter { it !in overview.hidden }.ifEmpty { workspaces.map { it.first } }.toSet()
    LaunchedEffect(list, shown) { list?.let { l -> container.everywhere.load(l, if (l == EverywhereList.Mail) shown.filter { overview.overview(it)?.mailCounts != null } else shown) } }

    fun rowView(item: SpaceItem): SpaceRowView? {
        if (item.kind in SpaceKinds.MAIL && !features.collabOn) return null
        if (item.workspaceId.isNotEmpty() && item.workspaceId !in workspaces.map { it.first }) return null
        val same = item.workspaceId == current || item.workspaceId.isEmpty()
        val label = item.name ?: when (item.kind) {
            SpaceKinds.TICKET_FOLDER -> Folder.entries.firstOrNull { it.raw == item.id }?.title
            SpaceKinds.TEAM -> if (same) lookups.teams.firstOrNull { it.id == item.id }?.name else null
            SpaceKinds.VIEW -> if (same) lookups.views.firstOrNull { it.id == item.id }?.name else null
            SpaceKinds.BOX -> MailBox.of(item.id)?.wire?.replaceFirstChar { it.uppercase() }
            SpaceKinds.ACCOUNT -> if (same) mail.account(item.id)?.label else null
            SpaceKinds.FOLDER -> if (same) mail.folder(item.id)?.name else null
            SpaceKinds.PAGE -> item.id.replaceFirstChar { it.uppercase() }
            SpaceKinds.EVERYWHERE -> if (item.id == "mail") "All mail" else "Assigned to me"
            else -> null
        } ?: return null
        val count = if (item.kind == SpaceKinds.TICKET_FOLDER) Folder.entries.firstOrNull { it.raw == item.id }?.count(if (same) container.ticketCounts.state.value.counts else overview.overview(item.workspaceId)?.ticketCounts) else null
        return SpaceRowView(item, label, if (item.workspaceId.isNotEmpty() && !same) workspaceName(item.workspaceId) else null, count)
    }

    fun open(item: SpaceItem) {
        val link: DeepLink? = when (item.kind) {
            SpaceKinds.TICKET_FOLDER -> Folder.entries.firstOrNull { it.raw == item.id }?.let { DeepLink.Inbox("/inbox/${it.raw}", emptyMap()) }
            SpaceKinds.TEAM -> if (Ids.ok(item.id)) DeepLink.Inbox("/teams/${item.id}", emptyMap()) else null
            SpaceKinds.VIEW -> if (Ids.ok(item.id)) DeepLink.Inbox("/views/${item.id}", emptyMap()) else null
            SpaceKinds.BOX, SpaceKinds.ACCOUNT, SpaceKinds.FOLDER -> {
                container.pendingMailScope = when (item.kind) {
                    SpaceKinds.BOX -> MailBox.of(item.id)?.let { MailScope(box = it) }
                    SpaceKinds.ACCOUNT -> if (Ids.ok(item.id)) MailScope(accountId = item.id) else null
                    else -> mail.folder(item.id)?.let { MailScope(folderId = it.id, accountId = it.accountId) }
                }
                // In this workspace the scope applies at once and is not kept; for another one it waits for the restart that follows the switch.
                if (item.workspaceId == current || item.workspaceId.isEmpty()) { container.pendingMailScope?.let(container.mail::setScope); container.pendingMailScope = null }
                DeepLink.Mail(null)
            }
            SpaceKinds.PAGE -> when (item.id) { "contacts" -> DeepLink.Contact(null); "knowledge" -> DeepLink.Kb; "wiki" -> DeepLink.Wiki(null, null); "reports" -> DeepLink.Reports; else -> null }
            SpaceKinds.WIKI_PAGE -> if (Ids.ok(item.id)) DeepLink.Wiki(item.id, null) else null
            SpaceKinds.WIKI_SPACE -> if (Ids.ok(item.id)) DeepLink.Wiki(null, "space:" + item.id) else null
            SpaceKinds.EVERYWHERE -> { list = if (item.id == "mail") EverywhereList.Mail else EverywhereList.Mine; null }
            else -> null
        }
        if (link == null) return
        if (item.workspaceId.isEmpty() || item.workspaceId == current) onLink(link) else container.openIn(item.workspaceId, link)
    }

    fun addable(): List<AddableRow> = buildList {
        val w = current ?: return@buildList
        Folder.entries.forEach { add(AddableRow(SpaceItem(w, SpaceKinds.TICKET_FOLDER, it.raw), it.title)) }
        lookups.teams.forEach { add(AddableRow(SpaceItem(w, SpaceKinds.TEAM, it.id), it.name)) }
        lookups.views.forEach { add(AddableRow(SpaceItem(w, SpaceKinds.VIEW, it.id), it.name)) }
        if (features.collabOn) { MailBox.entries.take(4).forEach { add(AddableRow(SpaceItem(w, SpaceKinds.BOX, it.wire), it.wire.replaceFirstChar { c -> c.uppercase() })) }; mail.accounts.forEach { add(AddableRow(SpaceItem(w, SpaceKinds.ACCOUNT, it.id), it.label)) } }
        listOf("contacts" to "Contacts", "knowledge" to "Knowledge base", "wiki" to "Wiki", "reports" to "Reports").forEach { (id, name) -> add(AddableRow(SpaceItem(w, SpaceKinds.PAGE, id), name)) }
        if (several) { add(AddableRow(SpaceItem("", SpaceKinds.EVERYWHERE, "mine"), "Assigned to me everywhere")); add(AddableRow(SpaceItem("", SpaceKinds.EVERYWHERE, "mail"), "All mail everywhere")) }
    }

    list?.let { l ->
        EverywhereContent(
            l, everywhere.mineRows(shown), everywhere.mailRows(shown), ::workspaceName, everywhere.failed[l]?.size ?: 0, l in everywhere.loadedOnce,
            onTicket = { r -> if (r.workspaceId == current) onLink(DeepLink.Ticket(r.item.id, "/inbox/mine")) else container.openIn(r.workspaceId, DeepLink.Ticket(r.item.id, "/inbox/mine")) },
            onThread = { r -> if (r.workspaceId == current) onLink(DeepLink.Mail(r.item.id)) else container.openIn(r.workspaceId, DeepLink.Mail(r.item.id)) },
            onClose = { list = null },
        )
        return
    }
    SpaceScreenContent(
        spaces.active, ::rowView,
        SpaceScreenCallbacks(
            onSwitch = { dialog = "switch" }, onEdit = { editing = spaces.active; error = null },
            onNew = { editing = container.spaces.newSpace("My space").copy(sections = listOf(de.swovo.opendesk.core.model.SpaceSection("s-main"))); error = null },
            onRow = ::open,
            onCollapse = { sec, collapsed -> spaces.active?.let { sp -> scope.launch { container.spaces.upsert(sp.copy(sections = sp.sections.map { if (it.id == sec) it.copy(collapsed = collapsed) else it })) } } },
        ),
        modifier,
    )
    if (dialog == "switch") de.swovo.opendesk.ui.components.OdSheet(onDismiss = { dialog = null }) {
        SpaceSwitcherContent(
            spaces.spaces, spaces.activeId, workspaces, current, several,
            onSpace = { container.spaces.pick(it); dialog = null }, onWorkspace = { id -> dialog = null; session.memberships.firstOrNull { it.id == id }?.let { m -> scope.launch { container.session.select(m) } } },
            onEverywhere = { list = it; dialog = null }, onNew = { dialog = null; editing = container.spaces.newSpace("My space").copy(sections = listOf(de.swovo.opendesk.core.model.SpaceSection("s-main"))); error = null },
        )
    }
    editing?.let { sp ->
        val isNew = spaces.spaces.none { it.id == sp.id }
        de.swovo.opendesk.ui.components.OdSheet(onDismiss = { editing = null }, full = true) {
            SpaceEditorContent(sp, addable(), error, SpaceEditorCallbacks(
                onSave = { edited -> scope.launch { val failure = container.spaces.upsert(edited); if (failure == null) { editing = null; if (isNew) container.spaces.pick(edited.id) } else error = failure } },
                onCancel = { editing = null },
                onDelete = if (isNew) null else ({ dialog = "delete" }), onDuplicate = if (isNew) null else ({ scope.launch { container.spaces.duplicate(sp.id); editing = null } }),
            ))
        }
        if (dialog == "delete") ConfirmDialog(androidx.compose.ui.res.stringResource(R.string.spaces_delete_title), androidx.compose.ui.res.stringResource(R.string.spaces_delete_body), androidx.compose.ui.res.stringResource(R.string.spaces_delete), { dialog = null; scope.launch { container.spaces.delete(sp.id); editing = null } }, { dialog = null }, destructive = true)
    }
}
