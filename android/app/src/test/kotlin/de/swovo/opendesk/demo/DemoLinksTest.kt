package de.swovo.opendesk.demo

import androidx.test.core.app.ApplicationProvider
import de.swovo.opendesk.OpendeskApp
import de.swovo.opendesk.ui.ticket.LinkLauncher
import de.swovo.opendesk.ui.ticket.email.LinkAction
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** In the demo no link leaves the app: not to a browser tab, a mail app or a dialer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoLinksTest {
    private val app: OpendeskApp get() = ApplicationProvider.getApplicationContext()

    @Test fun aTappedLinkInTheDemoOpensNothingAndSaysSo() {
        assertEquals(true, app.demo.enter())
        try {
            LinkLauncher.open(app, LinkAction.Tab("https://example.org/page".toHttpUrl()))
            LinkLauncher.open(app, LinkAction.Mail("someone@example.com"))
            LinkLauncher.open(app, LinkAction.Dial("+4930123456"))
            assertNull("no activity was started", shadowOf(app).nextStartedActivity)
            assertEquals("Links are off in the demo.", ShadowToast.getTextOfLatestToast())
        } finally {
            app.demo.exit()
        }
    }

    @Test fun outsideTheDemoALinkStillOpensItsTab() {
        LinkLauncher.open(app, LinkAction.Dial("+4930123456"))
        assertEquals(android.content.Intent.ACTION_DIAL, shadowOf(app).nextStartedActivity?.action)
    }

    @Test fun aRealPushAndARealTokenAreHandledByTheRealContainerWhileTheDemoRuns() {
        val real = app.container
        assertEquals(true, app.demo.enter())
        try {
            assertEquals("the demo is what the window shows", true, app.container.env.isDemo)
            assertEquals("the real container is still the app's own", false, app.realContainer.env.isDemo)
            assertEquals(real, app.realContainer)
        } finally {
            app.demo.exit()
        }
        val root = java.io.File("src/main").takeIf { it.isDirectory } ?: java.io.File("app/src/main")
        for (file in listOf("FcmService.kt", "PushActionReceiver.kt")) {
            val text = java.io.File(root, "kotlin/de/swovo/opendesk/core/push/$file").readText()
            assertEquals("$file must use the real container", true, ".realContainer" in text && ").container" !in text)
        }
    }
}
