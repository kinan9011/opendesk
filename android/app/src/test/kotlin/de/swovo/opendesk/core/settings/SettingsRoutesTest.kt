package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.support.DeepLink
import de.swovo.opendesk.core.support.Destination
import de.swovo.opendesk.core.support.DeepLinkRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsDeepLinkTest {
    @Test fun settingsPathsParse() {
        assertEquals(DeepLink.Settings("ws/members", null), DeepLink.parse("/settings/members"))
        assertEquals(DeepLink.Settings("ws/ai/bots", "b1"), DeepLink.parse("/settings/ai/bots/b1"))
        assertEquals(DeepLink.Settings("ws/workspace", null), DeepLink.parse("/settings/workspace"))
        assertEquals(DeepLink.Settings("me/profile", null), DeepLink.parse("/settings/profile"))
        assertEquals(DeepLink.Settings("me/notifications", null), DeepLink.parse("/settings/notifications"))
        assertEquals(DeepLink.Settings("me/account", null), DeepLink.parse("/settings"))
    }

    @Test fun hostileSettingsLinksAreNotLinks() {
        for (bad in listOf("/settings/nothing", "/settings/teams/a b", "/settings/teams/..", "/settings/members/a/b", "/settings/../members")) assertNull(bad, DeepLink.parse(bad))
    }

    @Test fun anAppLinkOnAKnownHostReachesTheSettings() {
        val target = DeepLink.parse("https://app.opendesk.sh/settings/api-keys", setOf("app.opendesk.sh"))!!
        assertEquals(Destination.Settings("ws/api-keys", null), DeepLinkRouter.resolve(target.link))
        assertNull(DeepLink.parse("https://evil.example/settings/api-keys", setOf("app.opendesk.sh")))
    }
}
