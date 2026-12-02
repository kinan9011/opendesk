package de.swovo.opendesk.ui.auth

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.OdType

/** The opendesk mark (`ODLogoMark`, `Brand.swift`): three rounded squares and a circle on a 64 unit grid. */
@Composable
fun OdLogoMark(color: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension / 64f
        val side = 26f * s
        val corner = CornerRadius(7f * s)
        for ((x, y) in listOf(4f to 4f, 4f to 34f, 34f to 34f)) {
            drawRoundRect(color, Offset(x * s, y * s), Size(side, side), corner)
        }
        drawOval(color, Offset(34f * s, 4f * s), Size(side, side))
    }
}

/** The mark and "opendesk" beside it (`ODWordmark`); white over a painting. */
@Composable
fun OdWordmark(color: Color, modifier: Modifier = Modifier, size: Float = 22f) {
    Row(modifier.clearAndSetSemantics { contentDescription = "opendesk" }, horizontalArrangement = Arrangement.spacedBy((size * 0.36f).dp), verticalAlignment = Alignment.CenterVertically) {
        OdLogoMark(color, size.dp)
        Text("opendesk", style = OdType.text(size * 0.92f, FontWeight.SemiBold, -0.03f * size / (size * 0.92f)), color = color, maxLines = 1)
    }
}
