package de.swovo.opendesk.core.images

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.CRC32

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImageUploadTest {
    private fun png(w: Int, h: Int): ByteArray = ByteArrayOutputStream().also { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(0x80336699.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    private fun opaqueJpeg(w: Int, h: Int): ByteArray = ByteArrayOutputStream().also { Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    private fun ready(bytes: ByteArray) = ImageUpload.prepare(bytes) as ImageUpload.Outcome.Ready
    private fun reason(bytes: ByteArray) = (ImageUpload.prepare(bytes) as ImageUpload.Outcome.Refused).reason
    private fun size(r: ImageUpload.Outcome.Ready) = BitmapFactory.decodeByteArray(r.bytes, 0, r.bytes.size).let { it.width to it.height }

    @Test fun aWideLogoIsNotCropped() {
        assertEquals("a wide logo keeps its whole width and height", 800 to 200, size(ready(png(800, 200))))
        assertEquals("and a big one is scaled whole", 1024 to 256, size(ready(png(2000, 500))))
    }

    @Test fun aTallLogoIsNotCropped() {
        assertEquals(300 to 900, size(ready(png(300, 900))))
        assertEquals(256 to 1024, size(ready(png(500, 2000))))
    }

    @Test fun theLongSideIsAtMost1024AndASmallPictureIsNotEnlarged() {
        assertEquals(1024 to 683, size(ready(png(3000, 2000))))
        assertEquals(64 to 48, size(ready(png(64, 48))))
    }

    @Test fun alphaStaysPng() {
        val r = ready(png(100, 100))
        assertTrue(r.png)
        assertTrue("PNG signature", r.bytes[0] == 0x89.toByte() && r.bytes[1] == 0x50.toByte() && r.bytes[2] == 0x4E.toByte() && r.bytes[3] == 0x47.toByte())
    }

    @Test fun anOpaqueImageBecomesJpeg() {
        val r = ready(opaqueJpeg(120, 80))
        assertFalse(r.png)
        assertTrue("JPEG start", r.bytes[0] == 0xFF.toByte() && r.bytes[1] == 0xD8.toByte())
    }

    @Test fun anOpaquePictureWithAnAlphaChannelBecomesJpeg() {
        val opaque = ByteArrayOutputStream().also { Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        assertFalse("no pixel is transparent, so a JPEG is enough", ready(opaque).png)
    }

    @Test fun metadataIsDropped() {
        // A JPEG whose APP1 blocks carry a camera and a place (Exif) and an XMP packet: none of it is in what is uploaded.
        val base = opaqueJpeg(64, 64)
        fun app1(payload: String): ByteArray { val p = payload.toByteArray(Charsets.ISO_8859_1); val len = p.size + 2; return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte()) + p }
        val tagged = base.copyOfRange(0, 2) + app1("Exif\u0000\u0000GPS-LATITUDE-52.5-SECRET-MARK") + app1("http://ns.adobe.com/xap/1.0/\u0000<x:xmpmeta>XMP-SECRET-MARK</x:xmpmeta>") + base.copyOfRange(2, base.size)
        val text = String(ready(tagged).bytes, Charsets.ISO_8859_1)
        assertFalse(text.contains("SECRET-MARK")); assertFalse(text.contains("Exif")); assertFalse(text.contains("xmpmeta"))
    }

    @Test fun aNonImageIsRefusedBeforeDecoding() {
        assertEquals(ImageUpload.Reason.NotAnImage, reason("<html><script>alert(1)</script></html>".toByteArray()))
        assertEquals(ImageUpload.Reason.NotAnImage, reason(ByteArray(0)))
        assertEquals(ImageUpload.Reason.NotAnImage, reason("<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()))
    }

    /** A PNG whose header claims [w] x [h] (with a valid checksum) and whose data is nothing: only the header can have been read when it is refused. */
    private fun claiming(w: Int, h: Int): ByteArray {
        val b = png(32, 32)
        fun put(at: Int, v: Int) { b[at] = (v ushr 24).toByte(); b[at + 1] = (v ushr 16).toByte(); b[at + 2] = (v ushr 8).toByte(); b[at + 3] = v.toByte() }
        put(16, w); put(20, h)
        val crc = CRC32().also { it.update(b, 12, 17) }.value.toInt()
        put(29, crc)
        return b
    }

    @Test fun aHugeHeaderIsRefusedBeforeAnyPixelIsDecoded() {
        assertEquals(ImageUpload.Reason.TooLarge, reason(claiming(40000, 40000)))
        assertEquals("above the side bound", ImageUpload.Reason.TooLarge, reason(claiming(ImageUpload.MAX_SIDE_IN + 1, 20)))
        assertEquals("above the pixel bound with every side in range", ImageUpload.Reason.TooLarge, reason(claiming(8000, 8000)))
    }

    @Test fun aTinyPictureAndAnImpossibleBannerAreRefused() {
        assertEquals(ImageUpload.Reason.BadShape, reason(png(10, 10)))
        assertEquals("keeping 16 on the short side would exceed the server's 4096", ImageUpload.Reason.BadShape, reason(png(8000, 20)))
        assertNotNull("a long banner that can keep 16 pixels is kept", ImageUpload.prepare(png(4000, 20)) as? ImageUpload.Outcome.Ready)
    }

    @Test fun fitKeepsTheServersLimits() {
        assertEquals(4000 to 16, ImageUpload.fit(5000, 20, 1024))
        assertNull(ImageUpload.fit(9000, 20, 1024))
        assertEquals(1024 to 512, ImageUpload.fit(4096, 2048, 1024))
    }

    @Test fun theResultCanNeverExceedTheServersLimit() {
        val noise = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        val rnd = java.util.Random(7); noise.setPixels(IntArray(1024 * 1024) { rnd.nextInt() or 0x01000000 }, 0, 1024, 0, 0, 1024, 1024)
        val bytes = ByteArrayOutputStream().also { noise.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        assertTrue(ready(bytes).bytes.size <= ImageUpload.MAX_BYTES)
    }

    @Test fun theReadIsBounded() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.parse("content://de.swovo.opendesk.test/huge")
        var served = 0L
        Shadows.shadowOf(context.contentResolver).registerInputStream(uri, object : InputStream() { override fun read(): Int { served++; return 0x41 }; override fun read(b: ByteArray, o: Int, l: Int): Int { served += l; return l } })
        val out = ImageUpload.prepare(context.contentResolver, uri)
        assertEquals(ImageUpload.Reason.FileTooBig, (out as ImageUpload.Outcome.Refused).reason)
        assertTrue("it stopped reading near the cap, not at the end of an endless file", served < AvatarImage.MAX_READ + 64 * 1024)
    }

    @Test fun everyReasonHasALine() {
        for (r in ImageUpload.Reason.entries) assertTrue(ImageUpload.line(r).isNotBlank() && !ImageUpload.line(r).contains("—"))
    }

    @Test fun theRefusalLinesSayWhatIsActuallyRefused() {
        assertTrue(ImageUpload.line(ImageUpload.Reason.FileTooBig).contains("25 MB"))
        assertTrue(ImageUpload.line(ImageUpload.Reason.TooManyBytes).contains("5 MB"))
        assertTrue("the pixel bound is said too", ImageUpload.line(ImageUpload.Reason.TooLarge).contains("50 million"))
    }

    @Test fun theReadAndTheDecodeNeverRunOnTheCallersThread() = kotlinx.coroutines.runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.parse("content://de.swovo.opendesk.test/small")
        val caller = Thread.currentThread()
        var readOn: Thread? = null
        val bytes = png(40, 40)
        Shadows.shadowOf(context.contentResolver).registerInputStream(uri, object : InputStream() {
            private val inner = bytes.inputStream()
            override fun read(): Int { readOn = Thread.currentThread(); return inner.read() }
            override fun read(b: ByteArray, o: Int, l: Int): Int { readOn = Thread.currentThread(); return inner.read(b, o, l) }
        })
        val out = ImageUpload.prepareAsync(context.contentResolver, uri)
        assertTrue(out is ImageUpload.Outcome.Ready)
        assertNotNull(readOn); assertTrue("the picture was read on another thread", readOn !== caller)
    }
}
