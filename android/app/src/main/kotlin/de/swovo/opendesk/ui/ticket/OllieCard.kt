package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.AISuggestion
import de.swovo.opendesk.core.model.SuggestedReply
import de.swovo.opendesk.core.stores.TicketAiState
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.ui.components.OllieMark
import de.swovo.opendesk.ui.components.OllieMood
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType

class OllieCardCallbacks(
    val onSummarize: () -> Unit, val onDraft: () -> Unit, val onRewrite: () -> Unit, val onTranslate: () -> Unit, val onTriage: () -> Unit, val onAsk: () -> Unit,
    val onUseSuggestedReply: (SuggestedReply) -> Unit, val onSendSuggestedReply: (SuggestedReply) -> Unit, val onDismissSuggestedReply: (SuggestedReply) -> Unit,
    val onAcceptSuggestion: (AISuggestion) -> Unit, val onDismissSuggestion: (AISuggestion) -> Unit, val onClearAnswer: () -> Unit, val onUndo: (() -> Unit)?,
)

/**
 * Ollie on a ticket: the actions, a summary, a suggested reply, suggestions for fields, an answer. Everything Ollie wrote is text (plain), shown
 * with Ollie's mark; the card is not composed at all when AI is off. Nothing here sends or changes anything by itself: a suggested reply is
 * used (put in the composer) or sent by a tap, a suggestion is applied by a tap.
 */
@Composable
fun OllieCard(state: TicketAiState, suggestions: List<AISuggestion>, canWrite: Boolean, cb: OllieCardCallbacks, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val busy = state.busy != null
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("ollie-card"), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            OllieMark(16.dp, mood = if (busy) OllieMood.Thinking else OllieMood.Idle)
            ActionChip(stringResource(R.string.ollie_summarize), { if (!busy) cb.onSummarize() }, tag = "ollie-summarize")
            if (canWrite) {
                ActionChip(stringResource(R.string.ollie_draft), { if (!busy) cb.onDraft() }, tag = "ollie-draft")
                ActionChip(stringResource(R.string.ollie_rewrite), { if (!busy) cb.onRewrite() }, tag = "ollie-rewrite")
                ActionChip(stringResource(R.string.ollie_translate), { if (!busy) cb.onTranslate() }, tag = "ollie-translate")
                ActionChip(stringResource(R.string.ollie_triage), { if (!busy) cb.onTriage() }, tag = "ollie-triage")
            }
            ActionChip(stringResource(R.string.ollie_ask_ticket), { if (!busy) cb.onAsk() }, tag = "ollie-ask")
            cb.onUndo?.let { ActionChip(stringResource(R.string.ollie_undo), it, tag = "ollie-undo") }
        }
        if (busy) Text(stringResource(R.string.ollie_working), style = OdType.text(12f, FontWeight.Medium), color = c.violet, modifier = Modifier.testTag("ollie-busy"))
        state.notice?.let { Text(it.message, style = OdType.text(12.5f, FontWeight.SemiBold), color = c.dangerFg, modifier = Modifier.testTag("ollie-ticket-notice")) }
        state.summary?.let { s ->
            Column(Modifier.fillMaxWidth().ollieSurface().padding(12.dp).testTag("ollie-summary"), Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.ollie_ai_summary), style = OdType.text(12.5f, FontWeight.SemiBold), color = c.violet)
                Text(s.body, style = OdType.callout, color = c.fg)
                s.keyPoints.forEach { Text("• $it", style = OdType.footnote, color = c.fg2) }
                s.sentiment?.let { Pill(it, Tone.Violet) }
            }
        }
        if (canWrite) state.suggestedReply?.let { r ->
            Column(Modifier.fillMaxWidth().ollieSurface().padding(12.dp).testTag("ollie-suggested-reply"), Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.ollie_suggested_reply), style = OdType.text(12.5f, FontWeight.SemiBold), color = c.violet)
                Text(HtmlText.toPlain(r.bodyHtml), style = OdType.callout, color = c.fg)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ActionChip(stringResource(R.string.ollie_use_suggestion), { cb.onUseSuggestedReply(r) }, tag = "ollie-suggestion-use")
                    ActionChip(stringResource(R.string.composer_send), { cb.onSendSuggestedReply(r) }, tag = "ollie-suggestion-send")
                    ActionChip(stringResource(R.string.ollie_dismiss), { cb.onDismissSuggestedReply(r) }, tag = "ollie-suggestion-dismiss")
                }
            }
        }
        if (canWrite) suggestions.forEach { s ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("ollie-field-${s.field.wire}")) {
                Pill("${s.field.wire}: ${(s.value as? kotlinx.serialization.json.JsonPrimitive)?.content ?: s.value}", Tone.Violet)
                ActionChip(stringResource(R.string.ollie_use_suggestion), { cb.onAcceptSuggestion(s) }, tag = "ollie-field-accept-${s.field.wire}")
                ActionChip(stringResource(R.string.ollie_dismiss), { cb.onDismissSuggestion(s) }, tag = "ollie-field-dismiss-${s.field.wire}")
            }
        }
        state.answer?.let { a ->
            Column(Modifier.fillMaxWidth().ollieSurface().padding(12.dp).testTag("ollie-answer"), Arrangement.spacedBy(4.dp)) {
                Text(a, style = OdType.callout, color = c.fg)
                state.sources.forEach { Text(it.title, style = OdType.text(12f, FontWeight.Medium), color = c.fg3) }
                ActionChip(stringResource(R.string.ollie_dismiss), cb.onClearAnswer, tag = "ollie-answer-clear")
            }
        }
    }
}

/** Ollie's own card: a violet wash fading from the top left, a violet hairline, 14 rounded (`OllieCard.swift`). */
@Composable
private fun Modifier.ollieSurface(): Modifier {
    val violet = OpendeskTheme.colors.violet
    val shape = RoundedCornerShape(OdRadius.Card)
    return this.clip(shape).background(Brush.linearGradient(listOf(violet.copy(alpha = 0.13f), violet.copy(alpha = 0.04f))), shape).border(1.dp, violet.copy(alpha = 0.28f), shape)
}
