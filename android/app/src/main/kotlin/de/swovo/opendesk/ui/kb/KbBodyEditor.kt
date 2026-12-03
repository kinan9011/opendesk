package de.swovo.opendesk.ui.kb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.SectionLabel
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.support.KbMarkdown
import de.swovo.opendesk.core.support.MarkdownFormat
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.richhtml.RichHtml
import de.swovo.opendesk.ui.richhtml.RichKind
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OpendeskTheme

/**
 * The body editor: strict markdown with a format bar, or a preview. Preview is the stored form of what is typed ([KbMarkdown.toHtml]) in the same
 * sandboxed view as a stored body, so what is previewed is what is saved. The text shown is [markdown] (the screen's single source of truth: a
 * draft restored later replaces it); the selection is the field's own.
 */
@Composable
fun KbBodyEditor(markdown: String, onChange: (String) -> Unit, env: RichEnv, docId: String, modifier: Modifier = Modifier) {
    var value by remember { mutableStateOf(TextFieldValue(markdown)) }
    var preview by remember { mutableStateOf(false) }
    // The text follows the form when it changes from outside (a restored draft, an AI draft): never an unkeyed copy of what the store held first.
    LaunchedEffect(markdown) { if (value.text != markdown) value = TextFieldValue(markdown, TextRange(markdown.length)) }
    Column(modifier.fillMaxWidth().testTag("body-editor"), Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            SectionLabel(stringResource(R.string.kb_form_body))
            Chip(stringResource(R.string.kb_form_write), !preview, { preview = false }, tag = "body-write")
            Chip(stringResource(R.string.kb_form_preview), preview, { preview = true }, tag = "body-preview")
        }
        if (preview) {
            if (markdown.isBlank()) Notice(stringResource(R.string.kb_form_nothing_to_preview), Modifier.testTag("body-preview-empty"))
            else RichHtml(KbMarkdown.toHtml(markdown), docId, env, RichKind.Article)
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                val ops = listOf(
                    MarkdownFormat.Op.Heading to R.string.kb_fmt_heading, MarkdownFormat.Op.Bold to R.string.kb_fmt_bold, MarkdownFormat.Op.Italic to R.string.kb_fmt_italic, MarkdownFormat.Op.Bullet to R.string.kb_fmt_bullets,
                    MarkdownFormat.Op.Numbered to R.string.kb_fmt_numbers, MarkdownFormat.Op.Quote to R.string.kb_fmt_quote, MarkdownFormat.Op.Code to R.string.kb_fmt_code, MarkdownFormat.Op.Link to R.string.kb_fmt_link,
                )
                ops.forEach { (op, label) ->
                    ActionChip(stringResource(label), {
                        val edit = MarkdownFormat.apply(value.text, value.selection.start, value.selection.end, op)
                        value = TextFieldValue(edit.text, TextRange(edit.start, edit.end)); onChange(edit.text)
                    }, tag = "fmt-${op.name.lowercase()}")
                }
            }
            OutlinedTextField(
                value, { value = it; if (it.text != markdown) onChange(it.text) }, minLines = 8, textStyle = OdType.mono(14f), shape = RoundedCornerShape(OdRadius.Control),
                placeholder = { Text(stringResource(R.string.kb_form_body_hint)) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp).trackTyping().testTag("body-field"),
            )
        }
    }
}
