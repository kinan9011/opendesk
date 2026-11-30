package de.swovo.opendesk.ui.settings

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QrCodeTest {
    private fun decode(modules: Array<BooleanArray>, scale: Int = 4): String {
        val n = modules.size
        val side = n * scale
        val pixels = IntArray(side * side) { i -> if (modules[(i / side) / scale][(i % side) / scale]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels)))).text
    }

    @Test fun theDrawnMatrixScansBackToTheSameAddress() {
        val url = "otpauth://totp/opendesk:ada%40acme.com?secret=JBSWY3DPEHPK3PXP&issuer=opendesk"
        assertEquals(url, decode(QrMatrix.encode(url)!!))
    }

    @Test fun emptyAndOverLongTextsGiveNoCode() {
        assertNull(QrMatrix.encode(""))
        assertNull(QrMatrix.encode("x".repeat(QrMatrix.MAX_LENGTH + 1)))
        assertTrue(QrMatrix.encode("x".repeat(QrMatrix.MAX_LENGTH)) != null)
    }

    @Test fun theQrNeverLeavesMemory() {
        // No file, bitmap, intent, link or clipboard in the drawing code: the address is turned into booleans and drawn.
        val root = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
        val code = File(root, "kotlin/de/swovo/opendesk/ui/settings/QrCode.kt").readLines().filterNot { it.trim().startsWith("//") || it.trim().startsWith("*") || it.trim().startsWith("/*") }.joinToString("\n")
        for (word in listOf("Bitmap", "File(", "Uri", "Intent", "Clipboard", "toUri", "FileOutputStream", "Log.", "compress")) assertTrue("$word in QrCode.kt", word !in code)
    }
}
