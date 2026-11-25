package de.swovo.opendesk.ui.ticket.email

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkPolicyTest {
    @Test fun httpsOpensInACustomTab() {
        assertEquals(LinkAction.Tab("https://example.com/a?b=1#c".toHttpUrl()), LinkPolicy.decide(" https://example.com/a?b=1#c "))
    }

    @Test fun userInfoRefused() {
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("https://paypal.com@evil.example/"))
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("https://user:pw@example.com/"))
    }

    @Test fun javascriptIntentFileContentRefused() {
        for (link in listOf(
            "javascript:alert(1)", "intent://x#Intent;scheme=https;package=com.evil;end", "file:///sdcard/x", "content://media/external/images",
            "http://example.com", "data:text/html,<b>x</b>", "blob:https://example.com/1", "market://details?id=x", "android-app://com.evil",
            "sms:+49123?body=hi", "ftp://example.com", "about:blank", "//example.com", "example.com", "", "   ", "https://",
        )) assertEquals(link, LinkAction.Refuse, LinkPolicy.decide(link))
    }

    @Test fun caseTrickRefused() {
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("JaVaScRiPt:alert(1)"))
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("HTTP://example.com"))
        assertEquals(LinkAction.Tab("https://example.com/".toHttpUrl()), LinkPolicy.decide("HTTPS://example.com"))
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("java\nscript:alert(1)"))
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("https://example.com/\u0000"))
    }

    @Test fun intentSchemeCannotSmuggleAnExtra() {
        // An https link that spells an intent fragment is still just a page in a tab: the action carries the URL and nothing else.
        val action = LinkPolicy.decide("https://example.com/#Intent;package=com.evil;S.extra=x;end")
        assertEquals(true, action is LinkAction.Tab)
    }

    @Test fun mailtoKeepsTheAddressOnly() {
        assertEquals(LinkAction.Mail("ada@acme.com"), LinkPolicy.decide("mailto:ada@acme.com?subject=x&body=http://evil&cc=boss@acme.com"))
        assertEquals(LinkAction.Mail("ada+tag@acme.com"), LinkPolicy.decide("mailto:ada%2Btag@acme.com"))
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("mailto:"))
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("mailto:a@b.c,d@e.f"))
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("mailto:not-an-address"))
    }

    @Test fun telKeepsDigitsOnly() {
        assertEquals(LinkAction.Dial("+4930123456"), LinkPolicy.decide("tel:+49 (30) 123-456"))
        assertEquals(LinkAction.Dial("0301234"), LinkPolicy.decide("tel:030-1234;ext=1"))
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("tel:12"))
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("tel:abc"))
        assertEquals(LinkAction.Refuse, LinkPolicy.decide("tel:1+2345"))
    }

    @Test fun mailtoCannotSmuggleAParameterThroughEncoding() {
        for (bad in listOf(
            "mailto:a%3Fbcc%3Dattacker@evil.co", "mailto:a%253Fbcc%253Dattacker@evil.co", "mailto:a%26bcc%3Dx@evil.co", "mailto:a%3Dx@evil.co",
            "mailto:a%23x@evil.co", "mailto:a%2Fb@evil.co", "mailto:a%25@evil.co", "mailto:a@evil.co%3Fbcc%3Dx@y.co", "mailto:a@b.co%0Abcc:x@y.co",
            "mailto:a=b@evil.co", "mailto:a&b@evil.co", "mailto:a#b@evil.co", "mailto:a/b@evil.co", "mailto:a%b@evil.co",
        )) assertEquals(bad, LinkAction.Refuse, LinkPolicy.decide(bad))
    }

    @Test fun mailtoLiteralQueryIsDroppedAndValidAddressesStay() {
        assertEquals(LinkAction.Mail("ada@acme.com"), LinkPolicy.decide("mailto:ada@acme.com?cc=boss@acme.com&bcc=x@y.co"))
        assertEquals(LinkAction.Mail("ada+tag@acme.com"), LinkPolicy.decide("mailto:ada%2Btag@acme.com"))
        assertEquals(LinkAction.Mail("a.b_c-d@sub.acme.co.uk"), LinkPolicy.decide("MAILTO:a.b_c-d@sub.acme.co.uk"))
    }
}
