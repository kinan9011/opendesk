package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.settings.spec.SpecPage
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.AgentSpecs
import de.swovo.opendesk.core.stores.settings.agent.DocsState
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** The calls of the knowledge page, per kind (`website`, `snippet`, `file`): each runs in the container's scope, so leaving the page cancels the wait, never the write. */
class KnowledgeActions(
    val open: (kind: String, id: String?) -> Unit,
    val close: () -> Unit,
    val save: suspend (kind: String, Map<String, FieldValue>) -> String?,
    val delete: suspend (kind: String, id: String) -> String?,
    val sync: suspend (kind: String, id: String) -> String?,
    val toggle: suspend (kind: String, id: String, Map<String, FieldValue>) -> String?,
    val openDocs: (sourceId: String) -> Unit,
    val closeDocs: () -> Unit,
    val moreDocs: suspend () -> Unit,
    val excludeDoc: suspend (docId: String) -> String?,
    val onWeb: () -> Unit,
)

private fun JsonObject.num(key: String): Long = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: 0L

/** The words for a source's status: the app's own, for the code. The server's `error` is a fixed message of its own, shown as bounded plain text beside it. */
internal fun knowledgeStatusLine(source: JsonObject): String {
    val status = when (source.text("status")) {
        "pending" -> "Waiting to start"
        "syncing" -> "Reading"
        "ready" -> "Ready"
        "error" -> "Couldn't read it"
        else -> "Unknown"
    }
    val error = if (source.text("status") == "error") PlainText.clean(source.text("error"), 160).ifEmpty { null } else null
    return listOfNotNull(status, error).joinToString(": ")
}

private fun docsAndChars(s: JsonObject) = "${s.num("doc_count")} document${if (s.num("doc_count") == 1L) "" else "s"} · ${s.num("char_count")} characters"

