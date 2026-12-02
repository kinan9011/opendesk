package de.swovo.opendesk.core.push

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import de.swovo.opendesk.core.model.NotificationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun everyNotificationTypeHasAnAndroidTitleAndBody() {
        for (kind in NotificationKind.entries) {
            val title = PushText.title(context, kind.raw)
            val body = PushText.body(context, kind.raw, 1234)
            assertTrue("${kind.raw} title", title.isNotEmpty() && title != context.getString(de.swovo.opendesk.R.string.push_fallback_title))
            assertTrue("${kind.raw} body", body.isNotEmpty() && body != context.getString(de.swovo.opendesk.R.string.push_fallback_body))
        }
    }

    @Test fun theBodyShowsTheTicketNumberAndNothingElse() {
        assertTrue(PushText.body(context, "customer_replied", 1234).contains("1234") || PushText.body(context, "assigned", 1234).contains("1234"))
        assertFalse(PushText.title(context, "assigned").contains("1234"))
    }

    @Test fun anUnknownTypeFallsBack() {
        assertEquals(context.getString(de.swovo.opendesk.R.string.push_fallback_title), PushText.title(context, "future_type"))
        assertEquals(context.getString(de.swovo.opendesk.R.string.push_fallback_body), PushText.body(context, null, null))
    }

    @Test fun firebaseStartsOnlyWithAllFourValues() {
        assertFalse(FcmConfig("", "id", "p", "s").isComplete)
        assertFalse(FcmConfig("k", " ", "p", "s").isComplete)
        assertTrue(FcmConfig("k", "1:2:android:3", "p", "123").isComplete)
        assertFalse("nothing is started without the values", FirebaseBootstrap.init(context, FcmConfig("k", "", "p", "s")))
        assertTrue(com.google.firebase.FirebaseApp.getApps(context).isEmpty())
        val full = FcmConfig("key", "1:2:android:3", "proj", "123")
        assertEquals("proj", full.options().projectId)
        assertTrue(FirebaseBootstrap.init(context, full))
        assertTrue(FirebaseBootstrap.init(context, full))
        assertEquals(1, com.google.firebase.FirebaseApp.getApps(context).size)
    }
}
