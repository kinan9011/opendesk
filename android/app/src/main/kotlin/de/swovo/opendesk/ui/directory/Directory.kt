package de.swovo.opendesk.ui.directory

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Company
import de.swovo.opendesk.core.model.Contact
import de.swovo.opendesk.core.model.CustomFieldDef
import de.swovo.opendesk.core.model.DirectoryPatch
import de.swovo.opendesk.core.model.Tag
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.stores.CompanyDetailState
import de.swovo.opendesk.core.stores.ContactDetailState
import de.swovo.opendesk.core.stores.DirectoryListState
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.Initials
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius
import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.ui.ticket.email.LinkPolicy
import kotlinx.serialization.json.JsonPrimitive

/** Which list the directory shows. */
enum class DirectoryTab { People, Companies }

/** A row of the contacts list. Names come from the API (already cleaned there); they are only ever shown. */
@Composable
fun ContactRow(contact: Contact, selected: Boolean, onClick: () -> Unit) {
    val c = OpendeskTheme.colors
    Row(
        Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp).testTag("contact-row-${contact.id}"),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Initials(contact.displayName)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(contact.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (contact.blocked) Pill(stringResource(R.string.dir_blocked), Tone.Danger)
            }
            val sub = listOfNotNull(contact.company?.name?.takeIf { it.isNotEmpty() }, contact.email).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun CompanyRow(company: Company, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp).testTag("company-row-${company.id}"),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Initials(company.name)
        Column(Modifier.weight(1f)) {
            Text(company.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (company.domain.isNotEmpty()) Text(company.domain, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("${company.contactCount}", style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3)
    }
}

/** The list pane: the tab, a search field, the rows, a load-more row. */
@Composable
fun <T> DirectoryListPane(
    tab: DirectoryTab, onTab: (DirectoryTab) -> Unit,
    state: DirectoryListState<T>, onSearch: (String) -> Unit, onLoadMore: () -> Unit, onRetry: () -> Unit, onNew: (() -> Unit)?,
    key: (T) -> String, row: @Composable (T) -> Unit,
) {
    var query by remember { mutableStateOf(state.search) }
    Column(Modifier.fillMaxSize().testTag("directory-list")) {
        Text(stringResource(R.string.nav_contacts), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, top = 10.dp).semantics { heading() })
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Chip(stringResource(R.string.dir_people), tab == DirectoryTab.People, { onTab(DirectoryTab.People) }, tag = "tab-people")
            Chip(stringResource(R.string.dir_companies), tab == DirectoryTab.Companies, { onTab(DirectoryTab.Companies) }, tag = "tab-companies")
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                if (onNew != null) ActionChip(stringResource(if (tab == DirectoryTab.People) R.string.dir_new_contact else R.string.dir_new_company), onNew, tag = "directory-new")
            }
        }
        OutlinedTextField(
            query, { query = it; onSearch(it) }, singleLine = true, placeholder = { Text(stringResource(R.string.dir_search)) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("directory-search"),
        )
        when {
            state.error != null && state.items.isEmpty() -> EmptyState(state.error, "", action = { SecondaryButton(stringResource(R.string.action_try_again), onRetry, tag = "directory-retry") })
            state.loadedOnce && state.items.isEmpty() -> if (state.isFiltered) EmptyState(stringResource(R.string.dir_filtered_title), stringResource(R.string.dir_filtered_body))
                else EmptyState(stringResource(R.string.dir_empty_title), stringResource(R.string.dir_empty_body))
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(state.items, key = key) { item -> row(item); HorizontalDivider(color = OpendeskTheme.colors.line) }
                if (state.nextCursor != null) item { SecondaryButton(stringResource(R.string.dir_load_more), onLoadMore, Modifier.padding(16.dp), tag = "directory-more") }
            }
        }
    }
}

class DetailActions(
    val onLink: (LinkAction) -> Unit,
    val onEdit: () -> Unit,
    val onBlock: (Boolean) -> Unit,
    val onDelete: () -> Unit,
    val onOpenTicket: (String) -> Unit,
    val onOpenCompany: (String) -> Unit,
    val onOpenContact: (String) -> Unit,
    val onClose: (() -> Unit)?,
    /** Change or remove the photo (agents and above). The photo shows on the web and in the iPhone app; this app draws initials only. */
    val onPhoto: (() -> Unit)? = null,
    val onRemovePhoto: (() -> Unit)? = null,
)

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
        content()
    }
}

/** Change or remove the photo: it shows on the web and in the iPhone app (this app draws initials only), so the row says so. */
@Composable
private fun PhotoRow(actions: DetailActions, hasPhoto: Boolean, kind: String) {
    val photo = actions.onPhoto ?: return
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.dir_photo_change), style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.info, modifier = Modifier.tap { photo() }.testTag("$kind-photo"))
            if (hasPhoto && actions.onRemovePhoto != null) Text(stringResource(R.string.dir_photo_remove), style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.info, modifier = Modifier.tap { actions.onRemovePhoto.invoke() }.testTag("$kind-photo-remove"))
        }
        Text(stringResource(R.string.dir_photo_where), style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
    }
}

