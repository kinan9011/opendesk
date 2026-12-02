package de.swovo.opendesk.ui.assistant

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.ai.AiNotice
import de.swovo.opendesk.core.model.ApprovalPreview
import de.swovo.opendesk.core.model.AssistantRef
import de.swovo.opendesk.core.model.AssistantSession
import de.swovo.opendesk.core.model.AssistantStep
import de.swovo.opendesk.core.model.AssistantTip
import de.swovo.opendesk.core.stores.AssistantBlock
import de.swovo.opendesk.core.stores.AssistantState
import de.swovo.opendesk.core.stores.AssistantTurn
import de.swovo.opendesk.core.stores.PendingApproval
import de.swovo.opendesk.core.stores.RunOutcome
import de.swovo.opendesk.core.support.MdBlock
import de.swovo.opendesk.core.support.MdSpan
import de.swovo.opendesk.core.support.RefTarget
import de.swovo.opendesk.core.support.SafeMarkdown
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius
import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.core.support.LinkLabel
import de.swovo.opendesk.ui.ticket.email.LinkPolicy

/** Ollie's mark: the violet blob. The one place the AI is drawn; bots of a workspace have their own looks in settings. */
@Composable
fun OllieMark(size: androidx.compose.ui.unit.Dp = 22.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(OpendeskTheme.colors.violet.copy(alpha = 0.85f)))
}

/**
 * Text the model wrote, as safe markdown: styled spans of plain text, never HTML. A link is only text until it is tapped, and then
 * the link policy decides (https, mailto and tel only); a refused link does nothing.
 */
@Composable
fun MarkdownText(text: String, onLink: (LinkAction) -> Unit, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val blocks = remember(text) { SafeMarkdown.parse(text) }
    // A link whose text reads as another site asks first, with the real host (the in-app confirm, never a native one).
    var ask by remember { mutableStateOf<Pair<LinkAction, String>?>(null) }
    val tapped: (String, LinkAction) -> Unit = { label, action -> LinkLabel.tap(label, action, { a, h -> ask = a to h }, onLink) }
    ask?.let { (action, host) ->
        de.swovo.opendesk.ui.components.ConfirmDialog(stringResource(R.string.link_confirm_title), stringResource(R.string.link_confirm_body, host), stringResource(R.string.link_confirm_open, host), { ask = null; onLink(action) }, { ask = null })
    }
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        for (b in blocks) when (b) {
            is MdBlock.Paragraph -> Text(annotated(b.spans, tapped, c.info), style = MaterialTheme.typography.bodyMedium)
            is MdBlock.Heading -> Text(annotated(b.spans, tapped, c.info), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            is MdBlock.Quote -> Text(annotated(b.spans, tapped, c.info), style = MaterialTheme.typography.bodyMedium, color = c.fg3, modifier = Modifier.padding(start = 8.dp))
            is MdBlock.Code -> Text(b.text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.fillMaxWidth().background(c.sunken, RoundedCornerShape(Radius.Small)).padding(8.dp))
            is MdBlock.Bullets -> b.items.forEach { Text(buildAnnotatedString { append("• "); append(annotated(it, tapped, c.info)) }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp)) }
            is MdBlock.Numbered -> b.items.forEachIndexed { i, s -> Text(buildAnnotatedString { append("${i + 1}. "); append(annotated(s, tapped, c.info)) }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp)) }
        }
    }
}

private fun annotated(spans: List<MdSpan>, onLink: (String, LinkAction) -> Unit, linkColor: androidx.compose.ui.graphics.Color): AnnotatedString = buildAnnotatedString {
    for (s in spans) when (s) {
        is MdSpan.Text -> withStyle(SpanStyle(fontWeight = if (s.bold) FontWeight.SemiBold else null, fontStyle = if (s.italic) FontStyle.Italic else null, fontFamily = if (s.code) FontFamily.Monospace else null)) { append(s.text) }
        // The target is judged when it is tapped, and only then; a link the policy refuses has nothing to do.
        is MdSpan.Link -> withLink(LinkAnnotation.Clickable("link", TextLinkStyles(SpanStyle(color = linkColor))) { onLink(s.label.ifEmpty { s.target }, LinkPolicy.decide(s.target)) }) { append(s.label.ifEmpty { s.target }) }
    }
}

