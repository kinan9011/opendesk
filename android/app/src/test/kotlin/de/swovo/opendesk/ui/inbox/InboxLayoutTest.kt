package de.swovo.opendesk.ui.inbox

import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxLayoutTest {
    private fun layout(w: Float) = inboxLayoutFor(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(w, 900f))

    @Test fun widthClassesPickTheLayout() {
        assertEquals(InboxLayout.Compact, layout(400f)); assertEquals(InboxLayout.Compact, layout(599f))
        assertEquals(InboxLayout.Medium, layout(600f)); assertEquals(InboxLayout.Medium, layout(839f))
        assertEquals(InboxLayout.Expanded, layout(840f)); assertEquals(InboxLayout.Expanded, layout(1280f))
    }

    @Test fun theDetailsSitBesideTheThreadOnlyWhenThereIsRoom() {
        assertFalse(supportingPaneVisible(InboxLayout.Expanded, 639f, false))
        assertTrue(supportingPaneVisible(InboxLayout.Expanded, 640f, false))
        assertFalse("a person can switch them off", supportingPaneVisible(InboxLayout.Expanded, 900f, true))
        assertFalse("medium windows open details as a page", supportingPaneVisible(InboxLayout.Medium, 900f, false))
        assertFalse(supportingPaneVisible(InboxLayout.Compact, 400f, false))
    }

    @Test fun paneWidthsFollowTheLayout() {
        assertEquals(360f, listPaneDp(InboxLayout.Expanded)); assertEquals(320f, listPaneDp(InboxLayout.Medium))
    }
}