/** An address or number as a tap that goes through [LinkPolicy] (decoded once, strict) and never builds an intent from the text itself. */
@Composable
private fun LinkText(label: String, scheme: String, onLink: (LinkAction) -> Unit, tag: String) {
    Text(label, style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.info, modifier = Modifier.tap { onLink(LinkPolicy.decide("$scheme:$label")) }.testTag(tag))
}

@Composable
fun ContactDetailContent(state: ContactDetailState, canWrite: Boolean, actions: DetailActions, nowMs: Long = 0L) {
    val c = state.contact
    when {
        state.gone -> EmptyState(stringResource(R.string.dir_gone_title), stringResource(R.string.dir_gone_body))
        c == null -> if (state.error != null) EmptyState(state.error, "") else Unit
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("contact-detail")) {
            Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Initials(c.displayName, size = 48.dp)
                Column(Modifier.weight(1f)) {
                    Text(c.displayName, style = MaterialTheme.typography.titleMedium)
                    if (c.blocked) Pill(stringResource(R.string.dir_blocked), Tone.Danger)
                }
            }
            if (canWrite) PhotoRow(actions, c.avatarUrl != null, "contact")
            state.notice?.let { Text(it, color = OpendeskTheme.colors.dangerFg, modifier = Modifier.padding(horizontal = 16.dp).testTag("directory-notice")) }
            Section(stringResource(R.string.dir_email)) {
                c.email?.let { LinkText(it, "mailto", actions.onLink, "contact-email") }
                if (c.emails.isNotEmpty()) c.emails.forEach { LinkText(it, "mailto", actions.onLink, "contact-extra-email") }
            }
            if (c.phone.isNotEmpty()) Section(stringResource(R.string.dir_phone)) { LinkText(c.phone, "tel", actions.onLink, "contact-phone") }
            c.company?.takeIf { it.id.isNotEmpty() }?.let { co ->
                Section(stringResource(R.string.dir_company)) { Text(co.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.tap { actions.onOpenCompany(co.id) }.testTag("contact-company")) }
            }
            if (c.tags.isNotEmpty()) Section(stringResource(R.string.dir_labels)) { Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { c.tags.forEach { Pill(it.name) } } }
            if (c.notes.isNotEmpty()) Section(stringResource(R.string.dir_notes)) { Text(c.notes, style = MaterialTheme.typography.bodyMedium) }
            FieldValues(state.fields, c.fields)
            Section(stringResource(R.string.dir_tickets)) {
                if (state.tickets.isEmpty()) Text(stringResource(R.string.dir_no_tickets), color = OpendeskTheme.colors.fg3, style = MaterialTheme.typography.bodySmall)
                state.tickets.forEach { t -> TicketLine(t) { actions.onOpenTicket(t.id) } }
            }
            if (canWrite) Row(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                SecondaryButton(stringResource(R.string.action_edit), actions.onEdit, tag = "contact-edit")
                SecondaryButton(stringResource(if (c.blocked) R.string.dir_unblock else R.string.dir_block), { actions.onBlock(!c.blocked) }, tag = "contact-block")
                SecondaryButton(stringResource(R.string.dir_delete), actions.onDelete, tag = "contact-delete")
            }
        }
    }
}

@Composable
private fun TicketLine(t: Ticket, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(vertical = 4.dp).testTag("directory-ticket-${t.id}"), Arrangement.spacedBy(8.dp)) {
        Text("#${t.number}", style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3)
        Text(t.displaySubject, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Pill(t.status.title)
    }
}

@Composable
private fun FieldValues(defs: List<CustomFieldDef>, values: kotlinx.serialization.json.JsonObject) {
    val shown = defs.mapNotNull { d -> (values[d.key] as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }?.let { d to it } }
    shown.forEach { (d, v) -> Section(d.name.ifEmpty { d.key }) { Text(v, style = MaterialTheme.typography.bodyMedium) } }
}

