package de.swovo.opendesk.core.files

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContentResolverSourceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val source = ContentResolverSource(context.contentResolver)

    @Test fun aFileUriIsNeverOpened() {
        val secret = tmp.newFile("secret.txt").apply { writeText("private") }
        val uri = secret.toURI().toString().replace("file:/", "file:///")
        assertEquals("file", source.name(uri)); assertNull(source.size(uri))
        try { source.open(uri).readBytes(); fail("a file: URI must not open") } catch (_: IOException) { }
    }

    @Test fun otherSchemesAreRefused() {
        for (uri in listOf("http://x/y", "https://x/y", "android.resource://pkg/1", "data:text/plain,hi", "jar:file:///x!/y", "/data/data/x/files/a", "")) {
            try { source.open(uri); fail(uri) } catch (_: IOException) { }
            assertEquals("file", source.name(uri))
        }
    }

    @Test fun aContentUriIsRead() {
        val uri = android.net.Uri.parse("content://de.example.pick/doc/1")
        shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream("hello".toByteArray()))
        assertEquals("hello", source.open(uri.toString()).readBytes().toString(Charsets.UTF_8))
    }
}
