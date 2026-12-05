package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.WhatsAppTemplate
import de.swovo.opendesk.core.model.WhatsAppWindow
import de.swovo.opendesk.core.support.WhatsAppTemplates
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.Busy
import de.swovo.opendesk.ui.components.SheetHeader
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** What the reply bar says about a WhatsApp ticket's window: [closesAtMs] is when it closes (null when the customer never wrote or the number is not connected). */
class WhatsAppBarUi(val mode: WhatsAppWindow.Mode, val closesAtMs: Long?)

/** The file chosen for a template's media header: uploading, or uploaded ([attachmentId]). */
class WhatsAppMediaUi(val name: String, val sizeBytes: Long, val uploading: Boolean, val attachmentId: String?)

/**
 * The templates a WhatsApp ticket can send: the approved ones for its number, a form with one field for each placeholder, a preview, and Send once every
 * value is filled. The values go to the server as typed; the preview is only for reading (WhatsApp fills what the customer receives). A template with a media
 * header takes a file through [onChooseMedia], uploaded by the caller ([media]). [templates] is null while they load.
 */
@Composable
fun WhatsAppTemplateContent(
    templates: List<WhatsAppTemplate>?, media: WhatsAppMediaUi?, sending: Boolean, error: String?,
    onPick: (WhatsAppTemplate?) -> Unit, onChooseMedia: () -> Unit, onRemoveMedia: () -> Unit, onSend: (WhatsAppTemplates.Form) -> Unit, onDismiss: () -> Unit,
) {
    var picked by remember { mutableStateOf<WhatsAppTemplate?>(null) }
    var term by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp).testTag("wa-sheet"), Arrangement.spacedBy(10.dp)) {
        SheetHeader(stringResource(R.string.wa_title), modifier = Modifier.padding(horizontal = 0.dp), subtitle = stringResource(R.string.wa_hint))
        val chosen = picked
        if (chosen == null) {
            TemplateList(templates, term, { term = it }) { picked = it; onPick(it) }
            SecondaryButton(stringResource(R.string.action_cancel), onDismiss, Modifier.fillMaxWidth(), tag = "wa-cancel")
        } else {
            TemplateForm(chosen, media, sending, error, onBack = { picked = null; onPick(null) }, onChooseMedia, onRemoveMedia, onSend)
        }
    }
}

