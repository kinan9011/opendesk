package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.serialization.json.booleanOrNull
import de.swovo.opendesk.core.settings.spec.at
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.settings.FileTypes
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
import de.swovo.opendesk.core.stores.settings.channels.BrandPicturesState
import de.swovo.opendesk.core.stores.settings.channels.ChannelSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What the Brands and widgets page may do; each is the store's own call. [copy] puts the install snippet on the plain clipboard (it is a public key, not a secret). */
class BrandWidgetActions(
    val brands: ListActions,
    val widgets: ListActions,
    val makeDefault: suspend (String) -> String?,
    val deleteBrand: suspend (String) -> String?,
    val createWidget: suspend (name: String, brandId: String, teamId: String?) -> String?,
    val rotateSecret: suspend (String) -> String?,
    val copy: (String) -> Unit,
    /** The instance's own web page: images, a custom help center domain, the portal sign-in, topics and the look of the widget that is not here. */
    val onWeb: () -> Unit,
)

private sealed interface Ask {
    data class DeleteBrand(val brand: JsonObject) : Ask
    data class DeleteWidget(val widget: JsonObject) : Ask
    data class Rotate(val widget: JsonObject) : Ask
}

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.count(key: String): Int = number(key) ?: 0

/**
 * Brands and their chat widgets. A brand's name, address, colour, language and help center switch, its three pictures and its custom help center address are here; the portal sign-in is on the web.
 * A widget is made from a name, a brand and a team; its settings are edited after, and its install snippet is the server's own text. Rotating its secret asks
 * first (the old one stops working at once) and shows the new one once, on the secure overlay. [formKey] is the store: a form is dropped when the store is another one.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrandsPage(
    brands: SpecListState,
    widgets: SpecListState,
    teams: List<Pair<String, String>>,
    canWrite: Boolean,
    actions: BrandWidgetActions,
    formKey: Any,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    pictures: BrandPictureActions? = null,
    imageState: BrandPicturesState = BrandPicturesState(),
    domainState: BrandPicturesState = BrandPicturesState(),
) {
    val scope = rememberCoroutineScope()
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var picturesFor by remember(formKey) { mutableStateOf<String?>(null) }
    EscapeCloses(picturesFor != null) { picturesFor = null }
    var asking by remember(formKey) { mutableStateOf<Ask?>(null) }
    var newWidgetFor by remember(formKey) { mutableStateOf<String?>(null) }
    EscapeCloses(brands.open != null) { actions.brands.close() }
    EscapeCloses(widgets.open != null) { actions.widgets.close() }
    EscapeCloses(newWidgetFor != null) { newWidgetFor = null }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    val brandChoices = brands.items.map { it.text("id") to PlainText.clean(it.text("name"), 40) }
    SettingsPageScaffold("Brands and widgets", modifier, onBack) {
        (notice ?: brands.error ?: widgets.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the brands and widgets. Changing them is for admins.")
        if (canWrite && brands.open == null) SecondaryButton("New brand", { actions.brands.open(null) }, tag = "brand-new")
        if (canWrite) SettingsRow("Portal sign-in", subtitle = "Set the sign-in of a brand's help center on the web.", tag = "brands-web", onClick = actions.onWeb)
        brands.open?.let { open ->
            key(formKey) { SpecForm(ChannelSpecs.brandPage, open, canWrite, if (open.id == null) "New brand" else "Edit brand", "brand-form", actions.brands.save, actions.brands.close) }
        }
        widgets.open?.let { open ->
            key(formKey) {
                SpecForm(
                    ChannelSpecs.widgetPage, open, canWrite, "Edit widget", "widget-form", actions.widgets.save, actions.widgets.close,
                    extras = SpecFormExtras(
                        choices = mapOf("brand_id" to brandChoices, "team_id" to teams, "settings.attachment_types" to FileTypes.all.map { it.id to FileTypes.title(it.id) }),
                        custom = mapOf("settings.topics" to { v, change, _, _ -> TopicsEditor(v, change, teams, "widget-topics") }),
                        // The file types matter only while files are allowed: what is typed so far, else what is stored.
                        hidden = mapOf("settings.attachment_types" to { edited, seed -> !((edited["settings.attachments"] as? FieldValue.Flag)?.value ?: ((seed.at("settings.attachments") as? JsonPrimitive)?.booleanOrNull == true)) }),
                    ),
                )
            }
            InstallSection(open.seed, actions.copy)
        }
        newWidgetFor?.let { brandId -> key(formKey) { NewWidgetForm(brandId, teams, { name, team -> actions.createWidget(name, brandId, team).also { if (it == null) newWidgetFor = null } }, { newWidgetFor = null }) } }
        if (brands.loaded && brands.items.isEmpty() && brands.open == null && brands.error == null) Text("No brands yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("brands-empty"))
        for (b in brands.items) {
            val id = b.text("id")
            val isDefault = b.flag("is_default")
            val mine = widgets.items.filter { it.text("brand_id") == id }
            SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(b.text("name"), 60), tag = "brand-$id",
                    subtitle = listOfNotNull(if (isDefault) "Default" else null, PlainText.clean(b.obj("help_center")?.text("url"), 80).takeIf { it.isNotEmpty() }, "${b.count("mailbox_count")} mailboxes", "${b.count("widget_count")} widgets").joinToString(" · "),
                )
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Edit", { actions.brands.open(id) }, tag = "brand-edit-$id")
                    if (!isDefault) TextLink("Make default", { run { actions.makeDefault(id) } }, tag = "brand-default-$id")
                    TextLink("New widget", { newWidgetFor = id }, tag = "brand-widget-new-$id")
                    if (!isDefault && b.count("mailbox_count") == 0) TextLink("Delete", { asking = Ask.DeleteBrand(b) }, tag = "brand-delete-$id")
                    if (pictures != null) TextLink(if (picturesFor == id) "Hide pictures and address" else "Pictures and address", { picturesFor = if (picturesFor == id) null else id }, tag = "brand-pictures-$id")
                }
                if (canWrite && pictures != null && picturesFor == id) BrandPicturesSection(b, imageState, domainState, pictures, formKey)
                if (canWrite && !isDefault && b.count("mailbox_count") > 0) Text("Move its mailboxes to another brand first to delete it.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("brand-inuse-$id"))
                for (w in mine) {
                    val wid = w.text("id")
                    SettingsRow(
                        PlainText.clean(w.text("name"), 60), tag = "widget-$wid",
                        subtitle = listOfNotNull(PlainText.clean(w.text("key"), 40), if (w.obj("settings")?.flag("enabled") == false) "Chat is off" else null).joinToString(" · "),
                    )
                    if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextLink("Edit widget", { actions.widgets.open(wid) }, tag = "widget-edit-$wid")
                        TextLink("Rotate secret", { asking = Ask.Rotate(w) }, tag = "widget-rotate-$wid")
                        TextLink("Delete widget", { asking = Ask.DeleteWidget(w) }, tag = "widget-delete-$wid")
                    }
                }
            }
        }
    }
    asking?.let { ask ->
        Dialog(onDismissRequest = { asking = null }) {
            when (ask) {
                is Ask.DeleteBrand -> ConfirmPlanContent(
                    ConfirmPlan("Delete this brand?", listOf("The brand “${PlainText.clean(ask.brand.text("name"), 40)}”", "Its ${ask.brand.count("widget_count")} chat widgets, which stop showing on your sites", "Its tickets move to the default brand"), "Delete"),
                    { asking = null; run { actions.deleteBrand(ask.brand.text("id")) } }, { asking = null },
                )
                is Ask.DeleteWidget -> ConfirmPlanContent(
                    ConfirmPlan("Delete this widget?", listOf("The widget “${PlainText.clean(ask.widget.text("name"), 40)}”", "Its visitors' sessions, which end at once"), "Delete"),
                    { asking = null; run { actions.widgets.delete(ask.widget.text("id")) } }, { asking = null },
                )
                is Ask.Rotate -> ConfirmPlanContent(
                    ConfirmPlan("Rotate the secret?", listOf("The current secret of “${PlainText.clean(ask.widget.text("name"), 40)}” stops verifying signed-in visitors at once", "You will see the new secret once. Copy it before you close it."), "Rotate"),
                    { asking = null; run { actions.rotateSecret(ask.widget.text("id")) } }, { asking = null },
                )
            }
        }
    }
}

/** The server's install tag, as text: nothing is built here, and nothing is rendered as markup. A public key, so it is copied to the plain clipboard. */
@Composable
private fun InstallSection(widget: JsonObject, copy: (String) -> Unit) {
    val snippet = widget.obj("install")?.text("snippet").orEmpty()
    if (snippet.isEmpty()) return
    SettingsSection("Install", footer = "Paste this on every page where the chat should show.") {
        SelectionContainer { Text(PlainText.clean(snippet, 600), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("widget-snippet")) }
        TextLink("Copy the snippet", { copy(snippet) }, tag = "widget-snippet-copy")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewWidgetForm(brandId: String, teams: List<Pair<String, String>>, onCreate: suspend (String, String?) -> String?, onCancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    val submit = rememberSubmit()
    var name by remember { mutableStateOf("") }
    var team by remember { mutableStateOf<String?>(null) }
    SettingsSection("New widget") {
        OdTextField("Name", name, { name = it.take(60) }, FieldKind.Name, tag = "widget-new-name")
        if (teams.isNotEmpty()) {
            Text("Team (new chats go to it)", style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("None", team == null, { team = null }, tag = "widget-new-team-none")
                for ((id, label) in teams) Chip(PlainText.clean(label, 30), id == team, { team = id }, tag = "widget-new-team-$id")
            }
        }
        submit.error?.let { ErrorText(it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PrimaryButton("Create", { scope.launch { submit.run { onCreate(name, team)?.let { throw UiMessage(it) } } } }, enabled = name.isNotBlank(), busy = submit.busy, tag = "widget-new-create")
            TextLink("Cancel", onCancel, tag = "widget-new-cancel")
        }
    }
}
