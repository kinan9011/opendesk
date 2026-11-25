package de.swovo.opendesk.app

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.WikiArea
import de.swovo.opendesk.core.model.WikiDuplicate
import de.swovo.opendesk.core.model.WikiPageCreate
import de.swovo.opendesk.core.model.WikiRevision
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.SaverState
import de.swovo.opendesk.core.stores.SaverStatus
import de.swovo.opendesk.core.stores.TrashResult
import de.swovo.opendesk.core.stores.WikiPageState
import de.swovo.opendesk.core.stores.WikiSaver
import de.swovo.opendesk.core.stores.WikiTree
import de.swovo.opendesk.core.stores.UndoResult
import de.swovo.opendesk.core.support.DeepLink
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.ui.components.ConfirmDialog
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.PickerDialog
import de.swovo.opendesk.ui.components.PickerOption
import de.swovo.opendesk.ui.components.copyPlain
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.wiki.CommentActions
import de.swovo.opendesk.ui.wiki.CommentComposer
import de.swovo.opendesk.ui.wiki.DatabaseRowsContent
import de.swovo.opendesk.ui.wiki.EditorActions
import de.swovo.opendesk.ui.wiki.HistoryContent
import de.swovo.opendesk.ui.wiki.NewPageContent
import de.swovo.opendesk.ui.wiki.PageMenuActions
import de.swovo.opendesk.ui.wiki.WikiCanvasView
import de.swovo.opendesk.ui.wiki.WikiCommentsContent
import de.swovo.opendesk.ui.wiki.WikiPageActions
import de.swovo.opendesk.ui.wiki.WikiPageContent
import de.swovo.opendesk.ui.wiki.WikiPageEditor
import de.swovo.opendesk.ui.wiki.WikiPageMenu
import kotlinx.coroutines.launch

/**
 * One wiki page in the app: read, edit (the autosaver of the page store, bound to the account and workspace the page was opened under), comments, and the
 * page menu. Every write starts in the container's scope, so leaving the page cancels nothing; a failed move to the trash leaves the page where it is.
 */
