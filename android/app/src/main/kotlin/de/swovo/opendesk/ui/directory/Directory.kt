package de.swovo.opendesk.ui.directory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import de.swovo.opendesk.ui.components.Avatar
import de.swovo.opendesk.ui.components.ChipButton
import de.swovo.opendesk.ui.components.ChromeScreen
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.GlassHeaderBar
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.HeaderPrimaryButton
import de.swovo.opendesk.ui.components.HeaderSearch
import de.swovo.opendesk.ui.components.InkButton
import de.swovo.opendesk.ui.components.LabelChip
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.components.MenuGroup
import de.swovo.opendesk.ui.components.MenuItems
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.MenuTone
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.OdSheet
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.Panel
import de.swovo.opendesk.ui.components.Segment
import de.swovo.opendesk.ui.components.Segmented
import de.swovo.opendesk.ui.components.SectionLabel
import de.swovo.opendesk.ui.components.SheetHeader
import de.swovo.opendesk.ui.components.SkeletonRows
import de.swovo.opendesk.ui.components.StatusPill
import de.swovo.opendesk.ui.components.TonePill
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.ui.ticket.email.LinkPolicy
import kotlinx.serialization.json.JsonPrimitive

/** Which list the directory shows. */
enum class DirectoryTab { People, Companies }

