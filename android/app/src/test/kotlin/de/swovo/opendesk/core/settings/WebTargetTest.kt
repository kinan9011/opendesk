package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.ui.ticket.email.LinkAction
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebTargetTest {
    private val cloud = Instance.CLOUD
    private val own = Instance(appOrigin = "https://help.acme.com".toHttpUrl(), apiUrl = "https://help.acme.com".toHttpUrl())

    @Test fun onlyTheInstancesOwnOriginAndACatalogPath() {
        val action = WebTarget.settings(cloud, SettingsPage.EmailDesign) as LinkAction.Tab
        assertEquals("https://app.opendesk.sh/settings/email-design", action.url.toString())
        val mine = WebTarget.settings(own, SettingsPage.Billing) as LinkAction.Tab
        assertEquals("help.acme.com", mine.url.host)
        assertEquals("/settings/billing", mine.url.encodedPath)
        val record = WebTarget.settings(own, SettingsPage.Bots, "b-1") as LinkAction.Tab
        assertEquals("/settings/ai/bots/b-1", record.url.encodedPath)
    }

    @Test fun hostileIdsAndPathsAreRefused() {
        for (id in listOf("..", "a/b", "a b", "a?x=1", "a#f", "", "x".repeat(65))) assertEquals(id, LinkAction.Refuse, WebTarget.settings(cloud, SettingsPage.Teams, id))
        for (path in listOf("", "../settings", "settings//x", "Settings/x", "settings/x?y", "a/b/c/d/e", "settings/%2e%2e", "https://evil.example/x", "settings/a b")) assertEquals(path, LinkAction.Refuse, WebTarget.path(cloud, path))
    }

    @Test fun anInsecureInstanceGetsNoTab() {
        val http = Instance(appOrigin = "http://localhost:3000".toHttpUrl(), apiUrl = "http://localhost:8080".toHttpUrl())
        assertEquals(LinkAction.Refuse, WebTarget.settings(http, SettingsPage.General))
        assertTrue(WebTarget.path(cloud, "settings/profile") is LinkAction.Tab)
    }
}
