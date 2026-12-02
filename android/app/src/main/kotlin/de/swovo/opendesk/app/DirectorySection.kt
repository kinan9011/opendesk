package de.swovo.opendesk.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Company
import de.swovo.opendesk.core.model.Contact
import de.swovo.opendesk.core.model.DirectoryEntity
import de.swovo.opendesk.core.stores.DirectoryRequests
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.ui.components.ConfirmDialog
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.ListDetailHost
import de.swovo.opendesk.ui.components.OdSheet
import de.swovo.opendesk.ui.directory.CompanyDetailContent
import de.swovo.opendesk.ui.directory.CompanyRow
import de.swovo.opendesk.ui.directory.ContactDetailContent
import de.swovo.opendesk.ui.directory.ContactRow
import de.swovo.opendesk.ui.directory.DetailActions
import de.swovo.opendesk.ui.directory.DirectoryListPane
import de.swovo.opendesk.ui.directory.DirectoryTab
import de.swovo.opendesk.ui.directory.EditContent
import de.swovo.opendesk.ui.directory.EditPatch
import de.swovo.opendesk.ui.directory.initialEditValues
import de.swovo.opendesk.ui.directory.problems
import de.swovo.opendesk.ui.ticket.email.LinkAction
import kotlinx.coroutines.launch

private fun parse(selected: String): Pair<DirectoryEntity, String>? {
    val kind = selected.substringBefore(':', ""); val id = selected.substringAfter(':', "")
    if (!Ids.ok(id)) return null
    return when (kind) { "contact" -> DirectoryEntity.Contact to id; "company" -> DirectoryEntity.Company to id; else -> null }
}

