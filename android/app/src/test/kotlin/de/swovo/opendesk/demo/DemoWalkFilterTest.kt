package de.swovo.opendesk.demo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The walks hide only the routes of surfaces the demo hides, and only by whole path segments: a visible route that merely contains the word is still reported. */
class DemoWalkFilterTest {
    private val hidden = DemoWalk.HIDDEN_BACKGROUND

    @Test fun aHiddenSurfacesRoutesAreFilteredByPrefix() {
        for (route in listOf("GET collab", "GET collab/sidebar", "GET ai/config", "GET me/spaces", "GET me/overview", "POST realtime/token")) assertTrue(route, DemoWalk.isHiddenRoute(route, hidden))
    }

    @Test fun aVisibleRouteThatContainsTheWordIsNotHidden() {
        for (route in listOf("GET kb/articles/collab-notes", "GET contacts/main/ai/x", "GET tickets/ai/x", "GET collaborators", "GET me/spaces-other", "GET wiki/pages/me/spaces", "GET captain/config")) assertFalse(route, DemoWalk.isHiddenRoute(route, hidden))
    }
}
