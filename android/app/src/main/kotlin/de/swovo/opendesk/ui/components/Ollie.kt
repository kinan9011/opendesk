package de.swovo.opendesk.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.OdWhite
import de.swovo.opendesk.ui.theme.OllieColors
import de.swovo.opendesk.ui.theme.OllieMoods
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.rememberBreath
import de.swovo.opendesk.ui.theme.rememberTurn

/** What Ollie is doing: waiting, working, wanting attention, finished, or switched off. */
enum class OllieMood { Idle, Thinking, Attention, Done, Muted }

/**
 * Ollie, the AI: a violet blob whose gradient slowly turns and whose body breathes (faster while it thinks), with a glossy
 * highlight and two pale eyes that blink every five seconds (`Brand.swift`). Everything holds still when motion is reduced.
 */
@Composable
fun OllieMark(size: Dp = 22.dp, modifier: Modifier = Modifier, mood: OllieMood = OllieMood.Idle) {
    val dark = OpendeskTheme.dark
    val colors: OllieColors = when (mood) {
        OllieMood.Idle, OllieMood.Thinking -> OllieMoods.idle(dark)
        OllieMood.Attention -> OllieMoods.Attention
        OllieMood.Done -> OllieMoods.Done
        OllieMood.Muted -> OllieMoods.muted(dark)
    }
    val turn = rememberTurn(if (mood == OllieMood.Thinking) 1.1f else 8f).value
    val breath = rememberBreath(0.965f, 1.035f, when (mood) { OllieMood.Thinking -> 1.7f; OllieMood.Muted -> 9f; else -> 4.8f }).value
    val blink = rememberTurn(5.2f, "blink").value
    Canvas(modifier.size(size).graphicsLayer { scaleX = breath; scaleY = breath }) {
        val r = this.size.minDimension / 2f
        val mid = center
        rotate(turn * 360f, mid) {
            drawCircle(Brush.sweepGradient(listOf(colors.a, colors.b, colors.c, colors.b, colors.a), mid), r, mid)
        }
        drawCircle(Brush.radialGradient(listOf(OdWhite.copy(alpha = 0.5f), Color.Transparent), Offset(mid.x - r * 0.35f, mid.y - r * 0.45f), r * 0.75f), r, mid)
        val w = r * 0.26f
        val open = if (mood == OllieMood.Done) 0.35f else if (blink > 0.96f) 0.1f else 1f
        val h = r * 0.46f * open
        for (x in floatArrayOf(-0.34f, 0.34f)) drawRoundRect(OdWhite, Offset(mid.x + r * x - w / 2f, mid.y - r * 0.05f - h / 2f), Size(w, h), CornerRadius(w / 2f))
    }
}
