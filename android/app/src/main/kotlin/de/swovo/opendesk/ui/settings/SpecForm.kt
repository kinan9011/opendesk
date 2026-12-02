package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.spec.ChoiceField
import de.swovo.opendesk.core.settings.spec.FieldSpec
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.settings.spec.FlagField
import de.swovo.opendesk.core.settings.spec.MultiField
import de.swovo.opendesk.core.settings.spec.PickField
import de.swovo.opendesk.core.settings.spec.ReadOnlyField
import de.swovo.opendesk.core.settings.spec.RealField
import de.swovo.opendesk.core.settings.spec.ObjectField
import de.swovo.opendesk.core.settings.spec.RecordsField
import de.swovo.opendesk.core.settings.spec.RefField
import de.swovo.opendesk.core.settings.spec.SecretField
import de.swovo.opendesk.core.settings.spec.SpecDiff
import de.swovo.opendesk.core.settings.spec.SpecPage
import de.swovo.opendesk.core.settings.spec.StringListField
import de.swovo.opendesk.core.settings.spec.at
import de.swovo.opendesk.core.settings.spec.TextField
import de.swovo.opendesk.core.settings.spec.WholeField
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextArea
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** What a form needs beyond the fields: names for the ids a field can pick, and a drawing for a field that is not a plain one (a list of options). */
class SpecFormExtras(
    /** For a pick or a reference field: `(value, shown name)` of each choice; a pick without an entry shows its values. */
    val choices: Map<String, List<Pair<String, String>>> = emptyMap(),
    val custom: Map<String, @Composable (value: FieldValue, onChange: (FieldValue) -> Unit, edited: Map<String, FieldValue>, seed: JsonObject) -> Unit> = emptyMap(),
    /** A field that is not drawn while its predicate (what is typed so far, the stored record) says so: it only depends on another field, and what is not drawn is not sent. */
    val hidden: Map<String, (edited: Map<String, FieldValue>, seed: JsonObject) -> Boolean> = emptyMap(),
)