@Composable
fun CompanyDetailContent(state: CompanyDetailState, canWrite: Boolean, actions: DetailActions) {
    val c = state.company
    when {
        state.gone -> EmptyState(stringResource(R.string.dir_gone_title), stringResource(R.string.dir_gone_body))
        c == null -> if (state.error != null) EmptyState(state.error, "") else Unit
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("company-detail")) {
            Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Initials(c.name, size = 48.dp)
                Column(Modifier.weight(1f)) {
                    Text(c.name, style = MaterialTheme.typography.titleMedium)
                    if (c.domain.isNotEmpty()) Text(c.domain, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
                }
            }
            if (canWrite) PhotoRow(actions, c.avatarUrl != null, "company")
            state.notice?.let { Text(it, color = OpendeskTheme.colors.dangerFg, modifier = Modifier.padding(horizontal = 16.dp).testTag("directory-notice")) }
            if (c.tags.isNotEmpty()) Section(stringResource(R.string.dir_labels)) { Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { c.tags.forEach { Pill(it.name) } } }
            if (c.notes.isNotEmpty()) Section(stringResource(R.string.dir_notes)) { Text(c.notes, style = MaterialTheme.typography.bodyMedium) }
            FieldValues(state.fields, c.fields)
            Section(stringResource(R.string.dir_people_of)) {
                state.people.forEach { p -> Text(p.displayName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().tap { actions.onOpenContact(p.id) }.padding(vertical = 6.dp).testTag("company-person-${p.id}")) }
            }
            if (canWrite) Row(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                SecondaryButton(stringResource(R.string.action_edit), actions.onEdit, tag = "company-edit")
                SecondaryButton(stringResource(R.string.dir_delete), actions.onDelete, tag = "company-delete")
            }
        }
    }
}

/**
 * The edit form of a contact or a company. [values] is the unsent text (held in memory by the app, never saved state); the
 * form reports each change and builds the patch only from what differs from the record.
 */
@Composable
fun EditContent(
    title: String, entityIsContact: Boolean, values: Map<String, String>, fields: List<CustomFieldDef>, labels: List<Tag>, chosenLabels: Set<String>,
    busy: Boolean, notice: String?, onChange: (String, String) -> Unit, onLabel: (String) -> Unit, onSave: () -> Unit, onCancel: () -> Unit,
) {
    Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("directory-edit")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            OdTextField(stringResource(R.string.dir_name), values["name"].orEmpty(), { onChange("name", it) }, FieldKind.Name, tag = "edit-name")
            if (entityIsContact) {
                OdTextField(stringResource(R.string.dir_email), values["email"].orEmpty(), { onChange("email", it) }, FieldKind.Email, tag = "edit-email")
                OdTextField(stringResource(R.string.dir_phone), values["phone"].orEmpty(), { onChange("phone", it) }, FieldKind.Address, tag = "edit-phone")
            } else {
                OdTextField(stringResource(R.string.dir_domain), values["domain"].orEmpty(), { onChange("domain", it) }, FieldKind.Address, tag = "edit-domain")
            }
            OutlinedTextField(values["notes"].orEmpty(), { onChange("notes", it) }, label = { Text(stringResource(R.string.dir_notes)) }, minLines = 2, modifier = Modifier.fillMaxWidth().testTag("edit-notes"))
            fields.forEach { d ->
                val key = "field:${d.key}"
                val v = values[key].orEmpty()
                when {
                    !editable(d) -> Text("${d.name.ifEmpty { d.key }}: ${v.ifEmpty { "-" }}", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("edit-field-readonly-${d.key}"))
                    d.type == "checkbox" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        de.swovo.opendesk.ui.components.SelectBox(v == "true", { onChange(key, if (it) "true" else "false") }, d.name.ifEmpty { d.key }, tag = "edit-field-${d.key}"); Text(d.name.ifEmpty { d.key })
                    }
                    d.type == "select" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(d.name.ifEmpty { d.key }, style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { d.options.forEach { o -> Chip(o.label.ifEmpty { o.id }, v == o.id, { onChange(key, if (v == o.id) "" else o.id) }, tag = "edit-field-${d.key}-${o.id}") } }
                    }
                    d.type == "multiselect" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(d.name.ifEmpty { d.key }, style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3)
                        val chosen = v.split(',').filter { it.isNotBlank() }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { d.options.forEach { o -> Chip(o.label.ifEmpty { o.id }, o.id in chosen, { onChange(key, (if (o.id in chosen) chosen - o.id else chosen + o.id).joinToString(",")) }, tag = "edit-field-${d.key}-${o.id}") } }
                    }
                    else -> OutlinedTextField(
                        v, { onChange(key, it) }, label = { Text(d.name.ifEmpty { d.key } + if (d.type == "date") " (YYYY-MM-DD)" else "") }, singleLine = true, isError = d.key in problems(values, listOf(d)),
                        // A number is typed on a number keyboard; the app has no spinner.
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = if (d.type == "number") androidx.compose.ui.text.input.KeyboardType.Decimal else androidx.compose.ui.text.input.KeyboardType.Text),
                        modifier = Modifier.fillMaxWidth().testTag("edit-field-${d.key}"),
                    )
                }
            }
            if (labels.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { labels.forEach { Chip(it.name, it.name in chosenLabels, { onLabel(it.name) }, tag = "edit-label-${it.id}") } }
            notice?.let { Text(it, color = OpendeskTheme.colors.dangerFg, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(stringResource(R.string.action_cancel), onCancel, Modifier.weight(1f), tag = "edit-cancel")
                PrimaryButton(stringResource(R.string.action_save), onSave, Modifier.weight(1f), busy = busy, tag = "edit-save")
            }
        }
    }
}