/** What the agent may answer from: websites it reads, snippets you write and files. Addresses are shown as plain text and never opened or fetched by the app; making a file is on the web. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KnowledgePage(
    websites: SpecListState, snippets: SpecListState, files: SpecListState, docs: DocsState,
    canWrite: Boolean, actions: KnowledgeActions, formKey: Any, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var deleting by remember(formKey) { mutableStateOf<Pair<String, JsonObject>?>(null) }
    var excluding by remember(formKey) { mutableStateOf<JsonObject?>(null) }
    val anyOpen = websites.open != null || snippets.open != null || files.open != null
    // A website's page is left out of later reads; a file's document is removed (the server keeps no exclusion for a file).
    val isFile = docs.sourceId != null && files.items.any { it.text("id") == docs.sourceId }
    EscapeCloses(anyOpen) { actions.close() }
    EscapeCloses(docs.sourceId != null && !anyOpen) { actions.closeDocs() }
    fun run(block: suspend () -> String?) { scope.launch { notice = block()?.takeIf { it != SettingsText.BUSY } } }
    SettingsPageScaffold("Knowledge", modifier, onBack) {
        (notice ?: websites.error ?: snippets.error ?: files.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see what the agent answers from. Changing it is for admins.")
        Section("Websites", "website", websites, AgentSpecs.websitePage, canWrite, actions, formKey, "Add a website", { deleting = it }, ::run, docs.sourceId)
        Section("Snippets", "snippet", snippets, AgentSpecs.snippetPage, canWrite, actions, formKey, "Add a snippet", { deleting = it }, ::run, docs.sourceId)
        Section("Files", "file", files, AgentSpecs.filePage, canWrite, actions, formKey, null, { deleting = it }, ::run, docs.sourceId)
        if (canWrite) SecondaryButton("Add a file on the web", actions.onWeb, tag = "knowledge-file-web")
        if (docs.sourceId != null) DocsPanel(docs, canWrite, isFile, actions, { excluding = it }, ::run)
    }
    deleting?.let { (kind, s) ->
        Dialog(onDismissRequest = { deleting = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Delete this source?", listOf("“${PlainText.clean(s.text("name"), 40)}”", "Its documents and what was read from it are removed", "The agent stops answering from it"), "Delete"),
                { deleting = null; run { actions.delete(kind, s.text("id")) } }, { deleting = null },
            )
        }
    }
    excluding?.let { d ->
        Dialog(onDismissRequest = { excluding = null }) {
            ConfirmPlanContent(
                if (isFile) ConfirmPlan("Remove this document?", listOf("“${PlainText.clean(d.text("title"), 60)}”", "It is removed from what the agent reads"), "Remove")
                else ConfirmPlan("Leave this page out?", listOf("“${PlainText.clean(d.text("title"), 60)}”", "It stays out of later reads of this website"), "Leave it out"),
                { excluding = null; run { actions.excludeDoc(d.text("id")) } }, { excluding = null },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Section(
    title: String, kind: String, state: SpecListState, page: SpecPage, canWrite: Boolean, actions: KnowledgeActions, formKey: Any, addLabel: String?,
    onDelete: (Pair<String, JsonObject>) -> Unit, run: (suspend () -> String?) -> Unit, docsOpenFor: String?,
) {
    SettingsSection(title) {
        if (canWrite && addLabel != null) SecondaryButton(addLabel, { actions.open(kind, null) }, tag = "knowledge-add-$kind")
        state.open?.let { open ->
            key(formKey) {
                SpecForm(page, open, canWrite, if (open.id == null) addLabel ?: "New" else "Edit", "knowledge-form-$kind", { e -> actions.save(kind, e) }, actions.close)
                if (kind == "website" && open.id != null) Text("Changing the address or the paths reads the website again.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("knowledge-reread-hint"))
            }
        }
        if (state.loaded && state.items.isEmpty() && state.open == null && state.error == null) Text("None yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("knowledge-empty-$kind"))
        for (s in state.items) {
            val id = s.text("id")
            val enabled = s.flag("enabled")
            val subtitle = listOfNotNull(
                knowledgeStatusLine(s), if (enabled) null else "Off", docsAndChars(s),
                (s["website"] as? JsonObject)?.text("url")?.let { PlainText.clean(it, 80) }?.ifEmpty { null },
            ).joinToString(" · ")
            SettingsRow(PlainText.clean(s.text("name"), 60), subtitle = subtitle, tag = "source-$id")
            if (kind == "snippet") (s["snippet"] as? JsonObject)?.let { sn ->
                Text(PlainText.block(sn.text("answer"), 300), style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("snippet-answer-$id"))
            }
            val busy = s.text("status") == "pending" || s.text("status") == "syncing"
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (kind != "snippet") TextLink(if (docsOpenFor == id) "Hide documents" else "Documents", { if (docsOpenFor == id) actions.closeDocs() else actions.openDocs(id) }, tag = "source-docs-$id")
                if (canWrite) {
                    TextLink("Edit", { actions.open(kind, id) }, tag = "source-edit-$id")
                    TextLink(if (enabled) "Turn off" else "Turn on", { run { actions.toggle(kind, id, mapOf("enabled" to FieldValue.Flag(!enabled))) } }, tag = "source-toggle-$id")
                    // A control that cannot act is not drawn: a snippet is ready at once, and a source that is still being read answers a new sync with a refusal.
                    if (kind != "snippet" && !busy) TextLink("Read it again", { run { actions.sync(kind, id) } }, tag = "source-sync-$id")
                    TextLink("Delete", { onDelete(kind to s) }, tag = "source-delete-$id")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DocsPanel(docs: DocsState, canWrite: Boolean, isFile: Boolean, actions: KnowledgeActions, onExclude: (JsonObject) -> Unit, run: (suspend () -> String?) -> Unit) {
    SettingsSection("Documents") {
        docs.error?.let { ErrorText(it); TextLink("Try again", { run { actions.moreDocs(); null } }, tag = "docs-retry") }
        if (docs.loading && docs.items.isEmpty()) Text("Loading", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("docs-loading"))
        if (docs.loaded && docs.items.isEmpty() && docs.error == null) Text("No documents yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("docs-empty"))
        for (d in docs.items) {
            val id = d.text("id")
            SettingsRow(PlainText.clean(d.text("title"), 80), subtitle = listOfNotNull(PlainText.clean(d.text("url"), 100).ifEmpty { null }, "${d.num("chars")} characters").joinToString(" · "), tag = "doc-$id")
            if (canWrite) TextLink(if (isFile) "Remove it" else "Leave it out", { onExclude(d) }, tag = "doc-exclude-$id")
        }
        if (docs.nextCursor != null && docs.error == null) SecondaryButton("Load more", { run { actions.moreDocs(); null } }, enabled = !docs.loading, tag = "docs-more")
    }
}
