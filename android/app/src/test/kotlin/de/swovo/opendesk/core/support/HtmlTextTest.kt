package de.swovo.opendesk.core.support

import org.junit.Assert.assertEquals
import org.junit.Test

class HtmlTextTest {
    @Test fun escapesMarkup() {
        assertEquals("<p>a &lt;script&gt;alert(1)&lt;/script&gt; &amp; &quot;q&quot;</p>", HtmlText.fromPlain("""a <script>alert(1)</script> & "q""""))
    }

    @Test fun makesParagraphsAndBreaks() {
        assertEquals("<p>one<br>two</p><p>three</p>", HtmlText.fromPlain("one\ntwo\n\nthree\n"))
        assertEquals("", HtmlText.fromPlain("  \n "))
        assertEquals("Hi\nthere", HtmlText.toPlain("<p>Hi</p><p>there</p>"))
    }

    @Test fun dropsScriptsWhenReadingBack() {
        assertEquals("ok", HtmlText.toPlain("<script>evil()</script><b>ok</b>"))
    }
}
