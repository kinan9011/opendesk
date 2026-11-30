package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** A QR code as plain booleans: nothing is written to a file, a bitmap, an intent or the clipboard. */
object QrMatrix {
    const val MAX_LENGTH = 1024

    /** `modules[y][x]` is true for a dark module, with a quiet zone of two; null for an empty or over-long text. */
    fun encode(text: String): Array<BooleanArray>? {
        if (text.isEmpty() || text.length > MAX_LENGTH) return null
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2, EncodeHintType.CHARACTER_SET to "UTF-8")
        val bits = try { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints) } catch (_: Exception) { return null }
        return Array(bits.height) { y -> BooleanArray(bits.width) { x -> bits[x, y] } }
    }
}

/** The setup code for an authenticator app, drawn dark on white whatever the theme (scanners need that). */
@Composable
fun QrCode(text: String, description: String, modifier: Modifier = Modifier) {
    val modules = remember(text) { QrMatrix.encode(text) } ?: return
    Canvas(modifier.aspectRatio(1f).semantics { contentDescription = description }) {
        drawRect(Color.White, size = size)
        val n = modules.size
        val cell = size.width / n
        for (y in 0 until n) for (x in 0 until n) if (modules[y][x]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
    }
}
