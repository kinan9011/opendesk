package de.swovo.opendesk.core.settings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import de.swovo.opendesk.core.images.AvatarImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AvatarImageTest {
    private fun png(w: Int, h: Int): ByteArray = ByteArrayOutputStream().also { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    private fun prepare(bytes: ByteArray) = AvatarImage.prepare(bytes)

    @Test fun aWidePhotoBecomesACenteredSquareOfAtMost512() {
        val out = prepare(png(1000, 600))
        assertNotNull(out)
        val decoded = BitmapFactory.decodeByteArray(out, 0, out!!.size)
        assertEquals(512, decoded.width)
        assertEquals(512, decoded.height)
    }

    @Test fun aSmallPhotoIsNotEnlarged() {
        val out = prepare(png(200, 300))!!
        val decoded = BitmapFactory.decodeByteArray(out, 0, out.size)
        assertEquals(200, decoded.width); assertEquals(200, decoded.height)
    }

    @Test fun oversizeDimensionsAreRefusedBeforeDecoding() {
        assertNull(prepare(png(AvatarImage.MAX_SIDE_IN + 1, 10)))
    }

    @Test fun somethingThatIsNotAnImageIsRefused() {
        assertNull(prepare("<html><script>alert(1)</script></html>".toByteArray()))
        assertNull(prepare(ByteArray(0)))
    }

    @Test fun theMagicBytesOfTheAcceptedTypesPassAndNothingElseDoes() {
        assertTrue(AvatarImage.looksLikeAnImage(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, 0)))
        assertTrue(AvatarImage.looksLikeAnImage(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0)))
        assertTrue(AvatarImage.looksLikeAnImage("GIF89a....".toByteArray()))
        assertTrue(AvatarImage.looksLikeAnImage("RIFF....WEBP....".toByteArray()))
        for (bad in listOf("<svg xmlns='http://www.w3.org/2000/svg'/>", "<html>", "MZ\u0090\u0000", "%PDF-1.7", "")) assertTrue(bad, !AvatarImage.looksLikeAnImage(bad.toByteArray()))
    }

    @Test fun theOutputIsAFreshJpegWithNoExifOrOriginalBytes() {
        val out = prepare(png(300, 300))!!
        assertTrue("JPEG start", out[0] == 0xFF.toByte() && out[1] == 0xD8.toByte())
        assertTrue(!String(out, Charsets.ISO_8859_1).contains("Exif"))
        assertTrue(out.size <= AvatarImage.MAX_BYTES)
    }
}
