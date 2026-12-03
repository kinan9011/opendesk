package de.swovo.opendesk.ui.shell

import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NavLayoutTest {
    private fun layout(widthDp: Float, heightDp: Float = 900f) =
        navLayoutFor(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(widthDp, heightDp))

    @Test
    fun phoneWidthGetsTheBottomBar() {
        assertEquals(NavigationSuiteType.NavigationBar, layout(360f))
        assertEquals(NavigationSuiteType.NavigationBar, layout(400f))
        assertEquals(NavigationSuiteType.NavigationBar, layout(599f))
    }

    @Test
    fun mediumWidthGetsTheRail() {
        assertEquals(NavigationSuiteType.NavigationRail, layout(600f))
        assertEquals(NavigationSuiteType.NavigationRail, layout(700f))
        assertEquals(NavigationSuiteType.NavigationRail, layout(839f))
    }

    @Test
    fun expandedWidthGetsThePermanentDrawer() {
        assertEquals(NavigationSuiteType.NavigationDrawer, layout(840f))
        assertEquals(NavigationSuiteType.NavigationDrawer, layout(1000f))
        assertEquals(NavigationSuiteType.NavigationDrawer, layout(1600f))
    }

    @Test
    fun heightDoesNotChangeTheChoice() {
        assertEquals(NavigationSuiteType.NavigationRail, layout(700f, 300f))
        assertEquals(NavigationSuiteType.NavigationBar, layout(400f, 2000f))
    }

    @Test
    fun theBarCarriesTheIPhonesThreeTabsAndTheRestEverySection() {
        assertEquals(listOf(Section.Inbox, Section.Notifications, Section.Settings), sectionsFor(NavigationSuiteType.NavigationBar))
        assertEquals("a hidden section has no tab", listOf(Section.Inbox, Section.Notifications), sectionsFor(NavigationSuiteType.NavigationBar, setOf(Section.Settings)))
        assertEquals(9, sectionsFor(NavigationSuiteType.NavigationRail).size)
        assertEquals(9, sectionsFor(NavigationSuiteType.NavigationDrawer).size)
        assertEquals("mail is hidden while the workspace has no Collab", 8, sectionsFor(NavigationSuiteType.NavigationRail, setOf(Section.Mail)).size)
        assertEquals("a section the bar has no tab for lights the Inbox tab", Section.Inbox, Section.Wiki.phoneTab)
        assertEquals(Section.Inbox, Section.Mail.phoneTab)
        assertEquals(Section.Settings, Section.Settings.phoneTab)
        assertFalse(Section.Wiki.compact)
    }
}