@Composable
fun WikiPageDetail(
    container: AppContainer, id: String, env: RichEnv, titles: Map<String, String>, teams: List<Pair<String, String>>, area: WikiArea, nowMs: Long, startEditing: Boolean,
    focusThread: String?, onOpen: (String) -> Unit, onClose: () -> Unit, onNewSubpage: (String) -> Unit, modifier: Modifier = Modifier,
    /** A key's action for the open page (`duplicate`, `move`, `history`); handled once, then [onCommandDone]. */
    command: String? = null, onCommandDone: () -> Unit = {}, pagesOn: Boolean = true,
) {
    val context = LocalContext.current
    val hub = container.knowledge
    val epoch by hub.epoch.collectAsState()
    val wiki by hub.wiki.state.collectAsState()
    val lookups by container.lookups.state.collectAsState()
    val session by container.session.state.collectAsState()
    val role = session.role
    val store = remember(id, epoch) { hub.page(id) }
    if (store == null) { EmptyState(stringResource(R.string.wiki_gone_title), stringResource(R.string.wiki_gone_body)); return }
    DisposableEffect(store) { onDispose { hub.closePage(id, store) } }
    LaunchedEffect(store) { store.loadComments() }
    val ps by store.state.collectAsState()
    val saver by store.saverFlow.collectAsState()
    var editing by remember(store) { mutableStateOf(startEditing) }
    var menu by remember(store) { mutableStateOf(false) }
    var dialog by remember(store) { mutableStateOf<String?>(null) }
    var notice by remember(store) { mutableStateOf<String?>(null) }
    var leftOut by remember(store) { mutableStateOf<Int?>(null) }
    var revisions by remember(store) { mutableStateOf<List<WikiRevision>?>(null) }
    val articleKey = remember(store) { AttemptKey() }
    val restoreKey = remember(store) { AttemptKey() }
    val duplicateKey = remember(store) { AttemptKey() }
    val commentKey = remember(store) { AttemptKey() }
    val replyKeys = remember(store) { de.swovo.opendesk.core.stores.ReplyKeys() }
    var newComment by remember(store) { mutableStateOf("") }
    var sendingComment by remember(store) { mutableStateOf(false) }
    var commentLoaded by remember(store) { mutableStateOf(false) }
    LaunchedEffect(store) { store.commentDraft()?.let { newComment = it }; commentLoaded = true }
    // The store seals the text after a pause, clears it when emptied by hand, and seals it on leave (the hub's flush).
    LaunchedEffect(newComment, commentLoaded) { if (commentLoaded) store.typedComment(newComment) }

    val page = ps.page
    fun openHistory() { dialog = "history"; revisions = null; container.scope.launch { revisions = store.revisions() ?: emptyList() } }
    fun duplicatePage() { container.scope.launch { hub.wiki.duplicate(id, WikiDuplicate(parentId = page?.parentId, area = page?.area), duplicateKey.forBody("dup:$id"))?.let { duplicateKey.reset(); onOpen(it.id) } } }
    val saverState: SaverState? = saver?.let { s -> s.state.collectAsState().value }
    val canEdit = role.canWrite && saver?.canEdit == true && page != null
    val trashRule = hub.wiki.deleteRule(id, role, session.user?.id)
    val me = session.user?.id

    val editor: (@Composable () -> Unit)? = if (editing && canEdit && saver != null && saverState != null) ({
        WikiPageEditor(
            saverState, saver!!.bodyEditable, env,
            EditorActions(
                onTitle = { saver!!.edit(title = it) }, onIcon = { saver!!.edit(icon = it) }, onBody = { saver!!.edit(body = it) },
                onKeepMine = { saver!!.overwrite() }, onUseTheirs = { saver!!.useTheirs() }, onDone = { editing = false; container.scope.launch { saver!!.flush() } },
            ),
        )
    }) else null

    WikiPageContent(
        ps, env, titles, role.canWrite,
        WikiPageActions(onOpen = onOpen, onClose = onClose, onRetry = store::load, onCopyTyped = { text -> de.swovo.opendesk.ui.components.copySensitive(context, text); store.clearTypedCopy() }, onEditOnWeb = { openOnTheWeb(container, context, page?.area?.wire ?: "wiki", id) }),
        modifier = modifier,
        header = {
            if (canEdit && !editing) de.swovo.opendesk.ui.components.Chip(stringResource(R.string.wiki_edit), false, { editing = true }, tag = "wiki-edit")
            de.swovo.opendesk.ui.components.Chip("⋯", false, { menu = true }, tag = "wiki-menu-button")
            WikiPageMenu(
                menu, { menu = false },
                PageMenuActions(
                    favorite = hub.wiki.isFavorite(id), onFavorite = { container.scope.launch { hub.wiki.setFavorite(id, !hub.wiki.isFavorite(id)) } },
                    onSubpage = if (canEdit && page?.isDatabase != true) ({ onNewSubpage(id) }) else null,
                    onDuplicate = if (role.canWrite) ({ duplicatePage() }) else null,
                    onTemplate = if (role.canWrite) ({ container.scope.launch { hub.wiki.duplicate(id, WikiDuplicate(template = true, area = page?.area), duplicateKey.forBody("tpl:$id"))?.let { duplicateKey.reset(); notice = null } } }) else null,
                    onMove = if (canEdit) ({ dialog = "move" }) else null,
                    onCopyLink = { copyPlain(context, session.instance.appOrigin.newBuilder().encodedPath("/").addPathSegment(page?.area?.wire ?: "wiki").addPathSegment(id).build().toString()) },
                    onHistory = { openHistory() },
                    onArticle = if (role.canWrite) ({ container.scope.launch { store.toArticle(articleKey.forBody(id))?.let { r -> articleKey.reset(); leftOut = r.leftOut; if (Ids.ok(r.article.id)) container.pendingLink.value = DeepLink.Target(DeepLink.Article(r.article.id), null, null) } } }) else null,
                    verified = page?.verification?.let { !it.expired } == true, onVerify = if (role.canWrite) ({ container.scope.launch { store.verify(page?.verification?.let { !it.expired } != true, 28) } }) else null,
                    following = ps.following, onFollow = ({ container.scope.launch { store.follow(!ps.following) } }),
                    onTrash = if (trashRule == de.swovo.opendesk.core.stores.WikiDeleteRule.Yes && wiki.nodes.any { it.id == id }) ({ dialog = "trash" }) else null, trashReason = trashRule.reason,
                    onWeb = { openOnTheWeb(container, context, page?.area?.wire ?: "wiki", id) },
                    onMoveArea = if (pagesOn && canEdit && page != null && !page.journal && !page.template) ({ container.scope.launch { hub.wiki.move(id, null, if (page.area == WikiArea.Wiki) WikiArea.Pages else WikiArea.Wiki) } }) else null,
                    moveAreaLabel = if (page?.area == WikiArea.Pages) R.string.wiki_menu_to_wiki else R.string.wiki_menu_to_pages,
                ),
            )
        },
        editor = editor,
        kindContent = { p ->
            if (p.isDatabase && p.database != null) {
                val db = remember(id, epoch) { hub.database(id) }
                if (db != null) {
                    DisposableEffect(db) { onDispose { hub.closeDatabase(id, db) } }
                    val dbState by db.state.collectAsState()
                    DatabaseRowsContent(p.database, dbState, lookups.members.associate { it.id to it.user.name }, onOpen, onNewRow = if (canEdit) ({ dialog = "newrow" }) else null)
                    if (dialog == "newrow") {
                        var rowTitle by remember(db) { mutableStateOf("") }
                        val rowKey = remember(db) { AttemptKey() }
                        Dialog(onDismissRequest = { dialog = null }) {
                            androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.Radius.Panel), color = de.swovo.opendesk.ui.theme.OpendeskTheme.colors.raised) {
                                androidx.compose.foundation.layout.Column(Modifier.padding(20.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                                    androidx.compose.material3.OutlinedTextField(rowTitle, { rowTitle = it.take(200) }, singleLine = true, label = { Text(stringResource(R.string.wiki_row_title)) }, modifier = Modifier.testTag("new-row-title"))
                                    de.swovo.opendesk.ui.auth.PrimaryButton(stringResource(R.string.wiki_new_create), { container.scope.launch { if (db.createRow(rowTitle, kotlinx.serialization.json.JsonObject(emptyMap()), rowKey.forBody(rowTitle))) { rowKey.reset(); dialog = null } } }, enabled = rowTitle.isNotBlank(), tag = "new-row-create")
                                }
                            }
                        }
                    }
                }
            }
            p.canvas?.takeIf { p.isCanvas }?.let { canvas -> WikiCanvasView(canvas, { titles[it] }) }
        },
        comments = {
            WikiCommentsContent(
                ps, env, nowMs, onRetry = store::loadComments, highlight = focusThread,
                actions = if (role.canWrite) CommentActions(
                    onReply = { threadId, text, done -> container.scope.launch { val ok = store.postComment(text, threadId, replyKeys.key(threadId, text)); if (ok) replyKeys.done(threadId); done(ok) } },
                    onResolve = { threadId, resolved -> container.scope.launch { store.resolve(threadId, resolved) } },
                    onDelete = { commentId -> container.scope.launch { store.deleteComment(commentId) } },
                    meId = me, isAdmin = role.isAdmin,
                ) else null,
            ) {
                if (role.canWrite) CommentComposer(newComment, { newComment = it }, sendingComment, {
                    sendingComment = true
                    val text = newComment; val key = commentKey.forBody(text)
                    container.scope.launch { val ok = store.postComment(text, null, key); sendingComment = false; if (ok) { newComment = ""; commentKey.reset() } }
                })
            }
        },
    )
    LaunchedEffect(command, page?.id) {
        if (command == null || page == null) return@LaunchedEffect
        when (command) { "duplicate" -> if (role.canWrite) duplicatePage(); "move" -> if (canEdit) dialog = "move"; "history" -> openHistory() }
        onCommandDone()
    }
    notice?.let { Text(it, modifier = Modifier.testTag("wiki-notice")) }
    leftOut?.let { Text(stringResource(R.string.wiki_article_made, it), modifier = Modifier.testTag("wiki-article-made")) }

    when (dialog) {
        "move" -> {
            val targets = WikiTree.moveTargets(wiki.nodes, id)
            PickerDialog(
                stringResource(R.string.wiki_move_title),
                listOf(PickerOption("__top", stringResource(R.string.wiki_move_top))) + targets.map { PickerOption(it.node.id, "  ".repeat(it.level) + it.node.displayTitle) },
                { o -> dialog = null; container.scope.launch { hub.wiki.move(id, o.id.takeIf { it != "__top" }) } }, { dialog = null },
            )
        }
        "history" -> Dialog(onDismissRequest = { dialog = null }) {
            HistoryContent(revisions, nowMs, if (canEdit) ({ rid -> container.scope.launch { if (Ids.ok(rid) && store.restoreRevision(rid, restoreKey.forBody(rid))) { restoreKey.reset(); dialog = null } } }) else null, { dialog = null })
        }
        "trash" -> ConfirmDialog(
            stringResource(R.string.wiki_trash_confirm_title), stringResource(R.string.wiki_trash_confirm_body), stringResource(R.string.wiki_menu_trash),
            { dialog = null; container.scope.launch { when (val r = hub.wiki.trash(id)) { is TrashResult.Done, TrashResult.Gone -> onClose(); is TrashResult.Failed -> notice = r.message; TrashResult.Ignored -> Unit } } },
            { dialog = null }, destructive = true,
        )
    }
}
