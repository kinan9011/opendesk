package de.swovo.opendesk.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.stores.KnowledgeRecordStore
import de.swovo.opendesk.ui.components.ConfirmDialog
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.kb.ChangelogEntryContent
import de.swovo.opendesk.ui.kb.ChangelogForm
import de.swovo.opendesk.ui.kb.ChangelogFormContent
import de.swovo.opendesk.ui.kb.FormActions
import de.swovo.opendesk.ui.kb.KbArticleContent
import de.swovo.opendesk.ui.kb.KbArticleForm
import de.swovo.opendesk.ui.kb.KbArticleFormContent
import de.swovo.opendesk.ui.kb.KbDraftContent
import de.swovo.opendesk.ui.kb.FormBuffer
import de.swovo.opendesk.ui.kb.RecordGone
import de.swovo.opendesk.ui.components.copySensitive
import de.swovo.opendesk.ui.kb.RecordActions
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.ticket.LinkLauncher
import de.swovo.opendesk.ui.ticket.email.LinkAction
import kotlinx.coroutines.launch

/**
 * One article: read, edit, or a new one ([KnowledgeRecordStore.NEW]). The form is the screen's own state, keyed by the record it was made from, and its
 * unsent text is sealed through the record store (restored here, removed once saved). A save and a delete run in the container's scope, so leaving the
 * screen cancels nothing; both are guarded in the store against a second tap.
 */
@Composable
fun ArticleDetail(container: AppContainer, rid: String, env: RichEnv, nowMs: Long, close: () -> Unit, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val hub = container.knowledge
    val epoch by hub.epoch.collectAsState()
    val kb by hub.kb.state.collectAsState()
    val features by container.features.state.collectAsState()
    val role = container.session.state.collectAsState().value.role
    val store = remember(rid, epoch) { hub.article(rid) }
    if (store == null) { EmptyState(stringResource(R.string.kb_gone_title), stringResource(R.string.kb_gone_body)); return }
    DisposableEffect(store) { onDispose { hub.closeArticle(rid, store) } }
    val state by store.state.collectAsState()
    val isNew = rid == KnowledgeRecordStore.NEW
    var editing by remember(store) { mutableStateOf(isNew) }
    val loadedId = state.record?.id
    // What the form shows is the CURRENT record until the person types: a teammate's update arriving meanwhile is what Edit opens.
    val buffer = remember(store) { FormBuffer<KbArticleForm>() }
    val seed = remember(state.record) { state.record?.let { KbArticleForm.of(it) } ?: KbArticleForm() }
    val form = buffer.current(seed)
    var restored by remember(store) { mutableStateOf(false) }
    var deleting by remember(store) { mutableStateOf(false) }
    var drafting by remember(store) { mutableStateOf(false) }
    LaunchedEffect(store, loadedId) { if (isNew || loadedId != null) store.restoreDraft()?.let { buffer.edit(seed.withSealed(it)); restored = true; editing = true } }

    if (state.gone && editing) {
        RecordGone(if (buffer.touched) listOf(form.title, form.markdown).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { null } else null) { copySensitive(context, it) }
    } else if (editing && role.canWrite) {
        KbArticleFormContent(
            form, { buffer.edit(it); store.typed(it.draftJson()) }, kb.collections, state.saving, state.saveError, restored, env, "kb:$rid",
            FormActions(
                onSave = { container.scope.launch { store.save(form.toInput(isUpdate = !isNew).json())?.let { saved -> editing = false; restored = false; buffer.reset(); if (isNew) { hub.closeArticle(rid, store); onOpen("a:${saved.id}") } } } },
                onCancel = { if (isNew) close() else { editing = false } },
                onDraft = if (features.assistantOn) ({ drafting = true }) else null,
                onDiscardDraft = { container.scope.launch { store.discardDraft(); buffer.reset(); restored = false } },
            ),
            modifier,
        )
        if (drafting) DraftDialog(container, onDone = { draft -> val next = form.withDraft(draft); buffer.edit(next); store.typed(next.draftJson()); drafting = false }, onCancel = { drafting = false })
    } else {
        val article = state.record
        KbArticleContent(
            state, kb.collections.firstOrNull { it.id == article?.collectionId }, env, nowMs, role.canWrite,
            RecordActions(
                close, { editing = true }, { openOnTheWeb(container, context, "kb", "articles", rid) }, { deleting = true },
                article?.let { hub.kb.publicUrl(it) }?.let { url -> { LinkLauncher.open(context, LinkAction.Tab(url)) } }, store::load,
            ),
            modifier,
        )
    }
    if (deleting) ConfirmDialog(stringResource(R.string.kb_delete_article_title), stringResource(R.string.kb_delete_body), stringResource(R.string.bulk_delete), { deleting = false; container.scope.launch { store.delete() } }, { deleting = false }, destructive = true)
}

