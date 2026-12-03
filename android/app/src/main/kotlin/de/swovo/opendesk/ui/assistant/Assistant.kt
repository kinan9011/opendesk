package de.swovo.opendesk.ui.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import de.swovo.opendesk.core.support.LinkLabel
import de.swovo.opendesk.core.support.MdBlock
import de.swovo.opendesk.core.support.MdSpan
import de.swovo.opendesk.core.support.RefTarget
import de.swovo.opendesk.core.support.SafeMarkdown
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.GlassCircleButton
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.InkButton
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.TonePill
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.glass
import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.ui.ticket.email.LinkPolicy

/** Ollie's mark: the violet blob. The one place the AI is drawn; bots of a workspace have their own looks in settings. */
@Composable
fun OllieMark(size: androidx.compose.ui.unit.Dp = 22.dp, modifier: Modifier = Modifier) =
    de.swovo.opendesk.ui.components.OllieMark(size, modifier)

/**
 * Text the model wrote, as safe markdown: styled spans of plain text, never HTML (`MarkdownText.swift`'s look: blocks 0.62 of the size
 * apart, a quote with a 2.5 bar, inline code on the active wash, a code block sunken with a hairline). A link is only text until it is
 * tapped, and then the link policy decides (https, mailto and tel only); a refused link does nothing.
 */
@Composable
fun MarkdownText(text: String, onLink: (LinkAction) -> Unit, modifier: Modifier = Modifier, size: Float = 15.5f) {
    val c = OpendeskTheme.colors
    val blocks = remember(text) { SafeMarkdown.parse(text) }
    // A link whose text reads as another site asks first, with the real host (the in-app confirm, never a native one).
    var ask by remember { mutableStateOf<Pair<LinkAction, String>?>(null) }
    val tapped: (String, LinkAction) -> Unit = { label, action -> LinkLabel.tap(label, action, { a, h -> ask = a to h }, onLink) }
    ask?.let { (action, host) ->
        de.swovo.opendesk.ui.components.ConfirmDialog(stringResource(R.string.link_confirm_title), stringResource(R.string.link_confirm_body, host), stringResource(R.string.link_confirm_open, host), { ask = null; onLink(action) }, { ask = null })
    }
    val body = OdType.text(size).copy(color = c.fg, lineHeight = (size * 1.42f).sp)
    val mono = OdType.mono(size * 0.8f).copy(color = c.fg)
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy((size * 0.62f).dp)) {
        for (b in blocks) when (b) {
            is MdBlock.Paragraph -> Text(annotated(b.spans, tapped, size), style = body)
            is MdBlock.Heading -> Text(annotated(b.spans, tapped, size + 1.5f, FontWeight.SemiBold), style = OdType.text(size + 1.5f, FontWeight.SemiBold, -0.01f).copy(color = c.fg, lineHeight = ((size + 1.5f) * 1.3f).sp), modifier = Modifier.padding(top = 4.dp))
            is MdBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                Box(Modifier.width(2.5.dp).fillMaxSize().clip(RoundedCornerShape(1.dp)).background(c.lineStrong))
                Text(annotated(b.spans, tapped, size), style = body.copy(color = c.fg2))
            }
            is MdBlock.Code -> Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(OdRadius.Control)).background(c.sunken).border(BorderStroke(1.dp, c.line), RoundedCornerShape(OdRadius.Control))) {
                Text(b.text, style = mono, modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 11.dp))
            }
            is MdBlock.Table -> MarkdownTable(b, tapped, size)
            is MdBlock.Bullets -> Column(Modifier.fillMaxWidth(), Arrangement.spacedBy((size * 0.32f).dp)) {
                b.items.forEach { item ->
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.padding(top = 9.dp).size(5.dp).clip(CircleShape).background(c.fg3))
                        Text(annotated(item, tapped, size), style = body)
                    }
                }
            }
            is MdBlock.Numbered -> Column(Modifier.fillMaxWidth(), Arrangement.spacedBy((size * 0.32f).dp)) {
                b.items.forEachIndexed { i, item ->
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        Text("${i + 1}.", style = OdType.mono(size * 0.86f, FontWeight.Medium), color = c.fg3, modifier = Modifier.width(22.dp).padding(top = 1.dp))
                        Text(annotated(item, tapped, size), style = body)
                    }
                }
            }
        }
    }
}

