package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.botlook.BotColour
import de.swovo.opendesk.core.settings.botlook.BotFill
import de.swovo.opendesk.core.settings.botlook.BotLook
import de.swovo.opendesk.core.settings.botlook.BotLooks
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme

internal fun botColor(hex: String): Color = if (BotLooks.isHex(hex)) Color(0xFF000000L or hex.substring(1).toLong(16)) else Color.Transparent

private fun words(s: String) = s.replaceFirstChar { it.uppercase() }

/**
 * A bot's look as controls: every choice is from the allow-lists, the colours are the palette's or a typed `#rrggbb` that is checked before it is used, and the preview is the screen's own drawing of
 * the look being edited. Nothing is fetched and nothing is parsed from a server string except through [BotLooks.read]. A picture is set on the web: a bot that has one is drawn as its look here.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BotLookEditor(look: BotLook, onChange: (BotLook) -> Unit, tag: String = "look") {
    val colors = OpendeskTheme.colors
    Text("Look", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    BotFace(look, 72.dp, tag = "$tag-preview")
    if (look.kind == "image") Text("This bot has a picture, which is set on the web. It is drawn here as its look. Pick Face or Emoji to use a drawn look.", style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = Modifier.testTag("$tag-image-note"))
    Group("Style") {
        for ((id, name) in listOf("built" to "Face", "emoji" to "Emoji")) Chip(name, look.kind == id, { onChange(look.copy(kind = id)) }, tag = "$tag-kind-$id")
    }
    if (look.kind == "emoji") EmojiBox(look.emoji, tag) { onChange(look.copy(emoji = it)) }
    Group("Shape") { for (id in BotLooks.SHAPES) Chip(words(id), look.shape == id, { onChange(look.copy(shape = id)) }, tag = "$tag-shape-$id") }
    Group("Eyes") { for (id in BotLooks.EYES) Chip(words(id), look.eyes == id, { onChange(look.copy(eyes = id)) }, tag = "$tag-eyes-$id") }
    Group("Mouth") { for (id in BotLooks.MOUTHS) Chip(words(id), look.mouth == id, { onChange(look.copy(mouth = id)) }, tag = "$tag-mouth-$id") }
    Group("Accessory") { for (id in BotLooks.ACCESSORIES) Chip(words(id), look.accessory == id, { onChange(look.copy(accessory = id)) }, tag = "$tag-accessory-$id") }
    Group("Background") { for (id in BotLooks.BACKGROUNDS) Chip(words(id), look.background == id, { onChange(look.copy(background = id)) }, tag = "$tag-background-$id") }
    Group("Colour") {
        for ((id, name) in listOf("solid" to "Solid", "gradient" to "Gradient")) Chip(name, look.fill.type == id, { onChange(look.copy(fill = look.fill.copy(type = id))) }, tag = "$tag-fill-$id")
    }
    Swatches("Body", BotLooks.PALETTE, { c -> if (look.fill.type == "gradient") c.light == look.fill.color && c.deep == look.fill.to else c.base == look.fill.color }, "$tag-body") { c ->
        onChange(look.copy(fill = if (look.fill.type == "gradient") BotFill("gradient", c.light, c.deep) else BotFill("solid", c.base, c.base)))
    }
    HexBox("Body colour", look.fill.color, "$tag-hex-color") { onChange(look.copy(fill = look.fill.copy(color = it))) }
    if (look.fill.type == "gradient") HexBox("Second colour", look.fill.to, "$tag-hex-to") { onChange(look.copy(fill = look.fill.copy(to = it))) }
    Swatches("Accent", BotLooks.PALETTE, { it.base == look.accent }, "$tag-accent") { c -> onChange(look.copy(accent = c.base)) }
    HexBox("Accent colour", look.accent, "$tag-hex-accent") { onChange(look.copy(accent = it)) }
    Chip("Blush", look.blush, { onChange(look.copy(blush = !look.blush)) }, tag = "$tag-blush")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Text(title, style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(title: String, palette: List<BotColour>, selected: (BotColour) -> Boolean, tag: String, onPick: (BotColour) -> Unit) {
    Text(title, style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (c in palette) {
            val on = selected(c)
            Box(
                Modifier.size(32.dp).background(botColor(c.base), CircleShape).border(BorderStroke(if (on) 3.dp else 1.dp, if (on) OpendeskTheme.colors.fg else OpendeskTheme.colors.lineStrong), CircleShape)
                    .semantics { contentDescription = words(c.name) }.clickable { onPick(c) }.testTag("$tag-${c.name}"),
            )
        }
    }
}

/** A typed colour: used only when it is `#rrggbb`, otherwise the line says so and the look keeps its colour. */
@Composable
private fun HexBox(label: String, current: String, tag: String, onValid: (String) -> Unit) {
    var text by remember(current) { mutableStateOf(current) }
    OdTextField(label, text, { t -> text = t.take(7); if (BotLooks.isHex(text)) onValid(text.lowercase()) }, FieldKind.Name, tag = tag)
    if (!BotLooks.isHex(text)) ErrorText("Use a colour like #7c5cf2.")
}

/** A typed emoji: used only when it is one emoji (the server's rule), otherwise the line says so and the look keeps its emoji. */
@Composable
private fun EmojiBox(current: String, tag: String, onValid: (String) -> Unit) {
    var text by remember(current) { mutableStateOf(current) }
    OdTextField("Emoji", text, { raw -> val t = BotLooks.capEmoji(raw); text = t; if (t.isEmpty() || BotLooks.isEmoji(t)) onValid(t) }, FieldKind.Name, tag = "$tag-emoji")
    if (text.isNotEmpty() && !BotLooks.isEmoji(text)) ErrorText("Use one emoji.")
    if (text.isEmpty()) ErrorText("An emoji look needs an emoji.")
}