/** A row of the contacts list (`ContactRow` of the iPhone). Names come from the API (already cleaned there); they are only ever shown. */
@Composable
fun ContactRow(contact: Contact, selected: Boolean, onClick: () -> Unit) {
    val c = OpendeskTheme.colors
    ListRow(selected = selected, tag = "contact-row-${contact.id}", onClick = onClick, leading = { Avatar(contact.displayName, size = 38.dp, seed = contact.id, modifier = Modifier.alpha(if (contact.blocked) 0.55f else 1f)) }) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(contact.displayName, style = OdType.text(15.5f, FontWeight.SemiBold, -0.01f), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (contact.blocked) TonePill(stringResource(R.string.dir_blocked), Hue.Red)
        }
        val sub = listOfNotNull(contact.company?.name?.takeIf { it.isNotEmpty() }, contact.email).joinToString(" · ")
        if (sub.isNotEmpty()) Text(sub, style = OdType.footnote, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A row of the companies list: a soft square logo, the domain in mono, the head count at the end. */
@Composable
fun CompanyRow(company: Company, onClick: () -> Unit) {
    val c = OpendeskTheme.colors
    ListRow(tag = "company-row-${company.id}", onClick = onClick, leading = { Avatar(company.name, size = 38.dp, seed = company.id) }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(company.name, style = OdType.text(15.5f, FontWeight.SemiBold, -0.01f), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (company.contactCount > 0) Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Person, contentDescription = null, tint = c.fg3, modifier = Modifier.size(11.dp))
                Text("${company.contactCount}", style = OdType.mono(11.5f), color = c.fg3)
            }
        }
        if (company.domain.isNotEmpty()) Text(company.domain, style = OdType.mono(12.5f), color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The list pane (`ContactsListView`): the glass header with the count and a search, People and Companies as a segmented control on
 * the grey, the rows on the white panel with a hairline under each, a load-more row, and pull to refresh where [onRefresh] is given.
 */
@Composable
fun <T> DirectoryListPane(
    tab: DirectoryTab, onTab: (DirectoryTab) -> Unit,
    state: DirectoryListState<T>, onSearch: (String) -> Unit, onLoadMore: () -> Unit, onRetry: () -> Unit, onNew: (() -> Unit)?,
    key: (T) -> String, onRefresh: (suspend () -> Unit)? = null, row: @Composable (T) -> Unit,
) {
    var query by remember { mutableStateOf(state.search) }
    val c = OpendeskTheme.colors
    val inset = if (tab == DirectoryTab.People) 66.dp else 66.dp
    ChromeScreen(
        header = {
            Column(Modifier.testTag("directory-list")) {
                GlassHeaderBar(
                    title = stringResource(R.string.nav_contacts),
                    subtitle = if (state.loadedOnce && state.items.isNotEmpty()) "${state.items.size}${if (state.nextCursor != null) "+" else ""} ${if (tab == DirectoryTab.People) "people" else "companies"}" else null,
                    search = HeaderSearch(query, { query = it; onSearch(it) }, stringResource(R.string.dir_search)),
                    trailing = { if (onNew != null) HeaderPrimaryButton(Icons.Filled.Add, stringResource(if (tab == DirectoryTab.People) R.string.dir_new_contact else R.string.dir_new_company), onNew, tag = "directory-new") },
                )
                Segmented(
                    listOf(Segment(stringResource(R.string.dir_people), tag = "tab-people"), Segment(stringResource(R.string.dir_companies), tag = "tab-companies")),
                    tab.ordinal, { onTab(DirectoryTab.entries[it]) }, Modifier.padding(horizontal = 16.dp),
                )
            }
        },
    ) {
        when {
            !state.loadedOnce && state.error == null -> SkeletonRows()
            state.error != null && state.items.isEmpty() -> EmptyState(state.error, "", icon = Icons.Outlined.Group, action = { OutlineButton(stringResource(R.string.action_try_again), onRetry, fullWidth = false, height = 38.dp, tag = "directory-retry") })
            state.loadedOnce && state.items.isEmpty() -> if (state.isFiltered) EmptyState(stringResource(R.string.dir_filtered_title), stringResource(R.string.dir_filtered_body), icon = Icons.Outlined.Search)
                else EmptyState(stringResource(R.string.dir_empty_title), stringResource(R.string.dir_empty_body), icon = Icons.Outlined.Group)
            else -> PullRefresh(onRefresh) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = LocalTabBarInset.current + 16.dp)) {
                    items(state.items, key = key) { item -> row(item); Hairline(inset = inset) }
                    if (state.nextCursor != null) item { OutlineButton(stringResource(R.string.dir_load_more), onLoadMore, Modifier.padding(16.dp), height = 40.dp, tag = "directory-more") }
                }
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

/** A titled card of a record: the small grey heading above, the content in a white panel. */
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        SectionLabel(title)
        Panel { Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(6.dp)) { content() } }
    }
}

/** Change or remove the photo: it shows on the web and in the iPhone app (this app draws initials only), so the row says so. */
@Composable
private fun PhotoRow(actions: DetailActions, hasPhoto: Boolean, kind: String) {
    val photo = actions.onPhoto ?: return
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChipButton(stringResource(R.string.dir_photo_change), photo, tag = "$kind-photo")
            if (hasPhoto && actions.onRemovePhoto != null) ChipButton(stringResource(R.string.dir_photo_remove), { actions.onRemovePhoto.invoke() }, tag = "$kind-photo-remove")
        }
        Text(stringResource(R.string.dir_photo_where), style = OdType.footnote, color = OpendeskTheme.colors.fg3, textAlign = TextAlign.Center)
    }
}

/** An address or number as a tap that goes through [LinkPolicy] (decoded once, strict) and never builds an intent from the text itself. */
@Composable
private fun LinkText(label: String, scheme: String, onLink: (LinkAction) -> Unit, tag: String) {
    Text(label, style = OdType.body, color = OpendeskTheme.colors.info, modifier = Modifier.tap { onLink(LinkPolicy.decide("$scheme:$label")) }.testTag(tag))
}

/** The top of a record: a 64 dp picture, the name at 22 SemiBold and a line under it. */
@Composable
private fun Hero(name: String, seed: String, subtitle: String?, blocked: Boolean = false) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        Avatar(name, size = 64.dp, seed = seed)
        Text(name, style = OdType.text(22f, FontWeight.SemiBold, -0.02f), color = c.fg, textAlign = TextAlign.Center)
        if (!subtitle.isNullOrEmpty()) Text(subtitle, style = OdType.mono(12.5f), color = c.fg3, textAlign = TextAlign.Center)
        if (blocked) TonePill(stringResource(R.string.dir_blocked), Hue.Red)
    }
}

