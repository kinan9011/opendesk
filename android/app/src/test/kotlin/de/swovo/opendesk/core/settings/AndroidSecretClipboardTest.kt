package de.swovo.opendesk.core.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import de.swovo.opendesk.core.settings.AndroidSecretClipboard.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The adapter that talks to the system clipboard: it clears only a clip it can read and that is the one it made (S3'). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidSecretClipboardTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager get() = context.getSystemService(ClipboardManager::class.java)!!
    private val clipboard = AndroidSecretClipboard(context)

    @Test fun ourOwnClipIsClearedAndWasFlaggedSensitive() {
        clipboard.copy("od_live_SECRET")
        assertEquals("od_live_SECRET", manager.primaryClip!!.getItemAt(0).text.toString())
        assertEquals(true, manager.primaryClipDescription!!.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
        assertEquals(ClearResult.Cleared, clipboard.clearIfOurs())
        assertNull(manager.primaryClip)
    }

    @Test fun aClipThePersonCopiedLaterIsReadableAndLeftAlone() {
        clipboard.copy("od_live_SECRET")
        manager.setPrimaryClip(ClipData.newPlainText("their own", "my shopping list"))
        assertEquals(ClearResult.NotOurs, clipboard.clearIfOurs())
        assertEquals("my shopping list", manager.primaryClip!!.getItemAt(0).text.toString())
        assertNotNull(manager.primaryClip)
    }

    @Test fun aReadableClipWithNoLabelIsNotOurs() {
        clipboard.copy("od_live_SECRET")
        manager.setPrimaryClip(ClipData.newPlainText(null, "123456")) // a clip with no label is somebody else's, not "unreadable"
        assertEquals(ClearResult.NotOurs, clipboard.clearIfOurs())
        assertEquals("123456", manager.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test fun theVerdictTellsUnreadableApartFromReadableAndNotOurs() {
        val ours = AndroidSecretClipboard.LABEL
        assertEquals("no description: no focus (or nothing on it): never cleared blind", Verdict.Unreadable, AndroidSecretClipboard.verdict(false, null, -1, 100))
        assertEquals("readable with no label is somebody else's", Verdict.NotOurs, AndroidSecretClipboard.verdict(true, null, 100, 100))
        assertEquals(Verdict.NotOurs, AndroidSecretClipboard.verdict(true, "their own", 100, 100))
        assertEquals(Verdict.Ours, AndroidSecretClipboard.verdict(true, ours, 100, 100))
        assertEquals("our label but made later is not the clip we copied", Verdict.NotOurs, AndroidSecretClipboard.verdict(true, ours, 250, 100))
        assertEquals("a copy time that could not be read compares the label only", Verdict.Ours, AndroidSecretClipboard.verdict(true, ours, 250, -1))
    }
}