/**
 * One record's form, drawn from its field specs. The values are typed ([FieldValue]) and live here only until Save; what is sent is the engine's
 * [SpecDiff] (only what changed, each as its own type), so Save is offered only when something changed and nothing the server would refuse is in it.
 * A field the person cannot write is shown, not drawn as an input; the form is keyed by the record's generation, so a record that was read again starts clean.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpecForm(
    page: SpecPage,
    record: OpenRecord,
    canWrite: Boolean,
    title: String,
    tag: String,
    onSave: suspend (Map<String, FieldValue>) -> String?,
    onCancel: (() -> Unit)?,
    modifier: Modifier = Modifier,
    extras: SpecFormExtras = SpecFormExtras(),
) {
    val isNew = record.id == null
    // A new record starts from what the server makes of each field it is not told about: what is drawn is what is sent.
    val defaults = remember(record.generation, record.id) { (if (isNew) page.create.mapNotNull { f -> f.createDefault?.let { f.key to it } } else emptyList()).toMap() }
    val edited = remember(record.generation, record.id) { mutableStateMapOf<String, FieldValue>().apply { putAll(defaults) } }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    val fields = if (isNew) page.create else page.edit
    // A field that is not drawn (the file types while files are off) is not edited: what was typed into it earlier is neither judged nor sent.
    val hiddenKeys = fields.filter { extras.hidden[it.key]?.invoke(edited, record.seed) == true }.map { it.key }.toSet()
    val effective = edited.toMap().filterKeys { it !in hiddenKeys }
    val diff = if (isNew) SpecDiff.create(page, effective) else SpecDiff.patch(page, record.seed, effective)
    val changed = diff.body.isNotEmpty()
    val problem = diff.problems.firstOrNull().takeIf { edited.toMap() != defaults }
    SettingsSection(title, modifier) {
        for (spec in fields) {
            if (extras.hidden[spec.key]?.invoke(edited, record.seed) == true) continue
            val current = edited[spec.key] ?: if (isNew) spec.decode(null) else spec.decode(record.seed.at(spec.key))
            FieldRow(spec, current, canWrite, "$tag-${spec.key}", extras, edited, record.seed, record.generation, isNew) { edited[spec.key] = it }
        }
        (problem ?: submit.error)?.let { ErrorText(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (canWrite) PrimaryButton(
                "Save", { scope.launch { submit.run { onSave(takeForSend(fields, edited).filterKeys { it in effective.keys })?.let { throw UiMessage(it) } } } },
                enabled = changed && diff.ok, busy = submit.busy, tag = "$tag-save",
            )
            if (onCancel != null) TextLink(if (canWrite) "Cancel" else "Close", onCancel, tag = "$tag-cancel")
        }
    }
}

/** What is sent, taken before anything waits; a typed secret is blanked in the form at once, so it is held nowhere once the call leaves (a refusal is a new typing). */
private fun takeForSend(fields: List<FieldSpec>, edited: MutableMap<String, FieldValue>): Map<String, FieldValue> {
    val snapshot = edited.toMap()
    for (f in fields) if (f is SecretField && edited.containsKey(f.key)) edited[f.key] = FieldValue.Text("")
    return snapshot
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FieldRow(spec: FieldSpec, value: FieldValue, canWrite: Boolean, tag: String, extras: SpecFormExtras, edited: Map<String, FieldValue>, seed: JsonObject, generation: Int, isNew: Boolean, onChange: (FieldValue) -> Unit) {
    val muted = OpendeskTheme.colors.fg3
    if (spec is SecretField && !canWrite) return // a write-only box is for someone who can write it
    if (!canWrite || !spec.editable) {
        // Shown, not an input: a control that cannot be used is not drawn (lesson 38).
        SettingsRow(spec.label, trailing = shown(spec, value, extras), tag = tag)
        return
    }
    when (spec) {
        is TextField -> if (spec.multiline) OdTextArea(spec.label, (value as FieldValue.Text).value, { onChange(FieldValue.Text(it.takeChars(spec.max))) }, tag = tag)
        else OdTextField(spec.label, (value as FieldValue.Text).value, { onChange(FieldValue.Text(if (spec.bytes) it else it.takeChars(spec.max))) }, FieldKind.Name, tag = tag)
        is FlagField -> ToggleRow(spec.label, (value as FieldValue.Flag).value, { onChange(FieldValue.Flag(it)) }, tag = tag)
        is WholeField -> OdTextField(
            spec.label, (value as FieldValue.Whole).value?.toString().orEmpty(),
            { text -> onChange(FieldValue.Whole(text.filter { it.isDigit() }.take(7).toIntOrNull())) }, FieldKind.Number, tag = tag,
        )
        is RealField -> RealInput(spec, (value as FieldValue.Real).value, seed.at(spec.key), generation, tag, onChange)
        is PickField -> Choices(spec.label, spec.options.map { it to (extras.choices[spec.key]?.firstOrNull { c -> c.first == it }?.second ?: label(it)) }, (value as FieldValue.Pick).value, spec.nullable, tag, autoLabel = spec.autoLabel.takeIf { isNew }) { onChange(FieldValue.Pick(it)) }
        is ChoiceField -> {
            // No list to choose from (it could not be read): the current value is shown as text, never as a choice that is not there.
            val listed = spec.options()
            if (listed.isEmpty()) SettingsRow(spec.label, trailing = shown(spec, value, extras), tag = tag)
            else Choices(spec.label, (listOf("") + listed).map { it to (extras.choices[spec.key]?.firstOrNull { c -> c.first == it }?.second ?: label(it)) }, (value as FieldValue.Pick).value, false, tag) { onChange(FieldValue.Pick(it ?: "")) }
        }
        is RefField -> Choices(spec.label, extras.choices[spec.key].orEmpty(), (value as FieldValue.Pick).value, spec.nullable, tag) { onChange(FieldValue.Pick(it)) }
        is MultiField -> {
            val chosen = (value as FieldValue.Multi).values
            Text(spec.label, style = MaterialTheme.typography.labelMedium, color = muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (option in spec.options) Chip(
                    extras.choices[spec.key]?.firstOrNull { it.first == option }?.second ?: label(option), option in chosen,
                    { onChange(FieldValue.Multi(if (option in chosen) chosen - option else spec.options.filter { it in chosen || it == option })) }, tag = "$tag-$option",
                )
            }
        }
        is SecretField -> OdTextField(spec.label, (value as FieldValue.Text).value, { onChange(FieldValue.Text(it)) }, FieldKind.Password, tag = tag)
        is StringListField -> StringListInput(spec, (value as FieldValue.Multi).values, tag, onChange)
        is RecordsField -> extras.custom[spec.key]?.invoke(value, onChange, edited, seed)
        is ObjectField -> extras.custom[spec.key]?.invoke(value, onChange, edited, seed)
        is ReadOnlyField -> SettingsRow(spec.label, trailing = shown(spec, value, extras), tag = tag)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(label: String, options: List<Pair<String, String>>, selected: String?, nullable: Boolean, tag: String, autoLabel: String? = null, onPick: (String?) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (nullable) Chip("None", selected == null, { onPick(null) }, tag = "$tag-none")
        if (autoLabel != null) Chip(autoLabel, selected == null, { onPick(null) }, tag = "$tag-auto")
        for ((id, name) in options) Chip(PlainText.clean(name, 30), id == selected, { onPick(id) }, tag = "$tag-$id")
    }
}

/** The lines of a list of free strings, each removable, and one box to add another; what is typed in the box is kept here only until it is added. */
@Composable
private fun StringListInput(spec: StringListField, values: List<String>, tag: String, onChange: (FieldValue) -> Unit) {
    var draft by remember(spec.key) { mutableStateOf("") }
    var line by remember(spec.key) { mutableStateOf<String?>(null) }
    Text(spec.label, style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
    values.forEachIndexed { i, v ->
        SettingsRow(PlainText.clean(v, 80), trailing = "", tag = "$tag-row-$i")
        TextLink("Remove", { onChange(FieldValue.Multi(values.filterIndexed { j, _ -> j != i })) }, tag = "$tag-remove-$i")
    }
    if (values.size < spec.maxItems) {
        OdTextField("Add a line", draft, { draft = it.takeChars(spec.itemMax); line = null }, FieldKind.Name, tag = "$tag-add")
        TextLink("Add", {
            val next = draft.trim()
            val problem = spec.problem(FieldValue.Multi(values + next))
            if (next.isEmpty()) return@TextLink
            if (problem != null) line = problem else { onChange(FieldValue.Multi(values + next)); draft = ""; line = null }
        }, tag = "$tag-add-button")
        line?.let { ErrorText(it) }
    }
}

private fun String.takeChars(n: Int): String = substring(0, offsetByCodePoints(0, minOf(n, codePointCount(0, length))))

/** A decimal typed as text: kept as text while it is typed (so "0." is allowed) and handed over as a number only when it is one. */
@Composable
private fun RealInput(spec: RealField, value: Double?, seeded: Any?, generation: Int, tag: String, onChange: (FieldValue) -> Unit) {
    // Keyed by the record's generation and what it holds: a record that was read again (or that the server rounded) shows its own value, not the text typed before.
    var text by remember(spec.key, generation, seeded) { mutableStateOf(value?.toString().orEmpty()) }
    OdTextField(spec.label, text, { t -> text = t.filter { it.isDigit() || it == '.' }.take(8); onChange(FieldValue.Real(text.toDoubleOrNull())) }, FieldKind.Decimal, tag = tag)
}

private fun label(value: String) = value.replace('_', ' ').replaceFirstChar { it.uppercase() }

private fun shown(spec: FieldSpec, value: FieldValue, extras: SpecFormExtras): String = when (value) {
    is FieldValue.Text -> PlainText.clean(value.value, 120)
    is FieldValue.Flag -> if (value.value) "On" else "Off"
    is FieldValue.Whole -> value.value?.toString().orEmpty()
    is FieldValue.Real -> value.value?.toString().orEmpty()
    is FieldValue.Pick -> value.value?.let { v -> PlainText.clean(extras.choices[spec.key]?.firstOrNull { it.first == v }?.second ?: label(v), 60) } ?: "None"
    is FieldValue.Multi -> value.values.joinToString(", ") { v -> extras.choices[spec.key]?.firstOrNull { it.first == v }?.second ?: label(v) }
    is FieldValue.Records -> "${value.items.size}"
    is FieldValue.Obj -> ""
}

/** The record as JSON, for a page that wants a value the form does not draw. */
fun JsonObject.text(key: String): String = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

fun JsonObject.flag(key: String): Boolean = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { !it.isString }?.content == "true"
fun JsonObject.number(key: String): Int? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()
