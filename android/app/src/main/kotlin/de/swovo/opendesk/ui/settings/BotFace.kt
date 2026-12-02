package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import de.swovo.opendesk.core.settings.botlook.BotLook
import de.swovo.opendesk.core.settings.botlook.BotSurface
import de.swovo.opendesk.core.settings.botlook.ResolvedFill
import de.swovo.opendesk.core.settings.botlook.ResolvingPainter
import de.swovo.opendesk.core.settings.botlook.BotParts
import de.swovo.opendesk.core.settings.botlook.BotScenes
import java.util.concurrent.ConcurrentHashMap

/**
 * A bot's face, drawn on the screen's own canvas from the look: shapes from the parts table, colours from the look. No picture, address or markup is ever loaded or parsed
 * from the server, and a bot with an uploaded picture is drawn as its look (as the server's own renderer does); the look handed in comes from [BotLooks.read], so a hostile
 * stored value is already Ollie's. Still: it does not move, so there is no motion to reduce.
 */
@Composable
fun BotFace(look: BotLook, size: Dp, modifier: Modifier = Modifier, tag: String = "bot-face") {
    val scene = remember(look) { BotScenes.of(look) }
    Canvas(modifier.size(size).testTag(tag)) {
        val scale = this.size.minDimension / 64f
        withTransform({ scale(scale, scale, Offset.Zero) }) { BotScenes.paint(scene, ResolvingPainter(ComposeBotSurface(this))) }
    }
}

/** The parts as parsed paths, each parsed once. */
private object BotPaths {
    private val cache = ConcurrentHashMap<String, Path>()
    fun get(part: String): Path? = cache[part] ?: BotParts.all[part]?.let { d -> PathParser().parsePathString(d).toPath().also { cache[part] = it } }
}

private class ComposeBotSurface(private val scope: DrawScope) : BotSurface {
    private fun color(argb: Long): Color = Color(argb.toInt())

    override fun path(part: String, fill: ResolvedFill, alpha: Float) {
        val path = BotPaths.get(part) ?: return
        when (fill) {
            is ResolvedFill.Solid -> scope.drawPath(path, color(fill.argb), alpha = alpha)
            is ResolvedFill.Radial -> scope.drawPath(path, Brush.radialGradient(listOf(color(fill.from), color(fill.to)), center = Offset(22f, 16f), radius = 50f), alpha = alpha)
        }
    }

    override fun emoji(text: String) {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 31f; textAlign = android.graphics.Paint.Align.CENTER }
        val metrics = paint.fontMetrics
        scope.drawContext.canvas.nativeCanvas.drawText(text, 32f, 33.5f - (metrics.ascent + metrics.descent) / 2f, paint)
    }

    override fun face(a: Float, e: Float, f: Float, block: () -> Unit) {
        scope.withTransform({ translate(e, f); scale(a, a, Offset.Zero) }) { block() }
    }
}
