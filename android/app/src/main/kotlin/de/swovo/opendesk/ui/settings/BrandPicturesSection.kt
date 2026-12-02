package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.channels.HelpDomainRules
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.channels.BrandPicturesState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.Busy
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What the pictures and address sections do; each is the store's own call. [pick] opens the system picker for a brand's slot: the answer is bound to the account, workspace, brand and slot it was asked for.
 * [copy] puts a DNS record on the clipboard flagged as sensitive (it is public once published, but it stays out of keyboard suggestions and previews).
 */
class BrandPictureActions(
    val pick: (brandId: String, slot: String) -> Unit,
    val remove: suspend (brandId: String, slot: String) -> String?,
    val setDomain: suspend (brandId: String, typed: String) -> String?,
    val checkDomain: suspend (brandId: String) -> String?,
    val removeDomain: suspend (brandId: String) -> String?,
    val copy: (String) -> Unit,
)

private val SLOTS = listOf("logo" to "Logo", "help_center_logo" to "Help center logo", "help_center_favicon" to "Help center icon")

private fun JsonObject.slotSet(slot: String): Boolean = ((this["images"] as? JsonObject)?.get(slot) as? JsonPrimitive)?.isString == true

/**
 * A brand's pictures and its custom help center address. The pictures' addresses are never opened or drawn: a slot says "Set" or "Not set". The address is the server's state only: "Active" is said for `status == "active"`
 * and nothing else; the DNS records are plain text with a copy button each.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrandPicturesSection(brand: JsonObject, images: BrandPicturesState, domain: BrandPicturesState, actions: BrandPictureActions, formKey: Any) {
    val colors = OpendeskTheme.colors
    val id = brand.text("id")
    val scope = rememberCoroutineScope()
    var notice by remember(formKey, id) { mutableStateOf<String?>(null) }
    var removingSlot by remember(formKey, id) { mutableStateOf<String?>(null) }
    var removingDomain by remember(formKey, id) { mutableStateOf(false) }
    var editing by remember(formKey, id) { mutableStateOf(false) }
    var typed by remember(formKey, id) { mutableStateOf("") }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    val view = HelpDomainRules.view(brand)
    val domainBusy = "domain:$id" in domain.busy
    Text("Pictures", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    notice?.let { ErrorText(it) }
    for ((slot, title) in SLOTS) {
        val set = brand.slotSet(slot)
        val busy = "$id:$slot" in images.busy
        SettingsRow(title, subtitle = if (set) "Set" else "Not set", tag = "brand-image-$id-$slot")
        images.problem["$id:$slot"]?.let { ErrorText(it) }
        if (busy) Busy(Modifier.testTag("brand-image-busy-$id-$slot"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextLink(if (set) "Replace" else "Choose a picture", { if (!busy) actions.pick(id, slot) }, modifier = Modifier.semantics { contentDescription = (if (set) "Replace the " else "Choose the ") + title.lowercase() + " picture" }, tag = "brand-image-pick-$id-$slot")
            if (set) TextLink("Remove", { if (!busy) removingSlot = slot }, modifier = Modifier.semantics { contentDescription = "Remove the " + title.lowercase() + " picture" }, tag = "brand-image-remove-$id-$slot")
        }
    }
    Text("Help center address", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    if (view != null) {
        SettingsRow(PlainText.clean(view.hostname, 80), subtitle = HelpDomainRules.statusTitle(view), tag = "brand-domain-$id")
        Text(HelpDomainRules.statusLine(view), style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = Modifier.testTag("brand-domain-line-$id"))
        if (!HelpDomainRules.active(view)) {
            Text("Add these at your DNS provider", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("brand-domain-records-title-$id"))
            for ((i, r) in view.records.withIndex()) {
                SettingsSection(null) {
                    SettingsRow("${r.type} record", subtitle = if (r.found) "Found" else "Not found yet", tag = "brand-record-$id-$i")
                    SelectionContainer { Text("Name: ${r.name}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("brand-record-name-$id-$i")) }
                    SelectionContainer { Text("Value: ${r.value}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("brand-record-value-$id-$i")) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextLink("Copy the name", { actions.copy(r.name) }, tag = "brand-record-copy-name-$id-$i")
                        TextLink("Copy the value", { actions.copy(r.value) }, tag = "brand-record-copy-value-$id-$i")
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextLink("Check now", { if (!domainBusy) run { actions.checkDomain(id) } }, tag = "brand-domain-check-$id")
            TextLink(if (editing) "Keep this address" else "Change address", { editing = !editing }, tag = "brand-domain-change-$id")
            TextLink("Remove address", { if (!domainBusy) removingDomain = true }, tag = "brand-domain-remove-$id")
        }
        if (domainBusy) Busy(Modifier.testTag("brand-domain-busy-$id"))
    }
    if (view == null || editing) {
        EscapeCloses(editing) { editing = false }
        OdTextField("Address", typed, { typed = it.take(HelpDomainRules.MAX_TYPED) }, FieldKind.Address, placeholder = "help.example.com", tag = "brand-domain-field-$id")
        val problem = typed.takeIf { it.isNotBlank() }?.let { HelpDomainRules.problem(it) }
        problem?.let { ErrorText(it) }
        PrimaryButton("Set address", { run { val r = actions.setDomain(id, typed); if (r == null) { typed = ""; editing = false }; r } }, enabled = typed.isNotBlank() && problem == null, busy = domainBusy, tag = "brand-domain-set-$id")
        if (view == null) Text("Use a subdomain you control, such as help.example.com. Then add the records it shows at your DNS provider.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
    }
    removingSlot?.let { slot ->
        Dialog(onDismissRequest = { removingSlot = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Remove this picture?", listOf("The ${SLOTS.first { it.first == slot }.second.lowercase()} of “${PlainText.clean(brand.text("name"), 40)}”", "It goes back to the default"), "Remove"),
                { scope.launch { val r = actions.remove(id, slot); if (r == SettingsText.BUSY) notice = r else { removingSlot = null; notice = r } } }, { removingSlot = null },
            )
        }
    }
    if (removingDomain) {
        Dialog(onDismissRequest = { removingDomain = false }) {
            ConfirmPlanContent(
                ConfirmPlan("Remove this address?", listOf("The address ${PlainText.clean(view?.hostname.orEmpty(), 80)}", "Your help center is served at its default address again"), "Remove"),
                { scope.launch { val r = actions.removeDomain(id); if (r == SettingsText.BUSY) notice = r else { removingDomain = false; notice = r } } }, { removingDomain = false },
            )
        }
    }
}

/** Opens the system picker for a brand's picture slot: provided by the settings section, which binds the answer to the account, workspace, brand and slot it was asked for. */
val LocalChooseBrandImage = androidx.compose.runtime.staticCompositionLocalOf<(String, String) -> Unit> { { _, _ -> } }
