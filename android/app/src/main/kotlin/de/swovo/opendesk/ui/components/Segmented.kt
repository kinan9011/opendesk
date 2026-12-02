package de.swovo.opendesk.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.Feel
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.animateOdDp
import de.swovo.opendesk.ui.theme.rememberHaptics

/** One choice of a [Segmented] control; [dot] draws a small coloured mark before the label (the availability tones). */
class Segment(val label: String, val dot: Hue? = null, val tag: String? = null)

/**
 * The iPhone's segmented control (`AccountSegmented`): a 34 tall grey track and a white thumb that slides to the chosen
 * segment. Each segment is a radio button for a screen reader that says whether it is selected.
 */
@Composable
fun Segmented(options: List<Segment>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val haptics = rememberHaptics()
    // The track is 34 tall, but every segment's touch area is 48: the drawn track sits in the middle of it.
    BoxWithConstraints(modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
        val segment = (maxWidth - 6.dp) / options.size
        val x by animateOdDp(segment * selected, Feel.Snappy, "segment")
        Box(Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(10.dp)).background(c.active.copy(alpha = 0.7f)).padding(3.dp)) {
            Box(
                Modifier.offset(x = x).width(segment).height(28.dp).shadow(1.dp, RoundedCornerShape(7.dp), clip = false)
                    .clip(RoundedCornerShape(7.dp)).background(c.raised).border(BorderStroke(0.5.dp, c.line), RoundedCornerShape(7.dp)),
            )
        }
        Row(Modifier.fillMaxSize().padding(horizontal = 3.dp)) {
            options.forEachIndexed { i, o ->
                val source = remember { MutableInteractionSource() }
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .tapPressed(source, role = Role.RadioButton) { if (i != selected) { haptics.selection(); onSelect(i) } }
                        .semantics { this.selected = i == selected }
                        .then(if (o.tag != null) Modifier.testTag(o.tag) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (o.dot != null) Box(Modifier.size(7.dp).clip(CircleShape).background(o.dot.solid))
                        Text(o.label, style = OdType.text(13.5f, if (i == selected) FontWeight.SemiBold else FontWeight.Medium), color = if (i == selected) c.fg else c.fg3, maxLines = 1)
                    }
                }
            }
        }
    }
}