@Composable
fun RefChips(refs: List<AssistantRef>, onTarget: (RefTarget) -> Unit) {
    if (refs.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(6.dp)) {
        refs.take(6).forEach { r ->
            val target = RefTarget.of(r)
            // The label is only shown; what a tap does comes from the validated id.
            ActionChip((r.number?.let { "#$it " } ?: "") + r.label.take(40), { onTarget(target) }, tag = "ollie-ref-${r.kind}-${r.id}")
        }
    }
}

@Composable
private fun StepRow(step: AssistantStep, onTarget: (RefTarget) -> Unit) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxWidth().background(c.sunken, RoundedCornerShape(Radius.Small)).padding(8.dp).testTag("ollie-step-${step.id}"), Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(step.label?.takeIf { it.isNotBlank() } ?: step.tool.orEmpty(), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            Pill(step.status.replace('_', ' '), when (step.status) { "done", "approved" -> Tone.Ok; "error", "denied", "expired" -> Tone.Danger; "awaiting_approval" -> Tone.Warn; else -> Tone.Neutral })
        }
        step.peer?.let { Text(stringResource(R.string.ollie_asked_teammate, it.user.name), style = MaterialTheme.typography.labelSmall, color = c.fg3) }
        step.summary?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.fg3) }
        if (step.auto == true) Text(stringResource(R.string.ollie_ran_without_asking), style = MaterialTheme.typography.labelSmall, color = c.fg3)
        step.refs?.let { RefChips(it, onTarget) }
    }
}

/** A past decision, kept where the proposal was. */
@Composable
private fun DecidedRow(approved: Boolean, title: String) {
    Row(Modifier.fillMaxWidth().testTag("ollie-decided"), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Pill(stringResource(if (approved) R.string.ollie_approved else R.string.ollie_declined), if (approved) Tone.Ok else Tone.Neutral)
        Text(title, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
    }
}

/** What the proposal says, all of it. The text comes from the model's tool and is shown as text; nothing is collapsed away. */
@Composable
fun ApprovalPreviewContent(p: ApprovalPreview, onLink: (LinkAction) -> Unit) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        Text(p.title, style = MaterialTheme.typography.titleSmall)
        p.summary?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        p.system?.takeIf { it.isNotBlank() }?.let { Pill(stringResource(R.string.ollie_runs_in, it), Tone.Info) }
        p.changes.orEmpty().forEach { ch -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(ch.field, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(0.3f))
            Text((ch.from?.let { "$it → " } ?: "") + (ch.to ?: ""), style = MaterialTheme.typography.bodySmall, color = c.fg2, modifier = Modifier.weight(0.7f))
        } }
        p.body?.takeIf { it.isNotBlank() }?.let { MarkdownText(it, onLink, Modifier.fillMaxWidth().background(c.sunken, RoundedCornerShape(Radius.Small)).padding(8.dp)) }
        p.targets?.takeIf { it.isNotEmpty() }?.let { t ->
            Text(stringResource(R.string.ollie_targets) + (p.total?.let { " · " + stringResource(R.string.ollie_total, it) } ?: ""), style = MaterialTheme.typography.labelMedium, color = c.fg3)
            t.forEach { Text((it.number?.let { n -> "#$n " } ?: "") + it.label, style = MaterialTheme.typography.bodySmall) }
        }
        p.arguments?.takeIf { it.isNotBlank() }?.let {
            Text(stringResource(R.string.ollie_arguments), style = MaterialTheme.typography.labelMedium, color = c.fg3)
            // Long arguments scroll inside their own box, so the two buttons below stay in reach; nothing is cut off.
            Box(Modifier.fillMaxWidth().heightIn(max = 180.dp).background(c.sunken, RoundedCornerShape(Radius.Small)).verticalScroll(rememberScrollState()).padding(8.dp).testTag("ollie-arguments")) {
                Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
        if (p.clipped == true) Text(stringResource(R.string.ollie_clipped), style = MaterialTheme.typography.labelSmall, color = c.fg3, modifier = Modifier.testTag("ollie-clipped"))
        p.omitted?.takeIf { it > 0 }?.let { Text(stringResource(R.string.ollie_omitted, it), style = MaterialTheme.typography.labelSmall, color = c.fg3, modifier = Modifier.testTag("ollie-omitted")) }
    }
}