/** One changelog entry, as [ArticleDetail]. */
@Composable
fun EntryDetail(container: AppContainer, rid: String, env: RichEnv, nowMs: Long, close: () -> Unit, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val hub = container.knowledge
    val epoch by hub.epoch.collectAsState()
    val role = container.session.state.collectAsState().value.role
    val store = remember(rid, epoch) { hub.entry(rid) }
    if (store == null) { EmptyState(stringResource(R.string.kb_gone_title), stringResource(R.string.kb_gone_body)); return }
    DisposableEffect(store) { onDispose { hub.closeEntry(rid, store) } }
    val state by store.state.collectAsState()
    val isNew = rid == KnowledgeRecordStore.NEW
    var editing by remember(store) { mutableStateOf(isNew) }
    val loadedId = state.record?.id
    val buffer = remember(store) { FormBuffer<ChangelogForm>() }
    val seed = remember(state.record) { state.record?.let { ChangelogForm.of(it) } ?: ChangelogForm() }
    val form = buffer.current(seed)
    var restored by remember(store) { mutableStateOf(false) }
    var deleting by remember(store) { mutableStateOf(false) }
    LaunchedEffect(store, loadedId) { if (isNew || loadedId != null) store.restoreDraft()?.let { buffer.edit(seed.withSealed(it)); restored = true; editing = true } }

    if (state.gone && editing) {
        RecordGone(if (buffer.touched) listOf(form.title, form.markdown).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { null } else null) { copySensitive(context, it) }
    } else if (editing && role.canWrite) {
        ChangelogFormContent(
            form, { buffer.edit(it); store.typed(it.draftJson()) }, state.saving, state.saveError, restored, env, "log:$rid",
            FormActions(
                onSave = { container.scope.launch { store.save(form.toInput(isUpdate = !isNew).json())?.let { saved -> editing = false; restored = false; buffer.reset(); if (isNew) { hub.closeEntry(rid, store); onOpen("e:${saved.id}") } } } },
                onCancel = { if (isNew) close() else { editing = false } },
                onDiscardDraft = { container.scope.launch { store.discardDraft(); buffer.reset(); restored = false } },
            ),
            modifier,
        )
    } else {
        ChangelogEntryContent(state, env, nowMs, role.canWrite, RecordActions(close, { editing = true }, { openOnTheWeb(container, context, "kb", "changelog", rid) }, { deleting = true }, null, store::load), modifier)
    }
    if (deleting) ConfirmDialog(stringResource(R.string.kb_delete_entry_title), stringResource(R.string.kb_delete_body), stringResource(R.string.bulk_delete), { deleting = false; container.scope.launch { store.delete() } }, { deleting = false }, destructive = true)
}

/** Ollie's draft sheet in a window; the draft it returns only fills the form. */
@Composable
private fun DraftDialog(container: AppContainer, onDone: (de.swovo.opendesk.core.model.KbArticleDraft) -> Unit, onCancel: () -> Unit) {
    val hub = container.knowledge
    var topic by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Ticket>>(emptyList()) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { found = hub.kb.searchTickets("") }
    LaunchedEffect(query) { if (query.isNotBlank()) { kotlinx.coroutines.delay(250); found = hub.kb.searchTickets(query) } }
    de.swovo.opendesk.ui.components.OdSheet(onDismiss = onCancel, full = true) {
        KbDraftContent(
            topic, { topic = it }, found, picked, { query = it }, { id -> picked = if (id in picked) picked - id else picked + id }, busy, notice,
            onMake = {
                busy = true; notice = null
                container.scope.launch {
                    val (draft, why) = hub.kb.draft(picked.toList(), topic)
                    busy = false
                    if (draft != null) onDone(draft) else notice = why?.message
                }
            },
            onCancel = onCancel,
        )
    }
}
