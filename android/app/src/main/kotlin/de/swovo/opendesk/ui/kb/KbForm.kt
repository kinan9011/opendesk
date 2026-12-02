package de.swovo.opendesk.ui.kb

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.KbCollection
import de.swovo.opendesk.core.model.KbStatus
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.richhtml.RichHtml
import de.swovo.opendesk.ui.richhtml.RichKind
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OpendeskTheme

class FormActions(
    val onSave: () -> Unit,
    val onCancel: () -> Unit,
    /** Ollie's draft sheet; null when the workspace has no AI (the control is then not offered). */
    val onDraft: (() -> Unit)? = null,
    val onDiscardDraft: (() -> Unit)? = null,
)

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, tag: String, singleLine: Boolean = true, hint: String? = null, keyboard: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = singleLine, minLines = if (singleLine) 1 else 3, placeholder = hint?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth().trackTyping().testTag(tag),
    )
}

@Composable
private fun Problems(problems: List<FormProblem>, saveError: String?) {
    val c = OpendeskTheme.colors
    Column(Modifier.testTag("form-problems"), Arrangement.spacedBy(2.dp)) {
        problems.forEach { Text(it.message, color = c.dangerFg, style = MaterialTheme.typography.bodySmall) }
        saveError?.let { Text(it, color = c.dangerFg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("form-save-error")) }
    }
}

@Composable
private fun StatusChips(status: KbStatus, onStatus: (KbStatus) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip(stringResource(R.string.kb_status_draft), status == KbStatus.Draft, { onStatus(KbStatus.Draft) }, tag = "form-status-draft")
        Chip(stringResource(R.string.kb_status_published), status == KbStatus.Published, { onStatus(KbStatus.Published) }, tag = "form-status-published")
    }
}

/** What stands in for the body editor when the stored body cannot be edited as text: it is shown as it is, and the form sends it back unchanged. */
@Composable
private fun UneditableBody(html: String, docId: String, env: RichEnv, noun: String) {
    Column(Modifier.testTag("body-uneditable"), Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.kb_edit_on_web_note, noun), style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
        RichHtml(html, docId, env, RichKind.Article)
    }
}

/** The article form. Saving, the unsent text and the draft are the owner's; this only shows the values and reports changes. */
@Composable
fun KbArticleFormContent(
    form: KbArticleForm, onChange: (KbArticleForm) -> Unit, collections: List<KbCollection>, saving: Boolean, saveError: String?, restored: Boolean, env: RichEnv, docId: String, actions: FormActions, modifier: Modifier = Modifier,
) {
    val problems = form.problems(collections.map { it.id }.toSet())
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kb-form"), Arrangement.spacedBy(12.dp)) {
        if (restored) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(R.string.kb_form_draft_restored), style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("form-restored"))
            actions.onDiscardDraft?.let { ActionChip(stringResource(R.string.kb_form_discard_draft), it, tag = "form-discard-draft") }
        }
        actions.onDraft?.let { SecondaryButton(stringResource(R.string.kb_draft_with_ollie), it, tag = "form-draft") }
        Field(stringResource(R.string.kb_form_title), form.title, { onChange(form.withTitle(it)) }, "form-title")
        Field(stringResource(R.string.kb_form_slug), form.slug, { onChange(form.withSlug(it.lowercase())) }, "form-slug", hint = stringResource(R.string.kb_form_slug_hint))
        Field(stringResource(R.string.kb_form_excerpt), form.excerpt, { onChange(form.copy(excerpt = it)) }, "form-excerpt", singleLine = false)
        Text(stringResource(R.string.kb_form_collection), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            Chip(stringResource(R.string.kb_form_no_collection), form.collectionId == null, { onChange(form.copy(collectionId = null)) }, tag = "form-collection-none")
            collections.forEach { c -> Chip(c.name, form.collectionId == c.id, { onChange(form.copy(collectionId = c.id)) }, tag = "form-collection-${c.id}") }
        }
        Text(stringResource(R.string.kb_form_status), style = MaterialTheme.typography.labelLarge)
        StatusChips(form.status) { onChange(form.copy(status = it)) }
        if (form.bodyEditable) KbBodyEditor(form.markdown, { onChange(form.copy(markdown = it)) }, env, "$docId-preview") else UneditableBody(form.originalHtml, docId, env, stringResource(R.string.kb_articles).lowercase().removeSuffix("s"))
        Problems(problems, saveError)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(stringResource(if (saving) R.string.kb_form_saving else R.string.kb_form_save), actions.onSave, Modifier.weight(1f), enabled = problems.isEmpty() && !saving, tag = "form-save")
            SecondaryButton(stringResource(R.string.kb_form_cancel), actions.onCancel, Modifier.weight(1f), tag = "form-cancel")
        }
    }
}