@Composable
private fun TemplateList(templates: List<WhatsAppTemplate>?, term: String, onTerm: (String) -> Unit, onPick: (WhatsAppTemplate) -> Unit) {
    val c = OpendeskTheme.colors
    if (templates == null) {
        Row(Modifier.padding(vertical = 12.dp).testTag("wa-loading"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Busy(); Text(stringResource(R.string.wa_loading), style = OdType.callout, color = c.fg3)
        }
        return
    }
    val approved = remember(templates) { WhatsAppTemplates.approved(templates) }
    if (approved.isEmpty()) {
        Text(stringResource(R.string.wa_empty), style = OdType.callout, color = c.fg3, modifier = Modifier.padding(vertical = 12.dp).testTag("wa-empty"))
        return
    }
    val search = stringResource(R.string.wa_search)
    OutlinedTextField(term, onTerm, singleLine = true, placeholder = { Text(search) }, modifier = Modifier.fillMaxWidth().trackTyping().semantics { contentDescription = search }.testTag("wa-template-search"))
    val shown = approved.filter { term.isBlank() || it.name.contains(term.trim(), true) || it.language.contains(term.trim(), true) || it.category.contains(term.trim(), true) }
    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
        for (t in shown) Row(Modifier.fillMaxWidth().tap { onPick(t) }.padding(horizontal = 4.dp, vertical = 4.dp).testTag("wa-template-${t.id}"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Text(t.name, style = OdType.text(15f, FontWeight.Medium), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(t.language, style = OdType.text(12.5f), color = c.fg3)
            if (t.category.isNotBlank()) Text(t.category, style = OdType.text(12.5f), color = c.fg3)
        }
    }
}

@Composable
private fun TemplateForm(
    t: WhatsAppTemplate, media: WhatsAppMediaUi?, sending: Boolean, error: String?,
    onBack: () -> Unit, onChooseMedia: () -> Unit, onRemoveMedia: () -> Unit, onSend: (WhatsAppTemplates.Form) -> Unit,
) {
    val c = OpendeskTheme.colors
    val params = remember(t.id) { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    var headerText by remember(t.id) { mutableStateOf("") }
    val buttonValues = remember(t.id) { androidx.compose.runtime.mutableStateMapOf<Int, String>() }
    val form = WhatsAppTemplates.Form(t, params.toMap(), headerText, buttonValues.toMap(), media?.attachmentId)
    val headerVariable = WhatsAppTemplates.headerVariable(t)
    val mediaKind = WhatsAppTemplates.mediaHeader(t)
    val valueButtons = WhatsAppTemplates.urlButtons(t).filter { it.variable }
    Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t.name, style = OdType.text(15f, FontWeight.SemiBold), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(t.language, style = OdType.text(12.5f), color = c.fg3)
        }
        if (WhatsAppTemplates.headerKind(t) == "TEXT" && t.headerContent.isNotBlank()) {
            Text(WhatsAppTemplates.preview(t.headerContent, headerVariable?.let { mapOf(it to headerText) }.orEmpty()), style = OdType.text(13.5f, FontWeight.SemiBold), color = c.fg2)
        }
        Text(WhatsAppTemplates.preview(t.bodyContent, params.toMap()), style = OdType.callout, color = c.fg2, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("wa-preview"))
        if (t.footerContent.isNotBlank()) Text(t.footerContent, style = OdType.text(12.5f), color = c.fg3)
        Text(stringResource(R.string.wa_preview_note), style = OdType.text(12f), color = c.fg3, modifier = Modifier.testTag("wa-preview-note"))
        if (mediaKind != null) MediaPicker(mediaKind, media, onChooseMedia, onRemoveMedia)
        if (headerVariable != null) {
            val label = stringResource(R.string.wa_header_value, WhatsAppTemplates.tag(headerVariable))
            OutlinedTextField(headerText, { headerText = it }, singleLine = true, label = { Text(label) }, modifier = Modifier.fillMaxWidth().trackTyping().semantics { contentDescription = label }.testTag("wa-header-text"))
        }
        for (p in form.placeholders) {
            val label = WhatsAppTemplates.tag(p)
            OutlinedTextField(params[p].orEmpty(), { params[p] = it }, singleLine = true, label = { Text(label) }, modifier = Modifier.fillMaxWidth().trackTyping().semantics { contentDescription = label }.testTag("wa-param-$p"))
        }
        for (b in valueButtons) {
            val label = stringResource(R.string.wa_button_value, b.text.ifBlank { stringResource(R.string.wa_button_number, b.index + 1) })
            OutlinedTextField(buttonValues[b.index].orEmpty(), { buttonValues[b.index] = it }, singleLine = true, label = { Text(label) }, modifier = Modifier.fillMaxWidth().trackTyping().semantics { contentDescription = label }.testTag("wa-button-${b.index}"))
        }
        error?.let { Text(it, style = OdType.text(13f, FontWeight.Medium), color = c.dangerFg, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("wa-error")) }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(10.dp)) {
            SecondaryButton(stringResource(R.string.wa_back), onBack, Modifier.weight(1f), tag = "wa-back")
            PrimaryButton(stringResource(R.string.wa_send), { if (form.valid) onSend(form) }, Modifier.weight(1f), enabled = form.valid && !sending && media?.uploading != true, busy = sending, tag = "wa-send")
        }
    }
}

@Composable
private fun MediaPicker(kind: String, media: WhatsAppMediaUi?, onChoose: () -> Unit, onRemove: () -> Unit) {
    val c = OpendeskTheme.colors
    val kindName = stringResource(when (kind) { "IMAGE" -> R.string.wa_kind_image; "VIDEO" -> R.string.wa_kind_video; else -> R.string.wa_kind_document })
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.wa_media_header, kindName), style = OdType.text(13f, FontWeight.Medium), color = c.fg2)
        if (media == null) {
            Text(stringResource(R.string.wa_media_hint, (WhatsAppTemplates.mediaLimit(kind) shr 20).toString() + " MB"), style = OdType.text(12f), color = c.fg3)
            SecondaryButton(stringResource(R.string.wa_media_choose), onChoose, tag = "wa-media-choose")
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(media.name, style = OdType.callout, color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("wa-media-name"))
            if (media.uploading) Busy() else {
                val remove = stringResource(R.string.wa_media_remove)
                Box(Modifier.tap(onClick = onRemove).semantics { contentDescription = remove }.testTag("wa-media-remove"), Alignment.Center) {
                    Text(stringResource(R.string.wa_media_remove_short), style = OdType.text(13.5f, FontWeight.SemiBold), color = c.fg, modifier = Modifier.padding(horizontal = 8.dp))
                }
            }
        }
    }
}