/** A table the model wrote (`MarkdownTable`): a header on the sunken wash, rows split by hairlines, a rounded border, and a sideways scroll when it is wider than the screen. */
@Composable
private fun MarkdownTable(table: MdBlock.Table, onLink: (String, LinkAction) -> Unit, size: Float) {
    val c = OpendeskTheme.colors
    val shape = RoundedCornerShape(OdRadius.Control)
    val columns = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
    val cell = size * 0.88f
    @Composable fun Cell(spans: List<MdSpan>, heading: Boolean) = Text(
        annotated(spans, onLink, cell, if (heading) FontWeight.Medium else null),
        style = OdType.text(cell).copy(color = if (heading) c.fg2 else c.fg, lineHeight = (cell * 1.35f).sp), maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        modifier = Modifier.width(128.dp).padding(horizontal = 10.dp, vertical = 7.dp),
    )
    Box(Modifier.clip(shape).border(BorderStroke(1.dp, c.line), shape).testTag("md-table")) {
        Column(Modifier.horizontalScroll(rememberScrollState()).width(IntrinsicSize.Max)) {
            Row(Modifier.background(c.sunken)) { for (i in 0 until columns) Cell(table.header.getOrElse(i) { emptyList() }, heading = true) }
            for (row in table.rows) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(c.lineSoft))
                Row { for (i in 0 until columns) Cell(row.getOrElse(i) { emptyList() }, heading = false) }
            }
        }
    }
}

@Composable
private fun annotated(spans: List<MdSpan>, onLink: (String, LinkAction) -> Unit, size: Float, weight: FontWeight? = null): AnnotatedString {
    val c = OpendeskTheme.colors
    val link = Hue.Blue.text
    return buildAnnotatedString {
        for (s in spans) when (s) {
            is MdSpan.Text -> withStyle(
                SpanStyle(
                    fontWeight = if (s.bold) FontWeight.SemiBold else weight, fontStyle = if (s.italic) FontStyle.Italic else null,
                    fontFamily = if (s.code) de.swovo.opendesk.ui.theme.GeistMonoFamily else null, fontSize = if (s.code) (size * 0.88f).sp else androidx.compose.ui.unit.TextUnit.Unspecified,
                    background = if (s.code) c.active else Color.Unspecified, color = if (s.bold || s.code) c.fg else Color.Unspecified,
                ),
            ) { append(s.text) }
            // The target is judged when it is tapped, and only then; a link the policy refuses has nothing to do.
            is MdSpan.Link -> withLink(LinkAnnotation.Clickable("link", TextLinkStyles(SpanStyle(color = link))) { onLink(s.label.ifEmpty { s.target }, LinkPolicy.decide(s.target)) }) { append(s.label.ifEmpty { s.target }) }
        }
    }
}

@Composable
fun RefChips(refs: List<AssistantRef>, onTarget: (RefTarget) -> Unit) {
    if (refs.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp), Arrangement.spacedBy(6.dp)) {
        refs.take(6).forEach { r ->
            val target = RefTarget.of(r)
            // The label is only shown; what a tap does comes from the validated id.
            ActionChip((r.number?.let { "#$it " } ?: "") + r.label.take(40), { onTarget(target) }, tag = "ollie-ref-${r.kind}-${r.id}")
        }
    }
}

private fun statusHue(status: String): Hue = when (status) {
    "done", "approved" -> Hue.Green
    "error", "denied", "expired" -> Hue.Red
    "awaiting_approval" -> Hue.Amber
    else -> Hue.Gray
}

@Composable
private fun StepRow(step: AssistantStep, onTarget: (RefTarget) -> Unit) {
    val c = OpendeskTheme.colors
    val shape = RoundedCornerShape(OdRadius.Control)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.sunken).border(BorderStroke(1.dp, c.line), shape).padding(horizontal = 12.dp, vertical = 10.dp).testTag("ollie-step-${step.id}"), Arrangement.spacedBy(3.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(step.label?.takeIf { it.isNotBlank() } ?: step.tool.orEmpty(), style = OdType.text(13.5f, FontWeight.SemiBold), color = c.fg, modifier = Modifier.weight(1f))
            TonePill(step.status.replace('_', ' '), statusHue(step.status))
        }
        step.peer?.let { Text(stringResource(R.string.ollie_asked_teammate, it.user.name), style = OdType.mono(11.5f), color = c.fg3) }
        step.summary?.takeIf { it.isNotBlank() }?.let { Text(it, style = OdType.footnote, color = c.fg3) }
        if (step.auto == true) Text(stringResource(R.string.ollie_ran_without_asking), style = OdType.mono(11.5f), color = c.fg3)
        step.refs?.let { RefChips(it, onTarget) }
    }
}