/** The changelog entry form: title, address, categories, status, the date it carries, the summary and the body. */
@Composable
fun ChangelogFormContent(
    form: ChangelogForm, onChange: (ChangelogForm) -> Unit, saving: Boolean, saveError: String?, restored: Boolean, env: RichEnv, docId: String, actions: FormActions, modifier: Modifier = Modifier,
) {
    val problems = form.problems()
    var category by remember { mutableStateOf("") }
    var categoryProblem by remember { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).testTag("log-form"), Arrangement.spacedBy(12.dp)) {
        if (restored) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(R.string.kb_form_draft_restored), style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("form-restored"))
            actions.onDiscardDraft?.let { ActionChip(stringResource(R.string.kb_form_discard_draft), it, tag = "form-discard-draft") }
        }
        Field(stringResource(R.string.kb_form_title), form.title, { onChange(form.withTitle(it)) }, "form-title")
        Field(stringResource(R.string.kb_form_slug), form.slug, { onChange(form.withSlug(it.lowercase())) }, "form-slug", hint = stringResource(R.string.kb_form_slug_hint))
        Field(stringResource(R.string.kb_form_excerpt), form.excerpt, { onChange(form.copy(excerpt = it, excerptEdited = true)) }, "form-excerpt", singleLine = false)
        Text(stringResource(R.string.kb_form_categories), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { form.categories.forEach { c -> ActionChip("$c ×", { onChange(form.removeCategory(c)) }, tag = "form-category-$c", emphasised = true) } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlinedTextField(category, { category = it; categoryProblem = null }, singleLine = true, label = { Text(stringResource(R.string.kb_form_add_category)) }, modifier = Modifier.weight(1f).trackTyping().testTag("form-category-input"))
            ActionChip(stringResource(R.string.kb_form_add), { val (next, problem) = form.addCategory(category); if (problem == null) { onChange(next); category = "" } else categoryProblem = problem.message }, tag = "form-category-add")
        }
        categoryProblem?.let { Text(it, color = OpendeskTheme.colors.dangerFg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("form-category-problem")) }
        Text(stringResource(R.string.kb_form_status), style = MaterialTheme.typography.labelLarge)
        StatusChips(form.status) { onChange(form.copy(status = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) { Field(stringResource(R.string.kb_form_date), form.date, { onChange(form.withDate(it)) }, "form-date", hint = stringResource(R.string.kb_form_date_hint), keyboard = KeyboardType.Ascii) }
            Column(Modifier.weight(1f)) { Field(stringResource(R.string.kb_form_time), form.time, { onChange(form.withTime(it)) }, "form-time", hint = stringResource(R.string.kb_form_time_hint), keyboard = KeyboardType.Ascii) }
        }
        if (form.bodyEditable) KbBodyEditor(form.markdown, { onChange(form.copy(markdown = it)) }, env, "$docId-preview") else UneditableBody(form.originalHtml, docId, env, "update")
        Problems(problems, saveError)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(stringResource(if (saving) R.string.kb_form_saving else R.string.kb_form_save), actions.onSave, Modifier.weight(1f), enabled = problems.isEmpty() && !saving, tag = "form-save")
            SecondaryButton(stringResource(R.string.kb_form_cancel), actions.onCancel, Modifier.weight(1f), tag = "form-cancel")
        }
    }
}