/** The values a form opens with: the record's own, with what was typed and not saved on top (a cancelled or rotated form comes back whole). */
fun initialEditValues(seed: Map<String, String>, edits: Map<String, String>): Map<String, String> = seed + edits

private val EDITABLE = setOf("text", "textarea", "longtext", "number", "select", "multiselect", "checkbox", "date", "url", "email")

/** The fields the form edits with an input of the right type; the others (a person picker, say) are shown read-only and never sent. */
fun editable(d: CustomFieldDef): Boolean = d.type.lowercase() in EDITABLE

private val DATE = Regex("""^\d{4}-\d{2}-\d{2}$""")

private fun validDate(v: String) = DATE.matches(v) && runCatching { java.time.LocalDate.parse(v) }.isSuccess

/** What in the form cannot be sent as the right type (a date that is not a date, a number that is not one): the form is not saved until it is fixed. */
fun problems(values: Map<String, String>, fields: List<CustomFieldDef>): List<String> = fields.filter(::editable).mapNotNull { d ->
    val v = values["field:${d.key}"]?.trim().orEmpty()
    when {
        v.isEmpty() -> null
        d.type == "date" && !validDate(v) -> d.key
        d.type == "number" && v.toDoubleOrNull() == null -> d.key
        else -> null
    }
}

/** What the form changed against the record, as the patch to send: only the members that differ; an emptied text clears. */
object EditPatch {
    fun contact(c: Contact?, values: Map<String, String>, fields: List<CustomFieldDef>, labels: Set<String>?): DirectoryPatch {
        val p = DirectoryPatch()
        fun text(key: String, was: String, clears: Boolean = true) { values[key]?.let { v -> if (v.trim() != was.trim()) p.text(key, v, clearsWhenEmpty = clears && was.isNotEmpty()) } }
        text("name", c?.name.orEmpty(), false); text("email", c?.email.orEmpty()); text("phone", c?.phone.orEmpty()); text("notes", c?.notes.orEmpty())
        fieldPatch(p, values, fields, c?.fields)
        if (labels != null && labels != c?.tags?.map { it.name }?.toSet().orEmpty()) p.tags(labels.toList())
        return p
    }

    fun company(c: Company?, values: Map<String, String>, fields: List<CustomFieldDef>, labels: Set<String>?): DirectoryPatch {
        val p = DirectoryPatch()
        fun text(key: String, was: String, clears: Boolean = true) { values[key]?.let { v -> if (v.trim() != was.trim()) p.text(key, v, clearsWhenEmpty = clears && was.isNotEmpty()) } }
        text("name", c?.name.orEmpty(), false); text("domain", c?.domain.orEmpty()); text("notes", c?.notes.orEmpty())
        fieldPatch(p, values, fields, c?.fields)
        if (labels != null && labels != c?.tags?.map { it.name }?.toSet().orEmpty()) p.tags(labels.toList())
        return p
    }

    private fun fieldPatch(p: DirectoryPatch, values: Map<String, String>, defs: List<CustomFieldDef>, current: kotlinx.serialization.json.JsonObject?) {
        for (d in defs) {
            if (!editable(d)) continue
            val typed = values["field:${d.key}"] ?: continue
            val was = current?.get(d.key)?.let { cur -> (cur as? kotlinx.serialization.json.JsonArray)?.joinToString(",") { (it as? JsonPrimitive)?.content.orEmpty() } ?: (cur as? JsonPrimitive)?.content }.orEmpty()
            if (typed.trim() == was.trim()) continue
            val t = typed.trim()
            // Each kind goes as its own JSON type; a value that is not one of the field's options, or not a date or number, is never sent.
            val json: kotlinx.serialization.json.JsonElement? = when {
                t.isEmpty() -> null
                d.type == "checkbox" -> JsonPrimitive(t == "true")
                d.type == "number" -> t.toDoubleOrNull()?.let { n -> if (n % 1.0 == 0.0) JsonPrimitive(n.toLong()) else JsonPrimitive(n) } ?: continue
                d.type == "date" -> if (validDate(t)) JsonPrimitive(t) else continue
                d.type == "select" -> if (d.options.any { it.id == t }) JsonPrimitive(t) else continue
                d.type == "multiselect" -> t.split(',').map { it.trim() }.filter { id -> d.options.any { it.id == id } }.takeIf { it.isNotEmpty() }?.let { ids -> kotlinx.serialization.json.JsonArray(ids.map(::JsonPrimitive)) } ?: continue
                else -> JsonPrimitive(t)
            }
            p.field(d.key, json)
        }
    }
}
