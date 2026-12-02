package de.swovo.opendesk.ui.ticket.email

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailRequestPolicyTest {
    private val api = "https://api.opendesk.sh".toHttpUrl()
    private fun policy(mode: ImageMode) = EmailRequestPolicy(api, mode)
    private fun fetches(mode: ImageMode, url: String, method: String = "GET") = policy(mode).decide(method, url) is RequestVerdict.Fetch

    @Test fun remoteImageBlockedUntilTapped() {
        assertFalse(fetches(ImageMode.OwnOnly, "https://tracker.example/p.gif"))
        assertTrue(fetches(ImageMode.All, "https://tracker.example/p.gif"))
    }

    @Test fun cssUrlHostIsBlockedToo() {
        // A CSS url() is a request like any other: the engine asks, the policy answers by host and mode.
        assertFalse(fetches(ImageMode.OwnOnly, "https://cdn.example/bg.png"))
        assertFalse(fetches(ImageMode.OwnOnly, "https://cdn.example/style.css"))
    }

    @Test fun ownAttachmentLoadsWithoutTheTap() {
        assertTrue(fetches(ImageMode.OwnOnly, "https://api.opendesk.sh/v1/attachments/a1?exp=1&sig=x"))
        assertTrue(fetches(ImageMode.OwnOnly, "https://api.opendesk.sh/v1/collab/attachments/a1?sig=x"))
        assertFalse("not an attachment path", fetches(ImageMode.OwnOnly, "https://api.opendesk.sh/v1/me"))
        assertFalse("another host", fetches(ImageMode.OwnOnly, "https://evil.example/v1/attachments/a1"))
        assertFalse("another port", fetches(ImageMode.OwnOnly, "https://api.opendesk.sh:8443/v1/attachments/a1"))
    }

    @Test fun privateAndLoopbackHostsNeverLoad() {
        for (host in listOf("127.0.0.1", "localhost", "10.0.0.5", "192.168.1.1", "172.16.0.1", "169.254.169.254", "[::1]", "printer.local", "0.0.0.0")) {
            assertFalse(host, fetches(ImageMode.All, "https://$host/x.png"))
        }
    }

    @Test fun onlyHttpsGet() {
        assertFalse(fetches(ImageMode.All, "http://tracker.example/p.gif"))
        assertFalse(fetches(ImageMode.All, "https://tracker.example/p.gif", method = "POST"))
        assertFalse(fetches(ImageMode.All, "ftp://tracker.example/p.gif"))
        assertFalse(fetches(ImageMode.All, "file:///etc/passwd"))
        assertFalse(fetches(ImageMode.All, "content://com.android.contacts/x"))
        assertFalse(fetches(ImageMode.All, "javascript:alert(1)"))
        assertFalse(fetches(ImageMode.All, "https://user:pw@tracker.example/p.gif"))
        assertFalse(fetches(ImageMode.All, "not a url"))
    }

    @Test fun aRedirectFollowsTheSameRules() {
        assertTrue(policy(ImageMode.All).allowsRedirect("https://cdn.example/x.png".toHttpUrl()))
        assertFalse(policy(ImageMode.All).allowsRedirect("https://10.1.1.1/x.png".toHttpUrl()))
        assertFalse(policy(ImageMode.OwnOnly).allowsRedirect("https://cdn.example/x.png".toHttpUrl()))
        assertEquals(RequestVerdict.Block, policy(ImageMode.OwnOnly).decide("GET", "https://cdn.example/x.png"))
    }
}
