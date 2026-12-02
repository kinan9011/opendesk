package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.agent.OverviewRules
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.OverviewReport
import de.swovo.opendesk.core.stores.settings.agent.OverviewSetup
import de.swovo.opendesk.core.stores.settings.agent.OverviewState
import de.swovo.opendesk.core.stores.settings.agent.ReviewItem
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.OdTextArea
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Busy
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/**
 * What the overview does. [openPage] opens another settings page by its menu id (it is offered only where the id is in [OverviewActions.menu]); [openTicket] and [openKnowledge] are the app's own links,
 * never an address from an answer. Both writes return the line to show, or null when they worked.
 */
class OverviewActions(
    val setRange: (OverviewRules.Range) -> Unit, val retryReport: () -> Unit, val retrySetup: () -> Unit, val retryReview: () -> Unit,
    val dismiss: suspend (String) -> String?, val improve: suspend (messageId: String?, question: String, answer: String, saveTest: Boolean) -> String?,
    val menu: Set<String>, val openPage: (String) -> Unit, val openTicket: (String) -> Unit, val openKnowledge: () -> Unit,
)

private fun money(v: Double) = "$" + String.format(java.util.Locale.US, "%.2f", v)

/** How the widget agent did over a range, the setup checklist and the replies that need a look. For admins; every figure is the server's and every text is plain. Nothing typed here survives the screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentOverviewPage(state: OverviewState, canWrite: Boolean, actions: OverviewActions, formKey: Any, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var improving by remember(formKey) { mutableStateOf<String?>(null) }
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    EscapeCloses(improving != null) { improving = null }
    SettingsPageScaffold("Overview", modifier, onBack) {
        Text("How the agent did in the chat widget: what it resolved, when it handed off, and what it couldn't answer.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
        notice?.let { ErrorText(it) }
        SetupPanel(state, actions)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (r in OverviewRules.Range.entries) Chip(r.label, state.range == r, { actions.setRange(r) }, tag = "overview-range-${r.days}")
        }
        ReportSection(state, actions)
        ReviewSection(state, canWrite, actions, improving, { improving = it }, { line -> notice = line?.takeIf { it != SettingsText.BUSY } }, scope)
    }
}

@Composable
private fun SetupPanel(state: OverviewState, actions: OverviewActions) {
    state.setupError?.let { ErrorText(it); TextLink("Try again", actions.retrySetup, tag = "overview-setup-retry"); return }
    val setup: OverviewSetup = state.setup ?: return
    if (setup.complete || setup.steps.isEmpty()) return
    SettingsSection("Get your agent ready", footer = "${setup.done} of ${setup.total} done") {
        for (step in setup.steps) {
            val copy = OverviewRules.step(step.id)
            SettingsRow(
                (if (step.done) "Done: " else "Not done yet: ") + (copy?.title ?: PlainText.clean(step.title, 80).ifEmpty { "Another step" }) + if (step.optional) " (optional)" else "",
                subtitle = if (step.done) null else copy?.why, tag = "overview-step-${step.id}",
            )
            val page = copy?.page
            if (!step.done && copy != null && page != null && page.id in actions.menu) TextLink(copy.action, { actions.openPage(page.id) }, tag = "overview-step-action-${step.id}")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReportSection(state: OverviewState, actions: OverviewActions) {
    val colors = OpendeskTheme.colors
    if (state.reportError != null) { ErrorText(state.reportError); TextLink("Try again", actions.retryReport, tag = "overview-report-retry"); return }
    val report: OverviewReport = state.report ?: run { Busy(Modifier.testTag("overview-report-loading")); return }
    if (report.empty) {
        EmptyState("No agent conversations in this range", "When the agent answers chat widget visitors, its conversations, handoffs and ratings show up here.", action = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (SettingsPage.Playground.id in actions.menu) ActionChip("Open the playground", { actions.openPage(SettingsPage.Playground.id) }, tag = "overview-playground")
                if (SettingsPage.Behaviour.id in actions.menu) ActionChip("Set up behaviour", { actions.openPage(SettingsPage.Behaviour.id) }, tag = "overview-behaviour")
            }
        })
        return
    }
    val rated = report.up + report.down
    SettingsSection("Results") {
        SettingsRow("Conversations", trailing = report.conversations.toString(), subtitle = "${report.replies} ${if (report.replies == 1) "reply" else "replies"}", tag = "overview-conversations")
        SettingsRow("Resolved", trailing = OverviewRules.percent(report.resolved, report.conversations), subtitle = "${report.resolved} without a person", tag = "overview-resolved")
        SettingsRow("Handoffs", trailing = report.handoffs.toString(), subtitle = "${OverviewRules.percent(report.handoffs, report.conversations)} of conversations", tag = "overview-handoffs")
        SettingsRow("Rated helpful", trailing = OverviewRules.percent(report.up, rated), subtitle = "${report.up} helpful, ${report.down} not helpful", tag = "overview-rated")
        SettingsRow("Spent", trailing = money(report.usd), subtitle = "AI usage of the agent's replies", tag = "overview-spent")
    }
    SettingsSection("By day", footer = "Conversations the agent took part in, and how they ended.") {
        // One row per day, read as words ("4 conversations, 2 resolved, 1 handoff") so a screen reader gives each figure its meaning.
        for (d in report.byDay.asReversed()) SettingsRow(d.date, subtitle = "${OverviewRules.plural(d.conversations, "conversation", "conversations")}, ${d.resolved} resolved, ${OverviewRules.plural(d.handoffs, "handoff", "handoffs")}", tag = "overview-day-${d.date}")
        if (report.byDay.isEmpty()) Text("No days in this range.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
    }
    SettingsSection("Tools", footer = "Calls the agent made to your connected tools.") {
        if (report.tools.isEmpty()) Text("No tool calls. Connect a tool server so the agent can look up orders, accounts and more.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
        for ((i, t) in report.tools.withIndex()) SettingsRow(OverviewRules.toolName(t.tool), trailing = "${OverviewRules.plural(t.calls, "call", "calls")} · ${OverviewRules.plural(t.errors, "error", "errors")}", subtitle = OverviewRules.failedShare(t.calls, t.errors), tag = "overview-tool-$i")
        if (SettingsPage.Tools.id in actions.menu) TextLink("Manage tools", { actions.openPage(SettingsPage.Tools.id) }, tag = "overview-tools")
    }
    SettingsSection("Knowledge gaps", footer = "Questions the agent couldn't answer from your knowledge.") {
        if (report.gaps.isEmpty()) Text("No gaps in this range.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
        for ((i, g) in report.gaps.withIndex()) SettingsRow(g.question, subtitle = if (g.count == 1) "Asked once" else "Asked ${g.count} times", tag = "overview-gap-$i")
        if (report.gaps.isNotEmpty()) TextLink("Open the knowledge base", actions.openKnowledge, tag = "overview-kb")
    }
}

@Composable
private fun ReviewSection(state: OverviewState, canWrite: Boolean, actions: OverviewActions, improving: String?, setImproving: (String?) -> Unit, say: (String?) -> Unit, scope: kotlinx.coroutines.CoroutineScope) {
    val colors = OpendeskTheme.colors
    SettingsSection("Needs review", footer = "Answers visitors rated not helpful, and conversations the agent handed off, in the last 30 days.") {
        when {
            state.reviewError != null -> { ErrorText(state.reviewError); TextLink("Try again", actions.retryReview, tag = "overview-review-retry") }
            !state.reviewLoaded -> Busy(Modifier.testTag("overview-review-loading"))
            state.review.isEmpty() -> Text("Nothing to review.", style = MaterialTheme.typography.bodyMedium, color = colors.fg3, modifier = Modifier.testTag("overview-review-empty"))
            else -> for (item in state.review) ReviewRow(item, canWrite, item.id in state.busy, actions, improving == item.id, { setImproving(if (it) item.id else null) }, say, scope)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewRow(item: ReviewItem, canWrite: Boolean, busy: Boolean, actions: OverviewActions, improving: Boolean, setImproving: (Boolean) -> Unit, say: (String?) -> Unit, scope: kotlinx.coroutines.CoroutineScope) {
    val colors = OpendeskTheme.colors
    val id = item.id
    SettingsSection(null) {
        SettingsRow(
            (if (item.ratedDown) "Not helpful" else "Handed off") + " · #${item.number}" + if (item.contact.isNotEmpty()) " · ${item.contact}" else "",
            subtitle = item.question.ifEmpty { "No visitor message" }, tag = "review-$id",
        )
        if (item.answer.isNotEmpty()) Text("Agent: ${item.answer}", style = MaterialTheme.typography.bodySmall, color = colors.fg3, maxLines = 3)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextLink("Open the ticket", { actions.openTicket(item.ticketId) }, tag = "review-open-$id")
            if (canWrite) {
                TextLink("Improve answer", { setImproving(true) }, tag = "review-improve-$id")
                TextLink("Dismiss", { if (!busy) scope.launch { say(actions.dismiss(id)) } }, tag = "review-dismiss-$id")
            }
        }
        if (improving && canWrite) ImproveForm(item, busy, actions, { setImproving(false) }, say, scope)
    }
}

/** The better answer: the visitor's question (editable) and the answer to give, saved as a snippet the agent uses at once. Both texts are this form's memory only. */
@Composable
private fun ImproveForm(item: ReviewItem, busy: Boolean, actions: OverviewActions, close: () -> Unit, say: (String?) -> Unit, scope: kotlinx.coroutines.CoroutineScope) {
    var question by remember(item.id) { mutableStateOf(item.question) }
    var answer by remember(item.id) { mutableStateOf("") }
    var saveTest by remember(item.id) { mutableStateOf(false) }
    var line by remember(item.id) { mutableStateOf<String?>(null) }
    val problem = OverviewRules.improveProblem(question, answer)
    OdTextArea("Question", question, { question = it }, tag = "improve-question-${item.id}", minLines = 2)
    OdTextArea("Better answer", answer, { answer = it }, tag = "improve-answer-${item.id}", minLines = 3)
    ToggleRow("Also save it as a test", saveTest, { saveTest = it }, tag = "improve-test-${item.id}", subtitle = "A test that checks the agent now mentions this answer.")
    Text("The agent answers from it right away. It is saved as a snippet in Knowledge.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
    line?.let { ErrorText(it) }
    problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("improve-why-${item.id}")) }
    PrimaryButton("Save the answer", {
        scope.launch {
            val result = actions.improve(item.id, question, answer, saveTest)
            if (result == null) { say(null); close() } else if (result != SettingsText.BUSY) line = result
        }
    }, enabled = problem == null, busy = busy, tag = "improve-save-${item.id}")
    SecondaryButton("Cancel", close, tag = "improve-cancel-${item.id}")
}