/** A past decision, kept where the proposal was. */
@Composable
private fun DecidedRow(approved: Boolean, title: String) {
    Row(Modifier.fillMaxWidth().testTag("ollie-decided"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        TonePill(stringResource(if (approved) R.string.ollie_approved else R.string.ollie_declined), if (approved) Hue.Green else Hue.Gray)
        Text(title, style = OdType.footnote, color = OpendeskTheme.colors.fg3)
    }
}

/** What the proposal says, all of it. The text comes from the model's tool and is shown as text; nothing is collapsed away. */
@Composable
fun ApprovalPreviewContent(p: ApprovalPreview, onLink: (LinkAction) -> Unit) {
    val c = OpendeskTheme.colors
    val shape = RoundedCornerShape(OdRadius.Control)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Text(p.title, style = OdType.text(16f, FontWeight.SemiBold, -0.01f), color = c.fg)
        p.summary?.takeIf { it.isNotBlank() }?.let { Text(it, style = OdType.callout, color = c.fg) }
        p.system?.takeIf { it.isNotBlank() }?.let { TonePill(stringResource(R.string.ollie_runs_in, it), Hue.Blue) }
        p.changes.orEmpty().forEach { ch ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(ch.field, style = OdType.mono(12f, FontWeight.Medium), color = c.fg3, modifier = Modifier.weight(0.3f))
                Text((ch.from?.let { "$it → " } ?: "") + (ch.to ?: ""), style = OdType.footnote, color = c.fg2, modifier = Modifier.weight(0.7f))
            }
        }
        p.body?.takeIf { it.isNotBlank() }?.let { MarkdownText(it, onLink, Modifier.fillMaxWidth().clip(shape).background(c.sunken).border(BorderStroke(1.dp, c.line), shape).padding(12.dp), size = 14f) }
        p.targets?.takeIf { it.isNotEmpty() }?.let { t ->
            Text(stringResource(R.string.ollie_targets) + (p.total?.let { " · " + stringResource(R.string.ollie_total, it) } ?: ""), style = OdType.mono(12f, FontWeight.Medium), color = c.fg3)
            t.forEach { Text((it.number?.let { n -> "#$n " } ?: "") + it.label, style = OdType.footnote, color = c.fg) }
        }
        p.arguments?.takeIf { it.isNotBlank() }?.let {
            Text(stringResource(R.string.ollie_arguments), style = OdType.mono(12f, FontWeight.Medium), color = c.fg3)
            // Long arguments scroll inside their own box, so the two buttons below stay in reach; nothing is cut off.
            Box(Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(shape).background(c.sunken).border(BorderStroke(1.dp, c.line), shape).verticalScroll(rememberScrollState()).padding(12.dp).testTag("ollie-arguments")) {
                Text(it, style = OdType.mono(12f), color = c.fg)
            }
        }
        if (p.clipped == true) Text(stringResource(R.string.ollie_clipped), style = OdType.mono(11.5f), color = c.fg3, modifier = Modifier.testTag("ollie-clipped"))
        p.omitted?.takeIf { it > 0 }?.let { Text(stringResource(R.string.ollie_omitted, it), style = OdType.mono(11.5f), color = c.fg3, modifier = Modifier.testTag("ollie-omitted")) }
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
    val shape = RoundedCornerShape(OdRadius.Card)
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(shape).background(c.surface).border(BorderStroke(1.dp, Hue.Violet.line), shape).padding(14.dp).testTag("ollie-approval"),
        Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OllieMark(18.dp)
            Text(stringResource(R.string.ollie_approve_title), style = OdType.text(13.5f, FontWeight.SemiBold), color = Hue.Violet.text)
        }
        if (pending.approval.preview.external == true) Notice(stringResource(R.string.ollie_external), Modifier.testTag("ollie-external"), hue = Hue.Amber)
        ApprovalPreviewContent(pending.approval.preview, onLink)
        if (expired) Text(stringResource(R.string.ollie_expired), style = OdType.mono(12f, FontWeight.Medium), color = Hue.Red.text, modifier = Modifier.testTag("ollie-expired"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton(stringResource(R.string.ollie_decline), { onDecline(pending.approval.actionId) }, Modifier.weight(1f), enabled = !busy, tag = "ollie-decline")
            if (!expired) InkButton(stringResource(R.string.ollie_approve), { onApprove(pending.approval.actionId) }, Modifier.weight(1f), enabled = !busy, busy = busy, tag = "ollie-approve")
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
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            OllieMark(26.dp)
            Text(state.title ?: stringResource(R.string.ollie_title), style = OdType.text(17f, FontWeight.SemiBold, -0.02f), color = c.fg, maxLines = 1, modifier = Modifier.weight(1f))
            GlassCircleButton(Icons.Outlined.History, stringResource(R.string.ollie_history), cb.onHistory, tag = "ollie-history")
            GlassCircleButton(Icons.Outlined.Edit, stringResource(R.string.ollie_new_chat), cb.onNewChat, tag = "ollie-new")
            cb.onClose?.let { GlassCircleButton(Icons.Outlined.Close, stringResource(R.string.ollie_close), it, tag = "ollie-close") }
        }
        Hairline()
        Box(Modifier.weight(1f)) {
            if (state.isEmpty) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 28.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                OllieMark(56.dp)
                Text(stringResource(R.string.ollie_greeting), style = OdType.text(20f, FontWeight.SemiBold, -0.02f), color = c.fg, modifier = Modifier.padding(top = 8.dp))
                Text(stringResource(R.string.ollie_greeting_body), style = OdType.callout, color = c.fg3)
                Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    tips.forEach { t -> ActionChip(t.text, { cb.onTip(t) }, tag = "ollie-tip-${t.key}") }
                }
            } else LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(16.dp)) {
                items(state.turns, key = { it.id }) { turn -> Turn(turn, cb) }
                item { state.approval?.let { ApprovalCard(it, nowMs, state.deciding || state.running, cb.onApprove, cb.onDecline, cb.onLink) } }
            }
        }
        state.notice?.let { Notice(it.message, Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("ollie-notice"), hue = Hue.Red) }
        state.loadError?.let { Notice(it.message, Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("ollie-load-error"), hue = Hue.Red) }
        Composer(text, { text = it; cb.onDraft(it) }, state.running && state.approval == null, text.isNotBlank() && !state.loading && !state.running, { cb.onSend(text) }, cb.onStop)
    }
}