/** The Contacts section: people and companies, a list beside the record on a tablet. The glue between the container's stores and the screens. */
@Composable
fun DirectorySection(container: AppContainer, onTicket: (String) -> Unit, onLink: (LinkAction) -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val workspaceKey = container.session.state.collectAsState().value.workspace?.id
    LaunchedEffect(workspaceKey) { container.ensureDirectory() }
    var tab by remember { mutableStateOf(DirectoryTab.People) }
    val contacts by container.contacts.state.collectAsState()
    val companies by container.companies.state.collectAsState()
    val request by container.directoryRequest.collectAsState()
    val role = container.session.state.collectAsState().value.role
    var selected by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(request) { request?.let { selected = it; tab = if (it.startsWith("company:")) DirectoryTab.Companies else DirectoryTab.People; container.directoryRequest.value = null } }
    var editing by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<Set<String>?>(null) }
    val contactLabels by container.contactLabels.labels.collectAsState()
    val companyLabels by container.companyLabels.labels.collectAsState()

    // The record a photo is being chosen for (its id as the list names it), taken when the picker opens, so an answer lands on that record and no other.
    var photoFor by remember { mutableStateOf<de.swovo.opendesk.core.stores.PhotoTarget?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val pickPhoto = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        val target = photoFor; photoFor = null
        val now = container.session.state.value
        // The account and workspace the picture was asked in must still be the open ones: otherwise it is dropped.
        if (uri != null && target != null && target.stillOpen(now.activeAccountId, now.workspace?.id)) scope.launch {
            val bytes = de.swovo.opendesk.core.images.AvatarImage.prepare(context.contentResolver, uri)
            if (!target.stillOpen(container.session.state.value.activeAccountId, container.session.state.value.workspace?.id)) return@launch
            val (entity, rid) = parse(target.record) ?: return@launch
            if (entity == DirectoryEntity.Contact) container.contactDetail(rid).let { if (bytes == null) it.photoRefused() else it.uploadAvatar(bytes) }
            else container.companyDetail(rid).let { if (bytes == null) it.photoRefused() else it.uploadAvatar(bytes) }
        }
    }
    val chooseFor = { id: String -> photoFor = container.session.state.value.let { de.swovo.opendesk.core.stores.PhotoTarget(it.activeAccountId, it.workspace?.id, id) }; pickPhoto.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    ListDetailHost(
        selected = selected, onSelected = { selected = it }, listWidthDp = 340f, modifier = modifier,
        empty = { EmptyState(stringResource(R.string.dir_pick_title), stringResource(R.string.dir_pick_body)) },
        list = { open ->
            val onNew = if (role.canWrite) ({ creating = true; chosen = null }) else null
            if (tab == DirectoryTab.People) DirectoryListPane(
                tab, { tab = it }, contacts, container.contacts::setSearch, { scope.launch { container.contacts.loadMore() } }, container.contacts::reload, onNew, { it.id }, onRefresh = { container.contacts.refresh() },
            ) { c -> ContactRow(c, selected == "contact:${c.id}") { open("contact:${c.id}") } }
            else DirectoryListPane(
                tab, { tab = it }, companies, container.companies::setSearch, { scope.launch { container.companies.loadMore() } }, container.companies::reload, onNew, { it.id }, onRefresh = { container.companies.refresh() },
            ) { c -> CompanyRow(c) { open("company:${c.id}") } }
        },
        detail = { id, compact, close ->
            val (entity, rid) = parse(id) ?: run { EmptyState(stringResource(R.string.dir_gone_title), stringResource(R.string.dir_gone_body)); return@ListDetailHost }
            if (entity == DirectoryEntity.Contact) {
                val store = remember(rid) { container.contactDetail(rid) }
                LaunchedEffect(rid) { store.load() }
                val state by store.state.collectAsState()
                androidx.compose.runtime.DisposableEffect(rid) { onDispose { container.closeDirectoryDetail(rid) } }
                ContactDetailContent(state, role.canWrite, DetailActions(
                    onLink = onLink, onEdit = { editing = id; chosen = state.contact?.tags?.map { it.name }?.toSet() },
                    onBlock = { b -> scope.launch { store.setBlocked(b) } }, onDelete = { deleting = id },
                    onOpenTicket = onTicket, onOpenCompany = { selected = "company:$it"; tab = DirectoryTab.Companies }, onOpenContact = { selected = "contact:$it" }, onClose = close,
                    onPhoto = { chooseFor(id) }, onRemovePhoto = { scope.launch { store.removeAvatar() } },
                ), onBack = close.takeIf { compact })
                if (editing == id) OdSheet(onDismiss = { editing = null }) {
                    val form = "contact:$rid"; var values by remember { mutableStateOf(initialEditValues(seed(state.contact, state.fields), container.directoryEdits.get(form))) }
                    EditContent(
                        stringResource(R.string.dir_edit_title), true, values, state.fields, contactLabels, chosen.orEmpty(), state.busy, state.notice,
                        onChange = { k, v -> container.directoryEdits.set(form, k, v); values = values + (k to v) },
                        onLabel = { n -> chosen = chosen.orEmpty().let { if (n in it) it - n else it + n } },
                        onSave = { scope.launch { if (problems(values, state.fields).isEmpty() && store.update(EditPatch.contact(state.contact, values, state.fields, chosen))) { container.directoryEdits.clear(form); editing = null } } },
                        onCancel = { editing = null },
                    )
                }
                if (deleting == id) ConfirmDialog(stringResource(R.string.dir_delete_contact_title), stringResource(R.string.dir_delete_body), stringResource(R.string.dir_delete), { deleting = null; scope.launch { if (store.delete()) close() } }, { deleting = null }, destructive = true)
            } else {
                val store = remember(rid) { container.companyDetail(rid) }
                LaunchedEffect(rid) { store.load() }
                val state by store.state.collectAsState()
                androidx.compose.runtime.DisposableEffect(rid) { onDispose { container.closeDirectoryDetail(rid) } }
                CompanyDetailContent(state, role.canWrite, DetailActions(
                    onLink = onLink, onEdit = { editing = id; chosen = state.company?.tags?.map { it.name }?.toSet() }, onBlock = {}, onDelete = { deleting = id },
                    onOpenTicket = onTicket, onOpenCompany = {}, onOpenContact = { selected = "contact:$it"; tab = DirectoryTab.People }, onClose = close,
                    onPhoto = { chooseFor(id) }, onRemovePhoto = { scope.launch { store.removeAvatar() } },
                ), onBack = close.takeIf { compact })
                if (editing == id) OdSheet(onDismiss = { editing = null }) {
                    val form = "company:$rid"; var values by remember { mutableStateOf(initialEditValues(seed(state.company, state.fields), container.directoryEdits.get(form))) }
                    EditContent(
                        stringResource(R.string.dir_edit_title), false, values, state.fields, companyLabels, chosen.orEmpty(), state.busy, state.notice,
                        onChange = { k, v -> container.directoryEdits.set(form, k, v); values = values + (k to v) },
                        onLabel = { n -> chosen = chosen.orEmpty().let { if (n in it) it - n else it + n } },
                        onSave = { scope.launch { if (problems(values, state.fields).isEmpty() && store.update(EditPatch.company(state.company, values, state.fields, chosen))) { container.directoryEdits.clear(form); editing = null } } },
                        onCancel = { editing = null },
                    )
                }
                if (deleting == id) ConfirmDialog(stringResource(R.string.dir_delete_company_title), stringResource(R.string.dir_delete_body), stringResource(R.string.dir_delete), { deleting = null; scope.launch { if (store.delete()) close() } }, { deleting = null }, destructive = true)
            }
        },
    )

    if (creating) OdSheet(onDismiss = { creating = false }) {
        val isContact = tab == DirectoryTab.People
        val entity = if (isContact) DirectoryEntity.Contact else DirectoryEntity.Company
        val form = "${entity.fieldEntity}:new"
        var values by remember { mutableStateOf(container.directoryEdits.get(form)) }
        EditContent(
            stringResource(if (isContact) R.string.dir_new_contact else R.string.dir_new_company), isContact, values, emptyList(), if (isContact) contactLabels else companyLabels, chosen.orEmpty(), busy, notice,
            onChange = { k, v -> container.directoryEdits.set(form, k, v); values = values + (k to v) },
            onLabel = { n -> chosen = chosen.orEmpty().let { if (n in it) it - n else it + n } },
            onSave = {
                scope.launch {
                    val patch = if (isContact) EditPatch.contact(null, values, emptyList(), chosen) else EditPatch.company(null, values, emptyList(), chosen)
                    busy = true; notice = null
                    try {
                        // One key per attempt: the same body replays, a change makes a new one.
                        val key = container.directoryEdits.keyFor(form, patch.json().toString())
                        val id = if (isContact) DirectoryRequests.create<Contact>(entity, patch, container.session.api, key).id else DirectoryRequests.create<Company>(entity, patch, container.session.api, key).id
                        container.directoryEdits.clear(form); creating = false
                        if (isContact) container.contacts.reload() else container.companies.reload()
                        selected = "${entity.fieldEntity}:$id"
                    } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (_: Exception) { notice = "Couldn't save. Check the fields and try again." }
                    busy = false
                }
            },
            onCancel = { creating = false },
        )
    }
}

private fun seed(c: Contact?, fields: List<de.swovo.opendesk.core.model.CustomFieldDef>): Map<String, String> = buildMap {
    c ?: return@buildMap
    put("name", c.name); put("email", c.email.orEmpty()); put("phone", c.phone); put("notes", c.notes)
    fields.forEach { d -> c.fields[d.key]?.let { cur -> ((cur as? kotlinx.serialization.json.JsonArray)?.joinToString(",") { (it as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty() } ?: (cur as? kotlinx.serialization.json.JsonPrimitive)?.content)?.let { put("field:${d.key}", it) } } }
}

private fun seed(c: Company?, fields: List<de.swovo.opendesk.core.model.CustomFieldDef>): Map<String, String> = buildMap {
    c ?: return@buildMap
    put("name", c.name); put("domain", c.domain); put("notes", c.notes)
    fields.forEach { d -> c.fields[d.key]?.let { cur -> ((cur as? kotlinx.serialization.json.JsonArray)?.joinToString(",") { (it as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty() } ?: (cur as? kotlinx.serialization.json.JsonPrimitive)?.content)?.let { put("field:${d.key}", it) } } }
}
