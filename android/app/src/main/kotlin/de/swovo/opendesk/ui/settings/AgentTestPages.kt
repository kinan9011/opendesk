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
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.AgentSpecs
import de.swovo.opendesk.core.stores.settings.agent.RunsState
import de.swovo.opendesk.core.stores.settings.agent.TestChoices
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextArea
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The calls of the tests page: the engine's list calls, a run (of the ids given, or of every test), stopping a run, and opening or closing one run's results. */
class TestActions(
    val list: ListActions,
    val run: suspend (List<String>?) -> String?,
    val cancel: suspend (String) -> String?,
    val openRun: (String) -> Unit,
    val closeRun: () -> Unit,
)

private val kindWords = mapOf(
    "mentions" to "Mentions", "not_mentions" to "Doesn't mention", "handoff" to "Hands off to a person", "no_handoff" to "Doesn't hand off",
    "uses_tool" to "Uses a tool", "cites_knowledge" to "Cites knowledge", "uses_procedure" to "Reads a procedure",
)
private val kinds = kindWords.keys.toList()
/** How many tools are drawn as choices; the rest of a longer list are typed. */
private const val TOOL_CHIPS = 60
private val valueKinds = setOf("mentions", "not_mentions", "uses_tool", "uses_procedure")

private fun JsonObject.line(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

internal fun runStatusWords(status: String) = when (status) { "queued" -> "Waiting to start"; "running" -> "Running"; "done" -> "Done"; "failed" -> "Failed"; "cancelled" -> "Stopped"; else -> "Unknown" }
internal fun resultStatusWords(status: String) = when (status) { "passed" -> "Passed"; "failed" -> "Failed"; "error" -> "Couldn't be checked"; "running" -> "Running"; "pending" -> "Waiting"; else -> "Unknown" }

/** Whether a run is still going: nothing else can be started while it is. */
internal fun activeRun(runs: List<JsonObject>): JsonObject? = runs.firstOrNull { it.line("status") == "queued" || it.line("status") == "running" }

private fun runCounts(run: JsonObject): String {
    fun n(k: String) = (run[k] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull() ?: 0
    return "${n("passed")} passed · ${n("failed")} failed · ${n("errored")} couldn't be checked of ${n("total")}"
}

/**
 * The agent's saved tests and their runs. A run answers every test with the agent and has a model grade the answers, so it uses AI balance: it is asked for with a confirmation that says so, one at a
 * time, and what it cost is the server's figure. Answers and reasons are shown as plain text; nothing the server sent is rendered. Admins only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentTestsPage(
    tests: SpecListState, runs: RunsState, choices: TestChoices, canWrite: Boolean, actions: TestActions, formKey: Any, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var deleting by remember(formKey) { mutableStateOf<JsonObject?>(null) }
    var running by remember(formKey) { mutableStateOf<List<String>?>(null) }
    var asking by remember(formKey) { mutableStateOf(false) }
    EscapeCloses(tests.open != null) { actions.list.close() }
    EscapeCloses(runs.openId != null && tests.open == null) { actions.closeRun() }
    fun run(block: suspend () -> String?) { scope.launch { notice = block()?.takeIf { it != SettingsText.BUSY } } }
    val names = tests.items.associate { it.line("id") to PlainText.clean(it.line("name"), 80) }
    val active = activeRun(runs.runs)
    SettingsPageScaffold("Tests", modifier, onBack) {
        Text("Saved conversations that check the agent before and after you change its instructions, knowledge or tools.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
        (notice ?: tests.error ?: runs.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the tests and their results. Running and changing them is for admins.")
        if (canWrite) {
            SecondaryButton("New test", { actions.list.open(null) }, tag = "test-new")
            if (active != null) {
                Text("A run is in progress: ${runCounts(active)}.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("run-active"))
                TextLink("Stop the run", { run { actions.cancel(active.line("id")) } }, tag = "run-cancel")
            } else if (tests.items.isNotEmpty()) SecondaryButton("Run all tests", { running = null; asking = true }, tag = "run-all")
        }
        tests.open?.let { open ->
            key(formKey) {
                SpecForm(
                    AgentSpecs.testPage, open, canWrite, if (open.id == null) "New test" else "Edit test", "test-form", actions.list.save, actions.list.close,
                    extras = SpecFormExtras(custom = mapOf(
                        "messages" to { value, onChange, _, _ -> MessagesEditor(value, onChange, "test-form-messages") },
                        "expectations" to { value, onChange, _, _ -> ExpectationsEditor(value, onChange, choices, "test-form-exp") },
                    )),
                )
            }
        }
        if (tests.loaded && tests.items.isEmpty() && tests.open == null && tests.error == null) Text("No tests yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("tests-empty"))
        for (t in tests.items) {
            val id = t.line("id")
            val last = (t["last_result"] as? JsonObject)?.line("status")?.let { resultStatusWords(it) } ?: "Not run yet"
            SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(t.line("name"), 80), tag = "test-$id",
                    subtitle = listOf(last, "${(t["expectations"] as? JsonArray).orEmpty().size} check${if ((t["expectations"] as? JsonArray).orEmpty().size == 1) "" else "s"}").joinToString(" · "),
                )
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Edit", { actions.list.open(id) }, tag = "test-edit-$id")
                    if (active == null) TextLink("Run this test", { running = listOf(id); asking = true }, tag = "test-run-$id")
                    TextLink("Delete", { deleting = t }, tag = "test-delete-$id")
                }
            }
        }
        SettingsSection("Runs") {
            if (runs.loaded && runs.runs.isEmpty() && runs.error == null) Text("No runs yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("runs-empty"))
            for (r in runs.runs) {
                val id = r.line("id")
                SettingsRow(
                    runStatusWords(r.line("status")), tag = "run-$id",
                    subtitle = listOfNotNull(runCounts(r), usdLine((r["usd"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()), r.line("error").takeIf { it.isNotEmpty() }?.let { PlainText.clean(it, 160) }).joinToString(" · "),
                )
                TextLink(if (runs.openId == id) "Hide results" else "Results", { if (runs.openId == id) actions.closeRun() else actions.openRun(id) }, tag = "run-open-$id")
            }
        }
        if (runs.openId != null) RunDetail(runs, names)
    }
    if (asking) {
        val ids = running
        val count = ids?.size ?: tests.items.size
        Dialog(onDismissRequest = { asking = false }) {
            ConfirmPlanContent(
                ConfirmPlan(
                    if (count == 1) "Run this test?" else "Run $count tests?",
                    listOf("The agent answers each test and a model grades the answers", "Both use AI balance, and what the run cost is shown on it when it finishes", "Only one run can go at a time"), "Run",
                ),
                { asking = false; run { actions.run(ids) } }, { asking = false },
            )
        }
    }
    deleting?.let { t ->
        Dialog(onDismissRequest = { deleting = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Delete this test?", listOf("“${PlainText.clean(t.line("name"), 40)}”", "Its results go with it"), "Delete"),
                { deleting = null; run { actions.list.delete(t.line("id")) } }, { deleting = null },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunDetail(runs: RunsState, names: Map<String, String>) {
    SettingsSection("Results") {
        runs.detailError?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.dangerFg, modifier = Modifier.testTag("run-detail-error")) }
        if (runs.detail == null && runs.detailError == null) Text("Loading", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("run-detail-loading"))
        val detail = runs.detail ?: return@SettingsSection
        detail.line("error").takeIf { it.isNotEmpty() }?.let { Text(PlainText.clean(it, 200), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("run-error")) }
        val results = (detail["results"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(200)
        if (results.isEmpty() && detail.line("status") != "queued") Text("No test has answered yet.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("run-no-results"))
        for ((i, r) in results.withIndex()) {
            val status = r.line("status")
            val newly = r.line("previous_status") == "passed" && (status == "failed" || status == "error")
            SettingsRow(names[r.line("test_id")] ?: "A test that was deleted", tag = "result-$i", subtitle = listOfNotNull(resultStatusWords(status), if (newly) "Newly failing" else null, usdLine((r["usd"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull())).joinToString(" · "))
            r.line("error").takeIf { it.isNotEmpty() }?.let { Text(PlainText.clean(it, 200), style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("result-error-$i")) }
            AgentText.answerText(r.line("answer_html"), 600).ifEmpty { null }?.let { Text("Answer: $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("result-answer-$i")) }
            for ((j, c) in (r["checks"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(10).withIndex()) {
                val ok = (c["passed"] as? JsonPrimitive)?.content == "true"
                Text("${if (ok) "Yes" else "No"}: ${kindWords[c.line("kind")] ?: "Check"} ${PlainText.clean(c.line("value"), 100)}".trim() + " · " + PlainText.block(c.line("reason"), 200), style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("result-check-$i-$j"))
            }
            val tools = (r["tools"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            if (tools.isNotEmpty()) Text("Tools it ran: " + tools.take(10).joinToString(", ") { PlainText.clean(it, 40) }, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("result-tools-$i"))
            val sources = (r["sources"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(10)
            if (sources.isNotEmpty()) Text("Used: " + sources.joinToString("; ") { PlainText.clean(it.line("title"), 60) }, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("result-sources-$i"))
            (r["action"] as? JsonObject)?.let { a -> Text("It asked to: ${PlainText.clean(a.line("title"), 80)}. Nothing was run.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("result-action-$i")) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MessagesEditor(value: FieldValue, onChange: (FieldValue) -> Unit, tag: String) {
    val rows = (value as FieldValue.Records).items
    Text("Conversation", style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
    Text("The last message is the visitor's; the agent answers it.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
    fun set(list: List<JsonObject>) = onChange(FieldValue.Records(list))
    for ((i, row) in rows.withIndex()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((id, name) in listOf("visitor" to "Visitor", "agent" to "Agent")) Chip(name, row.line("role") == id, { set(rows.mapIndexed { k, r -> if (k == i) buildJsonObject { put("role", id); put("text", r.line("text")) } else r }) }, tag = "$tag-$i-role-$id")
        }
        OdTextArea("Message ${i + 1}", row.line("text"), { t -> set(rows.mapIndexed { k, r -> if (k == i) buildJsonObject { put("role", r.line("role")); put("text", t.take(4000)) } else r }) }, tag = "$tag-$i-text", minLines = 2, maxLines = 6)
        if (rows.size > 1) TextLink("Remove message ${i + 1}", { set(rows.filterIndexed { k, _ -> k != i }) }, tag = "$tag-$i-remove")
    }
    // A control that cannot act is not drawn: at most six messages.
    if (rows.size < 6) TextLink("Add a message", { set(rows + buildJsonObject { put("role", if (rows.lastOrNull()?.line("role") == "visitor") "agent" else "visitor"); put("text", "") }) }, tag = "$tag-add")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpectationsEditor(value: FieldValue, onChange: (FieldValue) -> Unit, choices: TestChoices, tag: String) {
    val rows = (value as FieldValue.Records).items
    Text("What the answer must do", style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
    fun set(list: List<JsonObject>) = onChange(FieldValue.Records(list))
    fun row(kind: String, v: String) = buildJsonObject { put("kind", kind); put("value", v) }
    for ((i, r) in rows.withIndex()) {
        val kind = r.line("kind")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (k in kinds) Chip(kindWords.getValue(k), kind == k, { set(rows.mapIndexed { n, x -> if (n == i) row(k, if (k in valueKinds && kind in valueKinds) x.line("value") else "") else x }) }, tag = "$tag-$i-kind-$k")
        }
        if (kind in valueKinds) {
            val current = r.line("value")
            val set1 = { v: String -> set(rows.mapIndexed { n, x -> if (n == i) row(kind, v) else x }) }
            when {
                kind == "uses_tool" && choices.tools.isNotEmpty() -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((n, t) in choices.tools.take(TOOL_CHIPS).withIndex()) Chip(PlainText.clean(t, 40), current == t, { set1(t) }, tag = "$tag-$i-tool-$n")
                    }
                    // More tools than are drawn: the rest are typed, so no tool is out of reach.
                    if (choices.tools.size > TOOL_CHIPS) {
                        Text("There are more tools than are listed here. Type the name of one as server__tool.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("$tag-$i-tools-more"))
                        OdTextField("Tool", current, { set1(it.take(1000)) }, FieldKind.Name, tag = "$tag-$i-value")
                    }
                }
                kind == "uses_procedure" && choices.procedures.isNotEmpty() -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((id, name) in choices.procedures.take(60)) Chip(PlainText.clean(name, 30), current == id, { set1(id) }, tag = "$tag-$i-procedure-$id")
                }
                else -> {
                    if (kind == "uses_tool" && choices.toolsError != null) Text("The list of tools couldn't be loaded: type the tool as server__tool.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("$tag-$i-tools-error"))
                    if (kind == "uses_procedure" && choices.proceduresError != null) Text("The list of procedures couldn't be loaded: type the procedure's id.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("$tag-$i-procedures-error"))
                    OdTextField(if (kind == "mentions" || kind == "not_mentions") "What it should or shouldn't say" else "Value", current, { set1(it.take(1000)) }, FieldKind.Name, tag = "$tag-$i-value")
                }
            }
        }
        TextLink("Remove check ${i + 1}", { set(rows.filterIndexed { n, _ -> n != i }) }, tag = "$tag-$i-remove")
    }
    if (rows.size < 10) TextLink("Add a check", { set(rows + row("mentions", "")) }, tag = "$tag-add")
}
