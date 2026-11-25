package de.swovo.opendesk.core.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkIdsTest {
    private val hosts = setOf("app.opendesk.sh")
    private fun open(path: String) = DeepLink.parse("opendesk://open?path=" + java.net.URLEncoder.encode(path, "UTF-8"), hosts)

    @Test fun anIdThatCouldClimbOutOfThePathIsRefusedEverywhere() {
        for (path in listOf(
            "/inbox/mine/..", "/inbox/mine/../../v1/me", "/inbox/mine/%2E%2E", "/inbox/mine/a%2F..%2Fv1%2Fme", "/inbox/mine/a%252F..", "/views/../x", "/views/v1/../../me",
            "/teams/a b/t1", "/contacts/..", "/contacts/a%2Fb", "/companies/..", "/mail/inbox/..", "/kb/articles/..", "/kb/changelog/..", "/wiki/..", "/pages/a%2F..",
            "/inbox/mine/" + "x".repeat(65), "/inbox/../x/t1", "/inbox/mine/t.1",
        )) assertNull(path, open(path))
    }

    @Test fun ordinaryIdsStillOpen() {
        for (path in listOf("/inbox/mine/t1", "/inbox/unassigned/3f2b9c1e-aa11-4b22-8c33-0d44e55f6677", "/views/v_1/T-2", "/teams/mine/t1", "/contacts/c1", "/kb/articles/a-1", "/wiki/p1", "/notifications", "/reports", "/inbox/open"))
            assertNotNull(path, open(path))
    }

    @Test fun theAppLinkFormIsCheckedToo() {
        assertNull(DeepLink.parse("https://app.opendesk.sh/inbox/mine/..%2F..%2Fv1%2Fme", hosts))
        assertEquals(DeepLink.Ticket("t1", "/inbox/mine"), DeepLink.parse("https://app.opendesk.sh/inbox/mine/t1", hosts)?.link)
    }

    @Test fun aMailboxFilterIdIsChecked() {
        assertNull(open("/inbox/open?mailbox=../x")); assertNull(open("/inbox/open?mailbox=a%2Fb"))
        assertNotNull(open("/inbox/open?mailbox=m-1"))
    }
}
