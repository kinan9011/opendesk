package de.swovo.opendesk.demo

import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import de.swovo.opendesk.OpendeskApp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The container that was told the app came to the foreground is the one told it went away, even when the window's container changed in between (entering the demo recreates the window). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = OpendeskApp::class)
class ForegroundFollowsItsContainerTest {
    @Test fun theRealContainerGetsItsOwnBackgroundWhenTheDemoIsEnteredWhileTheAppIsOpen() {
        val app = ApplicationProvider.getApplicationContext<OpendeskApp>()
        val real = app.realContainer
        val first = Robolectric.buildActivity(ComponentActivity::class.java).create().start()
        assertEquals("the real container is in front", true, real.chatAlerts.active)
        app.demo.enter()
        val demo = app.container
        demo.chatAlerts.active = false  // a container starts "active"; stand for a demo that has not been in front yet
        first.stop()
        assertEquals("the real container, which was told it came forward, is told it went away", false, real.chatAlerts.active)
        val second = Robolectric.buildActivity(ComponentActivity::class.java).create().start()
        assertEquals("the demo, which the new window shows, is told it came forward", true, demo.chatAlerts.active)
        assertEquals("the real container stays away", false, real.chatAlerts.active)
        second.stop()
        assertEquals(false, demo.chatAlerts.active)
        app.demo.exit()
    }
}