/** The composer: a glass capsule with the field in it and one round action at its end, send or stop. */
@Composable
private fun Composer(text: String, onText: (String) -> Unit, running: Boolean, canSend: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    val c = OpendeskTheme.colors
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
        Box(Modifier.weight(1f).heightIn(min = 44.dp).glass(RoundedCornerShape(22.dp)).padding(horizontal = 16.dp, vertical = 11.dp), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) Text(stringResource(R.string.ollie_hint), style = OdType.text(16f), color = c.fg3)
            BasicTextField(
                text, onText, minLines = 1, maxLines = 5, textStyle = OdType.text(16f).copy(color = c.fg), cursorBrush = SolidColor(c.fg),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = true),
                modifier = Modifier.fillMaxWidth().trackTyping().testTag("ollie-input"),
            )
        }
        if (running) OutlineButton(stringResource(R.string.ollie_stop), onStop, fullWidth = false, height = 44.dp, tag = "ollie-stop")
        else InkButton(stringResource(R.string.ollie_send), onSend, enabled = canSend, fullWidth = false, height = 44.dp, tag = "ollie-send")
    }
}

@Composable
private fun Turn(turn: AssistantTurn, cb: AssistantCallbacks) {
    val c = OpendeskTheme.colors
    if (turn.user) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Text(turn.text, style = OdType.body, color = c.fg, modifier = Modifier.padding(start = 48.dp).clip(RoundedCornerShape(18.dp)).background(c.active).padding(horizontal = 14.dp, vertical = 10.dp).testTag("ollie-user-turn"))
        }
    } else Column(Modifier.fillMaxWidth().testTag("ollie-turn"), Arrangement.spacedBy(8.dp)) {
        for (b in turn.blocks) when (b) {
            is AssistantBlock.Text -> MarkdownText(b.text, cb.onLink)
            is AssistantBlock.Step -> StepRow(b.step, cb.onTarget)
            is AssistantBlock.Decided -> DecidedRow(b.decision.approved, b.decision.approval.preview.title)
        }
        turn.error?.let { e ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(e.message, style = OdType.footnote, color = Hue.Red.text, modifier = Modifier.weight(1f).testTag("ollie-error"))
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
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(stringResource(R.string.ollie_history), style = OdType.text(17f, FontWeight.SemiBold, -0.02f), color = c.fg, modifier = Modifier.weight(1f))
            GlassCircleButton(Icons.Outlined.Close, stringResource(R.string.ollie_close), onClose, tag = "ollie-history-close")
        }
        Hairline()
        error?.let { Notice(it.message, Modifier.padding(16.dp), hue = Hue.Red) }
        if (sessions.isEmpty() && error == null) EmptyState(stringResource(R.string.ollie_history_empty), "", icon = Icons.Outlined.ChatBubbleOutline)
        LazyColumn { items(sessions, key = { it.id }) { s ->
            Row(Modifier.fillMaxWidth().tap { onOpen(s) }.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).testTag("ollie-session-${s.id}"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(s.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.ollie_new_chat), style = OdType.text(15f, FontWeight.SemiBold, -0.01f), color = c.fg, maxLines = 1, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.ollie_history_rename), style = OdType.text(13f, FontWeight.Medium), color = c.fg2, modifier = Modifier.tap { onRename(s) }.padding(horizontal = 6.dp))
                Text(stringResource(R.string.ollie_history_delete), style = OdType.text(13f, FontWeight.Medium), color = Hue.Red.text, modifier = Modifier.tap { onDelete(s) }.padding(horizontal = 6.dp).testTag("ollie-session-delete-${s.id}"))
            }
            Hairline(inset = 16.dp)
        } }
    }
}