/**
 * The approval card: exactly what will happen, and two buttons. Nothing runs until [onApprove] is tapped; the card is the only caller
 * of the two callbacks. Past its expiry the buttons are gone and the card says so.
 */
@Composable
fun ApprovalCard(pending: PendingApproval, nowMs: Long, busy: Boolean, onApprove: (String) -> Unit, onDecline: (String) -> Unit, onLink: (LinkAction) -> Unit) {
    val c = OpendeskTheme.colors
    // The clock runs in the card alone, and only while its expiry is near, so nothing else redraws every second.
    var now by remember { mutableLongStateOf(nowMs) }
    LaunchedEffect(pending.expiresAtMs) {
        val at = pending.expiresAtMs ?: return@LaunchedEffect
        while (at - now in 1..20 * 60_000L) { kotlinx.coroutines.delay(1000); now = System.currentTimeMillis() }
    }
    val expired = pending.expired(now)
    Column(
        Modifier.fillMaxWidth().padding(12.dp).background(c.raised, RoundedCornerShape(Radius.Panel)).padding(14.dp).testTag("ollie-approval"),
        Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OllieMark(18.dp)
            Text(stringResource(R.string.ollie_approve_title), style = MaterialTheme.typography.labelLarge, color = c.violet)
        }
        if (pending.approval.preview.external == true) Text(stringResource(R.string.ollie_external), style = MaterialTheme.typography.labelMedium, color = c.warnText, modifier = Modifier.fillMaxWidth().background(c.warn.copy(alpha = 0.1f), RoundedCornerShape(Radius.Small)).padding(8.dp).testTag("ollie-external"))
        Column(Modifier.fillMaxWidth().then(Modifier), Arrangement.spacedBy(6.dp)) { ApprovalPreviewContent(pending.approval.preview, onLink) }
        if (expired) Text(stringResource(R.string.ollie_expired), style = MaterialTheme.typography.labelMedium, color = c.dangerFg, modifier = Modifier.testTag("ollie-expired"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(stringResource(R.string.ollie_decline), { onDecline(pending.approval.actionId) }, Modifier.weight(1f), enabled = !busy, tag = "ollie-decline")
            if (!expired) PrimaryButton(stringResource(R.string.ollie_approve), { onApprove(pending.approval.actionId) }, Modifier.weight(1f), enabled = !busy, busy = busy, tag = "ollie-approve")
        }
    }
}

class AssistantCallbacks(
    val onSend: (String) -> Unit, val onStop: () -> Unit, val onNewChat: () -> Unit, val onRetry: () -> Unit,
    val onApprove: (String) -> Unit, val onDecline: (String) -> Unit, val onTarget: (RefTarget) -> Unit, val onLink: (LinkAction) -> Unit,
    val onHistory: () -> Unit, val onClose: (() -> Unit)?, val onTip: (AssistantTip) -> Unit = {}, val onDraft: (String) -> Unit = {},
)

