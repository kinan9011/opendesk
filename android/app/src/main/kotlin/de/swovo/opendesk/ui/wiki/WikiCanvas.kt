package de.swovo.opendesk.ui.wiki

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.graphics.toColorInt
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.WikiCanvas
import de.swovo.opendesk.core.model.WikiCanvasNode
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** What a card says, as text: a text card's words (never HTML), a page card's title from the reader's own tree (else "A page you can't see"), a link's title, a file's name, a group's label. */
fun canvasCardText(node: WikiCanvasNode, pageTitle: (String) -> String?, hidden: String): String = when (node.type) {
    "text" -> HtmlText.toPlain(node.html.orEmpty()).take(300)
    "page" -> node.pageId?.let(pageTitle)?.takeIf { it.isNotBlank() } ?: hidden
    "link" -> (node.title ?: node.url).orEmpty().take(200)
    "file" -> node.name.orEmpty().take(200)
    "group" -> node.label.orEmpty().take(200)
    else -> ""
}

private fun tint(color: String?): Color? = when (color) {
    "1" -> Color(0xFFDC2626); "2" -> Color(0xFFEA580C); "3" -> Color(0xFFCA8A04); "4" -> Color(0xFF16A34A); "5" -> Color(0xFF0891B2); "6" -> Color(0xFF9333EA)
    else -> color?.takeIf { Regex("^#[0-9a-fA-F]{6}$").matches(it) }?.let { runCatching { Color(it.toColorInt()) }.getOrNull() }
}

/**
 * A canvas page, read-only: the cards where they sit and the connections between them, drawn on a Compose Canvas that pans and zooms with the
 * fingers. Every card is shown as text; nothing of a card is HTML in a view of its own. The same cards are also listed as text below, so the content
 * does not depend on the drawing (and a screen reader reads the list).
 */
@Composable
fun WikiCanvasView(canvas: WikiCanvas, pageTitle: (String) -> String?, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val hidden = stringResource(R.string.wiki_canvas_page_hidden)
    val measurer = rememberTextMeasurer()
    var showList by remember { mutableStateOf(false) }
    val summary = "Canvas with ${canvas.nodes.size} cards and ${canvas.edges.size} connections"
    Column(modifier.fillMaxWidth().testTag("wiki-canvas"), Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.wiki_canvas_note), style = MaterialTheme.typography.bodySmall, color = c.fg3)
        if (canvas.nodes.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth().height(320.dp)) {
            val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
            val minX = canvas.nodes.minOf { it.x }; val minY = canvas.nodes.minOf { it.y }
            val maxX = canvas.nodes.maxOf { it.x + it.width }; val maxY = canvas.nodes.maxOf { it.y + it.height }
            val fit = minOf(w / (maxX - minX).toFloat().coerceAtLeast(1f), h / (maxY - minY).toFloat().coerceAtLeast(1f)).coerceIn(0.02f, 1f)
            var scale by remember(canvas) { mutableFloatStateOf(fit) }
            var pan by remember(canvas) { mutableStateOf(Offset(-minX.toFloat() * fit, -minY.toFloat() * fit)) }
            val line = c.fg3; val fill = c.surface; val border = c.line; val ink = c.fg
            Canvas(
                Modifier.fillMaxWidth().height(320.dp).semantics { contentDescription = summary }.testTag("wiki-canvas-draw")
                    .pointerInput(canvas) { detectTransformGestures { centroid, p, zoom, _ -> val next = (scale * zoom).coerceIn(0.02f, 4f); pan = (pan + p) + (centroid - pan) * (1f - next / scale); scale = next } },
            ) {
                fun pos(x: Double, y: Double) = Offset(x.toFloat() * scale + pan.x, y.toFloat() * scale + pan.y)
                val byId = canvas.nodes.associateBy { it.id }
                canvas.edges.forEach { e ->
                    val a = byId[e.fromNode] ?: return@forEach; val b = byId[e.toNode] ?: return@forEach
                    val from = pos(a.x + a.width / 2, a.y + a.height / 2); val to = pos(b.x + b.width / 2, b.y + b.height / 2)
                    drawLine(tint(e.color) ?: line, from, to, strokeWidth = 2f)
                    if (e.toEnd == "arrow") {
                        val d = (to - from); val len = d.getDistance().coerceAtLeast(1f); val u = d / len; val n = Offset(-u.y, u.x)
                        val tip = to; val path = Path().apply { moveTo(tip.x, tip.y); lineTo(tip.x - u.x * 14 + n.x * 6, tip.y - u.y * 14 + n.y * 6); lineTo(tip.x - u.x * 14 - n.x * 6, tip.y - u.y * 14 - n.y * 6); close() }
                        drawPath(path, tint(e.color) ?: line)
                    }
                }
                canvas.nodes.forEach { n ->
                    val o = pos(n.x, n.y); val s = Size(n.width.toFloat() * scale, n.height.toFloat() * scale)
                    val accent = tint(n.color)
                    drawRect(if (n.type == "group") (accent ?: border).copy(alpha = 0.12f) else fill, o, s)
                    drawRect(accent ?: border, o, s, style = Stroke(width = 2f))
                    val text = canvasCardText(n, pageTitle, hidden)
                    if (text.isNotEmpty() && s.width > 24f && s.height > 14f) {
                        val layout = measurer.measure(text, TextStyle(color = ink, fontSize = (13f * scale).coerceIn(6f, 20f).sp), overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = (s.width - 8f).toInt().coerceAtLeast(1), maxHeight = (s.height - 8f).toInt().coerceAtLeast(1)))
                        drawText(layout, topLeft = o + Offset(4f, 4f))
                    }
                }
            }
        }
        Chip(stringResource(if (showList) R.string.reports_hide_data else R.string.reports_show_data), showList, { showList = !showList }, tag = "wiki-canvas-list-toggle")
        if (showList || canvas.nodes.isEmpty()) canvas.nodes.forEach { n -> canvasCardText(n, pageTitle, hidden).takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp)) } }
    }
}