@Composable
private fun ErrorNotice(text: String) {
    Notice(text, Modifier.padding(horizontal = 16.dp).testTag("directory-notice"), hue = Hue.Red)
}

@Composable
fun ContactDetailContent(state: ContactDetailState, canWrite: Boolean, actions: DetailActions, nowMs: Long = 0L, onBack: (() -> Unit)? = null) {
    val c = state.contact
    when {
        state.gone -> DetailScreen("", onBack) { EmptyState(stringResource(R.string.dir_gone_title), stringResource(R.string.dir_gone_body), icon = Icons.Outlined.Person) }
        c == null -> if (state.error != null) DetailScreen("", onBack) { EmptyState(state.error, "", icon = Icons.Outlined.Person) } else Unit
        else -> DetailScreen(c.displayName, onBack, tag = "contact-detail") {
            Hero(c.displayName, c.id, c.company?.name?.takeIf { it.isNotEmpty() }, c.blocked)
            if (canWrite) PhotoRow(actions, c.avatarUrl != null, "contact")
            state.notice?.let { ErrorNotice(it) }
            Section(stringResource(R.string.dir_email)) {
                c.email?.let { LinkText(it, "mailto", actions.onLink, "contact-email") }
                if (c.emails.isNotEmpty()) c.emails.forEach { LinkText(it, "mailto", actions.onLink, "contact-extra-email") }
            }
            if (c.phone.isNotEmpty()) Section(stringResource(R.string.dir_phone)) { LinkText(c.phone, "tel", actions.onLink, "contact-phone") }
            c.company?.takeIf { it.id.isNotEmpty() }?.let { co ->
                Section(stringResource(R.string.dir_company)) {
                    Row(Modifier.fillMaxWidth().tap { actions.onOpenCompany(co.id) }.testTag("contact-company"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Avatar(co.name, size = 28.dp, seed = co.id)
                        Text(co.name, style = OdType.body, color = OpendeskTheme.colors.fg)
                    }
                }
            }
            if (c.tags.isNotEmpty()) Section(stringResource(R.string.dir_labels)) { ChipFlow { c.tags.forEach { LabelChip(it.name, tagHue(it.color, it.name)) } } }
            if (c.notes.isNotEmpty()) Section(stringResource(R.string.dir_notes)) { Text(c.notes, style = OdType.body, color = OpendeskTheme.colors.fg) }
            FieldValues(state.fields, c.fields)
            Section(stringResource(R.string.dir_tickets)) {
                if (state.tickets.isEmpty()) Text(stringResource(R.string.dir_no_tickets), color = OpendeskTheme.colors.fg3, style = OdType.footnote)
                state.tickets.forEachIndexed { i, t -> if (i > 0) Hairline(); TicketLine(t) { actions.onOpenTicket(t.id) } }
            }
            if (canWrite) {
                val rows = listOf(
                    Triple(stringResource(R.string.action_edit), Icons.Outlined.Edit, "contact-edit") to actions.onEdit,
                    Triple(stringResource(if (c.blocked) R.string.dir_unblock else R.string.dir_block), Icons.Outlined.Block, "contact-block") to { actions.onBlock(!c.blocked) },
                    Triple(stringResource(R.string.dir_delete), Icons.Outlined.Delete, "contact-delete") to actions.onDelete,
                )
                MenuGroup(null) {
                    MenuItems(rows) { (r, go) -> MenuRow(r.first, icon = r.second, tone = if (r.third == "contact-delete") MenuTone.Danger else MenuTone.Neutral, tag = r.third, onClick = go) }
                }
            }
        }
    }
}

@Composable
private fun TicketLine(t: Ticket, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(vertical = 4.dp).testTag("directory-ticket-${t.id}"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text("#${t.number}", style = OdType.mono(11.5f), color = OpendeskTheme.colors.fg3)
        Text(t.displaySubject, style = OdType.callout, color = OpendeskTheme.colors.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        StatusPill(t.status)
    }
}

@Composable
private fun FieldValues(defs: List<CustomFieldDef>, values: kotlinx.serialization.json.JsonObject) {
    val shown = defs.mapNotNull { d -> (values[d.key] as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }?.let { d to it } }
    shown.forEach { (d, v) -> Section(d.name.ifEmpty { d.key }) { Text(v, style = OdType.body, color = OpendeskTheme.colors.fg) } }
}

@Composable
fun CompanyDetailContent(state: CompanyDetailState, canWrite: Boolean, actions: DetailActions, onBack: (() -> Unit)? = null) {
    val c = state.company
    when {
        state.gone -> DetailScreen("", onBack) { EmptyState(stringResource(R.string.dir_gone_title), stringResource(R.string.dir_gone_body), icon = Icons.Outlined.Group) }
        c == null -> if (state.error != null) DetailScreen("", onBack) { EmptyState(state.error, "", icon = Icons.Outlined.Group) } else Unit
        else -> DetailScreen(c.name, onBack, tag = "company-detail") {
            Hero(c.name, c.id, c.domain.takeIf { it.isNotEmpty() })
            if (canWrite) PhotoRow(actions, c.avatarUrl != null, "company")
            state.notice?.let { ErrorNotice(it) }
            if (c.tags.isNotEmpty()) Section(stringResource(R.string.dir_labels)) { ChipFlow { c.tags.forEach { LabelChip(it.name, tagHue(it.color, it.name)) } } }
            if (c.notes.isNotEmpty()) Section(stringResource(R.string.dir_notes)) { Text(c.notes, style = OdType.body, color = OpendeskTheme.colors.fg) }
            FieldValues(state.fields, c.fields)
            Section(stringResource(R.string.dir_people_of)) {
                state.people.forEachIndexed { i, p ->
                    if (i > 0) Hairline(inset = 38.dp)
                    Row(Modifier.fillMaxWidth().tap { actions.onOpenContact(p.id) }.padding(vertical = 2.dp).testTag("company-person-${p.id}"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Avatar(p.displayName, size = 28.dp, seed = p.id)
                        Text(p.displayName, style = OdType.body, color = OpendeskTheme.colors.fg)
                    }
                }
            }
            if (canWrite) {
                val rows = listOf(
                    Triple(stringResource(R.string.action_edit), Icons.Outlined.Edit, "company-edit") to actions.onEdit,
                    Triple(stringResource(R.string.dir_delete), Icons.Outlined.Delete, "company-delete") to actions.onDelete,
                )
                MenuGroup(null) {
                    MenuItems(rows) { (r, go) -> MenuRow(r.first, icon = r.second, tone = if (r.third == "company-delete") MenuTone.Danger else MenuTone.Neutral, tag = r.third, onClick = go) }
                }
            }
        }
    }
}

/**
 * The edit form of a contact or a company, the body of a sheet (the host wraps it in an `OdSheet`). [values] is the unsent text (held in
 * memory by the app, never saved state); the form reports each change and builds the patch only from what differs from the record.
 */
@Composable
fun EditContent(
    title: String, entityIsContact: Boolean, values: Map<String, String>, fields: List<CustomFieldDef>, labels: List<Tag>, chosenLabels: Set<String>,
    busy: Boolean, notice: String?, onChange: (String, String) -> Unit, onLabel: (String) -> Unit, onSave: () -> Unit, onCancel: () -> Unit,
) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxWidth().testTag("directory-edit")) {
        SheetHeader(title, onClose = onCancel)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
            OdTextField(stringResource(R.string.dir_name), values["name"].orEmpty(), { onChange("name", it) }, FieldKind.Name, Modifier.fillMaxWidth(), tag = "edit-name")
            if (entityIsContact) {
                OdTextField(stringResource(R.string.dir_email), values["email"].orEmpty(), { onChange("email", it) }, FieldKind.Email, Modifier.fillMaxWidth(), tag = "edit-email")
                OdTextField(stringResource(R.string.dir_phone), values["phone"].orEmpty(), { onChange("phone", it) }, FieldKind.Address, Modifier.fillMaxWidth(), tag = "edit-phone")
            } else {
                OdTextField(stringResource(R.string.dir_domain), values["domain"].orEmpty(), { onChange("domain", it) }, FieldKind.Address, Modifier.fillMaxWidth(), tag = "edit-domain")
            }
            OutlinedTextField(values["notes"].orEmpty(), { onChange("notes", it) }, label = { Text(stringResource(R.string.dir_notes)) }, minLines = 2, shape = RoundedCornerShape(OdRadius.Control), modifier = Modifier.fillMaxWidth().testTag("edit-notes"))
            fields.forEach { d ->
                val key = "field:${d.key}"
                val v = values[key].orEmpty()
                when {
                    !editable(d) -> Text("${d.name.ifEmpty { d.key }}: ${v.ifEmpty { "-" }}", style = OdType.footnote, color = c.fg3, modifier = Modifier.testTag("edit-field-readonly-${d.key}"))
                    d.type == "checkbox" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        de.swovo.opendesk.ui.components.SelectBox(v == "true", { onChange(key, if (it) "true" else "false") }, d.name.ifEmpty { d.key }, tag = "edit-field-${d.key}"); Text(d.name.ifEmpty { d.key }, style = OdType.body, color = c.fg)
                    }
                    d.type == "select" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SectionLabel(d.name.ifEmpty { d.key })
                        ChipFlow { d.options.forEach { o -> de.swovo.opendesk.ui.components.Chip(o.label.ifEmpty { o.id }, v == o.id, { onChange(key, if (v == o.id) "" else o.id) }, tag = "edit-field-${d.key}-${o.id}") } }
                    }
                    d.type == "multiselect" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SectionLabel(d.name.ifEmpty { d.key })
                        val chosen = v.split(',').filter { it.isNotBlank() }
                        ChipFlow { d.options.forEach { o -> de.swovo.opendesk.ui.components.Chip(o.label.ifEmpty { o.id }, o.id in chosen, { onChange(key, (if (o.id in chosen) chosen - o.id else chosen + o.id).joinToString(",")) }, tag = "edit-field-${d.key}-${o.id}") } }
                    }
                    else -> OutlinedTextField(
                        v, { onChange(key, it) }, label = { Text(d.name.ifEmpty { d.key } + if (d.type == "date") " (YYYY-MM-DD)" else "") }, singleLine = true, isError = d.key in problems(values, listOf(d)),
                        shape = RoundedCornerShape(OdRadius.Control),
                        // A number is typed on a number keyboard; the app has no spinner.
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = if (d.type == "number") androidx.compose.ui.text.input.KeyboardType.Decimal else androidx.compose.ui.text.input.KeyboardType.Text),
                        modifier = Modifier.fillMaxWidth().testTag("edit-field-${d.key}"),
                    )
                }
            }
            if (labels.isNotEmpty()) ChipFlow { labels.forEach { de.swovo.opendesk.ui.components.Chip(it.name, it.name in chosenLabels, { onLabel(it.name) }, tag = "edit-label-${it.id}") } }
            notice?.let { Notice(it, hue = Hue.Red) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(stringResource(R.string.action_cancel), onCancel, Modifier.weight(1f), tag = "edit-cancel")
                InkButton(stringResource(R.string.action_save), onSave, Modifier.weight(1f), busy = busy, tag = "edit-save")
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
