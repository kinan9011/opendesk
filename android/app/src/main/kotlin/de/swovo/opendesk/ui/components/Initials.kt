package de.swovo.opendesk.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.avatarHue

/** The first letters of a name. A person's picture is never fetched on a record's say-so, so initials are every avatar the directory shows. */
fun initialsOf(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(1).uppercase()
        else -> (parts[0].take(1) + parts.last().take(1)).uppercase()
    }
}

/**
 * The avatar of the iPhone app: initials on a disc washed in a hue taken from a stable seed (the name unless another is given),
 * with a hairline in the same hue. [ring] draws a presence ring (green viewing, amber replying) just outside it.
 */
@Composable
fun Avatar(name: String, modifier: Modifier = Modifier, size: Dp = 36.dp, seed: String = name, hue: Hue = avatarHue(seed), ring: Hue? = null) {
    val ringed = if (ring != null) modifier.size(size + 6.dp).border(BorderStroke(2.dp, ring.solid), CircleShape).padding(3.dp) else modifier
    Box(ringed.size(size).clip(CircleShape).background(hue.soft).border(BorderStroke(1.dp, hue.line), CircleShape), Alignment.Center) {
        Text(initialsOf(name), style = OdType.text(size.value * 0.38f, FontWeight.SemiBold), color = hue.text, maxLines = 1)
    }
}

/** The older name of [Avatar]; the directory and the settings still call it. */
@Composable
fun Initials(name: String, modifier: Modifier = Modifier, size: Dp = 36.dp) = Avatar(name, modifier, size)

/** People looking at or answering a ticket: avatars overlapping by 30%, each ringed in the colour of what it does, with "+N" past [max]. */
@Composable
fun PresenceStack(people: List<Pair<String, Hue>>, modifier: Modifier = Modifier, size: Dp = 20.dp, max: Int = 3) {
    val c = OpendeskTheme.colors
    Row(modifier) {
        people.take(max).forEachIndexed { i, (name, ring) ->
            Box(Modifier.offset(x = -(size * 0.3f) * i).clip(CircleShape).background(c.surface).padding(1.5.dp).background(ring.solid, CircleShape).padding(1.5.dp)) {
                Avatar(name, size = size - 3.dp)
            }
        }
        if (people.size > max) {
            Box(Modifier.offset(x = -(size * 0.3f) * max).size(size).clip(CircleShape).background(c.active), Alignment.Center) {
                Text("+${people.size - max}", style = OdType.mono(10f), color = c.fg2)
            }
        }
    }
}
