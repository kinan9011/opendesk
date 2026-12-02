package de.swovo.opendesk.core.files

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShareAttachmentTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @Suppress("DEPRECATION")
    private fun chooserTarget(saved: SavedAttachment): Intent {
        val chooser = ShareAttachment.intent(context, saved) { _, _ -> Uri.parse("content://de.swovo.opendesk.files/attachments/a1/x") }
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        return chooser.getParcelableExtra(Intent.EXTRA_INTENT)!!
    }

    @Test fun sendsWithAGrantAndOurTypeNeverView() {
        val saved = SavedAttachment(File("/cache/attachments/a1/page.html"), "page.html", AttachmentPolicy.Safe.Text)
        val send = chooserTarget(saved)
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals("content", send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!.scheme)
        assertNull(send.component); assertTrue(send.clipData != null)
    }

    @Test fun theTypeIsOursNotTheSenders() {
        assertEquals("application/octet-stream", chooserTarget(SavedAttachment(File("x"), "x", AttachmentPolicy.Safe.Binary)).type)
        assertEquals("image/png", chooserTarget(SavedAttachment(File("x"), "x", AttachmentPolicy.Safe.Raster("image/png"))).type)
    }

    @Test fun theProviderIsNotExportedAndOnlyGrantsOneFileAtATime() {
        val info = context.packageManager.getProviderInfo(android.content.ComponentName(context, "androidx.core.content.FileProvider"), 0)
        assertEquals(false, info.exported); assertEquals(true, info.grantUriPermissions)
        assertEquals(context.packageName + ".files", info.authority)
    }
}
