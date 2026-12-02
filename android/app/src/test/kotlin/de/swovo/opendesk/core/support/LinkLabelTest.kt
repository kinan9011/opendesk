package de.swovo.opendesk.core.support

import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.ui.ticket.email.LinkPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkLabelTest {
    private fun host(label: String, target: String) = LinkLabel.realHostIfMisleading(label, LinkPolicy.decide(target))

    @Test fun aLabelThatReadsAsAnotherSiteShowsTheRealHost() {
        assertEquals("evil.example", host("docs.opendesk.sh", "https://evil.example/login"))
        assertEquals("evil.example", host("https://opendesk.sh/help", "https://evil.example/"))
        assertEquals("evil.example", host("opendesk.sh", "https://evil.example"))
        // A subdomain of the shown site is another host and is said too.
        assertEquals("a.opendesk.sh", host("opendesk.sh", "https://a.opendesk.sh/x"))
    }

    @Test fun anHonestOrPlainLabelOpensAtOnce() {
        assertNull(host("docs.opendesk.sh", "https://docs.opendesk.sh/x"))
        assertNull(host("https://www.opendesk.sh/a", "https://opendesk.sh/b"))
        assertNull(host("the refund policy", "https://evil.example/"))
        assertNull(host("Read more", "https://evil.example/"))
        assertNull(host("v1.2", "https://evil.example/"))
        // Only a web link has a host to compare; a refused link has nothing to open.
        assertNull(LinkLabel.realHostIfMisleading("a.example", LinkAction.Refuse))
        assertNull(host("a.example", "mailto:a@example.org"))
    }

    @Test fun aTapAsksOnlyWhenTheLabelMisleads() {
        val asked = mutableListOf<String>(); val opened = mutableListOf<LinkAction>()
        val bad = LinkPolicy.decide("https://evil.example/"); val good = LinkPolicy.decide("https://docs.opendesk.sh/")
        LinkLabel.tap("docs.opendesk.sh", bad, { _, h -> asked += h }, { opened += it })
        assertEquals(listOf("evil.example"), asked); assertEquals(emptyList<LinkAction>(), opened)
        LinkLabel.tap("docs.opendesk.sh", good, { _, h -> asked += h }, { opened += it })
        assertEquals(listOf(good), opened)
    }
}
