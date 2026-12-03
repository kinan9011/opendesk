package de.swovo.opendesk.ui.reports

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme

class ChartSeries(val name: String, val values: List<Int>, val color: Color)

/** The text a screen reader reads for a chart: the title and, for a short series, every value; for a long one the span, and that the data table lists every value. Never a sum or an average. */
object ChartText {
    fun series(title: String, labels: List<String>, series: List<ChartSeries>): String {
        if (labels.isEmpty()) return "$title: no data"
        if (labels.size > 12) return "$title: ${labels.size} points from ${labels.first()} to ${labels.last()}. The data table lists every value."
        return title + ": " + labels.indices.joinToString("; ") { i -> labels[i] + " " + series.joinToString(", ") { s -> "${s.name} ${s.values.getOrNull(i) ?: 0}" } }
    }

    fun bars(title: String, labels: List<String>, values: List<Int>): String {
        if (labels.isEmpty()) return "$title: no data"
        if (labels.size > 12) return "$title: ${labels.size} bars. The data table lists every value."
        return title + ": " + labels.indices.joinToString("; ") { i -> "${labels[i]} ${values.getOrNull(i) ?: 0}" }
    }
}

/** A chart with its title, its drawing and, one tap away, the same values as a table (the text alternative). */
@Composable
fun ChartCard(title: String, description: String, headers: List<String>, rows: List<List<String>>, modifier: Modifier = Modifier, tag: String = "chart", chart: @Composable () -> Unit) {
    val c = OpendeskTheme.colors
    var showData by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().reportCard().testTag(tag), Arrangement.spacedBy(8.dp)) {
        Text(title, style = OdType.text(15f, FontWeight.SemiBold), color = c.fg)
        Column(Modifier.semantics { contentDescription = description }.testTag("$tag-drawing")) { chart() }
        Chip(stringResource(if (showData) R.string.reports_hide_data else R.string.reports_show_data), showData, { showData = !showData }, tag = "$tag-data-toggle")
        if (showData) ChartTable(headers, rows, Modifier.testTag("$tag-table"))
    }
}

@Composable
fun ChartTable(headers: List<String>, rows: List<List<String>>, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(OdRadius.Control)).border(1.dp, c.line, RoundedCornerShape(OdRadius.Control))) {
        Row(Modifier.fillMaxWidth().background(c.sunken).padding(horizontal = 10.dp, vertical = 6.dp)) { headers.forEach { Text(it, Modifier.weight(1f), style = OdType.text(11.5f, FontWeight.Medium), color = c.fg3) } }
        rows.forEach { row ->
            Hairline()
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) { row.forEachIndexed { i, cell -> Text(cell, Modifier.weight(1f), style = if (i == 0) OdType.callout else OdType.mono(12.5f), color = c.fg) } }
        }
    }
}

/** The card a report figure or chart sits on: sunken grey with a hairline, on the white panel. */
@Composable
fun Modifier.reportCard(): Modifier {
    val c = OpendeskTheme.colors
    val shape = RoundedCornerShape(OdRadius.Card)
    return this.clip(shape).background(c.sunken).border(1.dp, c.line, shape).padding(12.dp)
}

/** Lines over a baseline, one per series, drawn on a Compose Canvas. The scale is for the drawing only; no number is shown here that the API did not send. */
@Composable
fun LineChart(labels: List<String>, series: List<ChartSeries>, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val measurer = rememberTextMeasurer()
    val axis = c.line; val ink = c.fg3
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val top = 8f; val bottom = size.height - 20f; val left = 4f; val right = size.width - 4f
            val max = (series.maxOfOrNull { s -> s.values.maxOrNull() ?: 0 } ?: 0).coerceAtLeast(1)
            drawLine(axis, Offset(left, bottom), Offset(right, bottom), 2f)
            val n = labels.size
            if (n > 0) {
                fun x(i: Int) = if (n == 1) (left + right) / 2 else left + (right - left) * i / (n - 1)
                fun y(v: Int) = bottom - (bottom - top) * v / max
                series.forEach { s ->
                    for (i in 0 until n - 1) drawLine(s.color, Offset(x(i), y(s.values.getOrElse(i) { 0 })), Offset(x(i + 1), y(s.values.getOrElse(i + 1) { 0 })), 4f)
                    if (n <= 31) for (i in 0 until n) drawCircle(s.color, 4f, Offset(x(i), y(s.values.getOrElse(i) { 0 })))
                }
                listOf(0, n - 1).distinct().forEach { i ->
                    val layout = measurer.measure(labels[i], TextStyle(color = ink, fontSize = 10.sp))
                    drawText(layout, topLeft = Offset((x(i) - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width), bottom + 4f))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            series.forEach { s -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { Canvas(Modifier.height(10.dp).padding(top = 3.dp).fillMaxWidth(0.0001f)) { drawCircle(s.color, 5f) }; Text(s.name, style = OdType.mono(11f), color = c.fg2) } }
        }
    }
}

/** Horizontal bars with their labels and values, drawn on a Compose Canvas. */
@Composable
fun BarChart(labels: List<String>, values: List<Int>, color: Color, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val measurer = rememberTextMeasurer()
    val ink = c.fg2; val track = c.sunken
    val rowHeight = 26.dp
    Canvas(modifier.fillMaxWidth().height(rowHeight * labels.size.coerceAtLeast(1))) {
        val rowPx = rowHeight.toPx()
        val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
        val labelWidth = size.width * 0.32f
        labels.forEachIndexed { i, label ->
            val top = i * rowPx
            val l = measurer.measure(label, TextStyle(color = ink, fontSize = 12.sp), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, constraints = androidx.compose.ui.unit.Constraints(maxWidth = labelWidth.toInt().coerceAtLeast(1)))
            drawText(l, topLeft = Offset(0f, top + (rowPx - l.size.height) / 2))
            val barLeft = labelWidth + 8f; val barMax = size.width - barLeft - 36f
            drawRect(track, Offset(barLeft, top + 6f), Size(barMax.coerceAtLeast(1f), rowPx - 12f))
            val v = values.getOrElse(i) { 0 }
            drawRect(color, Offset(barLeft, top + 6f), Size((barMax * v / max).coerceAtLeast(if (v > 0) 3f else 0f), rowPx - 12f))
            val t = measurer.measure(v.toString(), TextStyle(color = ink, fontSize = 11.sp))
            drawText(t, topLeft = Offset(size.width - t.size.width, top + (rowPx - t.size.height) / 2))
        }
    }
}