/** The conversation, with the composer pinned under it (the next step is never at the end of a scroll). */
@Composable
fun AssistantPanelContent(state: AssistantState, tips: List<AssistantTip>, nowMs: Long, cb: AssistantCallbacks, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    // The typed words are kept by the store (one per account and workspace); this copy follows what is typed and is emptied when a send is accepted.
    var text by remember { mutableStateOf(state.draft) }
    LaunchedEffect(state.draft) { if (state.draft.isEmpty() && text.isNotEmpty()) text = "" }
    val list = rememberLazyListState()
    LaunchedEffect(state.turns.size, state.turns.lastOrNull()?.blocks?.size, state.approval) { if (state.turns.isNotEmpty()) list.animateScrollToItem(state.turns.size) }
    Column(modifier.fillMaxSize().background(c.surface).testTag("ollie-panel")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            OllieMark()
            Text(state.title ?: stringResource(R.string.ollie_title), style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.weight(1f))
            ActionChip(stringResource(R.string.ollie_history), cb.onHistory, tag = "ollie-history")
            ActionChip(stringResource(R.string.ollie_new_chat), cb.onNewChat, tag = "ollie-new")
            cb.onClose?.let { ActionChip(stringResource(R.string.ollie_close), it, tag = "ollie-close") }
        }
        HorizontalDivider(color = c.line)
        Box(Modifier.weight(1f)) {
            if (state.isEmpty) Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ollie_greeting), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.ollie_greeting_body), style = MaterialTheme.typography.bodyMedium, color = c.fg3)
                tips.forEach { t -> ActionChip(t.text, { cb.onTip(t) }, tag = "ollie-tip-${t.key}") }
            } else LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
                items(state.turns, key = { it.id }) { turn -> Turn(turn, cb) }
                item { state.approval?.let { ApprovalCard(it, nowMs, state.deciding || state.running, cb.onApprove, cb.onDecline, cb.onLink) } }
            }
        }
        state.notice?.let { Text(it.message, style = MaterialTheme.typography.labelMedium, color = c.dangerFg, modifier = Modifier.padding(horizontal = 12.dp).testTag("ollie-notice")) }
        state.loadError?.let { Text(it.message, style = MaterialTheme.typography.labelMedium, color = c.dangerFg, modifier = Modifier.padding(horizontal = 12.dp).testTag("ollie-load-error")) }
        Row(Modifier.fillMaxWidth().background(c.raised).padding(8.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
            OutlinedTextField(text, { text = it; cb.onDraft(it) }, placeholder = { Text(stringResource(R.string.ollie_hint)) }, minLines = 1, maxLines = 5, modifier = Modifier.weight(1f).testTag("ollie-input"))
            if (state.running && state.approval == null) SecondaryButton(stringResource(R.string.ollie_stop), cb.onStop, tag = "ollie-stop")
            else PrimaryButton(stringResource(R.string.ollie_send), { cb.onSend(text) }, enabled = text.isNotBlank() && !state.loading && !state.running, tag = "ollie-send")
        }
    }
}

@Composable
private fun Turn(turn: AssistantTurn, cb: AssistantCallbacks) {
    val c = OpendeskTheme.colors
    if (turn.user) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Text(turn.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.background(c.sunken, RoundedCornerShape(Radius.Control)).padding(10.dp).testTag("ollie-user-turn"))
        }
    } else Column(Modifier.fillMaxWidth().testTag("ollie-turn"), Arrangement.spacedBy(6.dp)) {
        for (b in turn.blocks) when (b) {
            is AssistantBlock.Text -> MarkdownText(b.text, cb.onLink)
            is AssistantBlock.Step -> StepRow(b.step, cb.onTarget)
            is AssistantBlock.Decided -> DecidedRow(b.decision.approved, b.decision.approval.preview.title)
        }
        turn.error?.let { e ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(e.message, style = MaterialTheme.typography.bodySmall, color = c.dangerFg, modifier = Modifier.weight(1f).testTag("ollie-error"))
                // Never for a turn that holds a decision: sending its question again would ask for the action twice.
                if (turn.retryable) ActionChip(stringResource(R.string.ollie_retry), cb.onRetry, tag = "ollie-retry")
            }
        }
    }
}

/** Past conversations: open, rename, delete. */
@Composable
fun AssistantHistoryContent(sessions: List<AssistantSession>, error: AiNotice?, onOpen: (AssistantSession) -> Unit, onRename: (AssistantSession) -> Unit, onDelete: (AssistantSession) -> Unit, onClose: () -> Unit) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxSize().background(c.surface).testTag("ollie-history-list")) {
        Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(stringResource(R.string.ollie_history), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            ActionChip(stringResource(R.string.ollie_close), onClose, tag = "ollie-history-close")
        }
        error?.let { Text(it.message, color = c.dangerFg, modifier = Modifier.padding(12.dp)) }
        if (sessions.isEmpty() && error == null) Text(stringResource(R.string.ollie_history_empty), color = c.fg3, modifier = Modifier.padding(12.dp))
        LazyColumn { items(sessions, key = { it.id }) { s ->
            Row(Modifier.fillMaxWidth().tap { onOpen(s) }.padding(horizontal = 12.dp, vertical = 10.dp).testTag("ollie-session-${s.id}"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(s.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.ollie_new_chat), maxLines = 1, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.ollie_history_rename), style = MaterialTheme.typography.labelMedium, modifier = Modifier.tap { onRename(s) }.padding(4.dp))
                Text(stringResource(R.string.ollie_history_delete), style = MaterialTheme.typography.labelMedium, modifier = Modifier.tap { onDelete(s) }.padding(4.dp).testTag("ollie-session-delete-${s.id}"))
            }
            HorizontalDivider(color = c.line)
        } }
    }
}
