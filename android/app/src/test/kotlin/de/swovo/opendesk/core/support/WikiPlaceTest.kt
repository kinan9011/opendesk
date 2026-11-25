package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.stores.ReplyKeys
import de.swovo.opendesk.core.stores.UndoResult
import de.swovo.opendesk.core.stores.undoMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WikiPlaceTest {
    @Test fun aPlaceOfALinkIsParsedAndAnythingElseIsNone() {
        assertEquals(WikiPlace.Trash, WikiPlace.parse("trash")); assertEquals(WikiPlace.Templates, WikiPlace.parse("templates")); assertEquals(WikiPlace.Team("tm1"), WikiPlace.parse("space:tm1"))
        assertEquals(WikiPlace.None, WikiPlace.parse("space:../x")); assertEquals(WikiPlace.None, WikiPlace.parse("space:")); assertEquals(WikiPlace.None, WikiPlace.parse(null)); assertEquals(WikiPlace.None, WikiPlace.parse("graph")); assertEquals(WikiPlace.None, WikiPlace.parse("tags"))
    }
}

class RepairHelpersTest {
    @Test fun aNewRecordsDraftIsBoundToItsWorkspaceAndARecordKeepsItsOwnId() {
        val a = de.swovo.opendesk.core.stores.KnowledgeRecordStore.draftId("new", "w1"); val b = de.swovo.opendesk.core.stores.KnowledgeRecordStore.draftId("new", "w2")
        assertNotEquals("one workspace's new draft is not another's", a, b); assertNotEquals("new", a); assertTrue("a plain id the sealed store accepts", de.swovo.opendesk.core.support.Ids.ok(a))
        assertEquals(a, de.swovo.opendesk.core.stores.KnowledgeRecordStore.draftId("new", "w1")); assertEquals("a1", de.swovo.opendesk.core.stores.KnowledgeRecordStore.draftId("a1", "w1"))
    }

    @Test fun aRetryOfTheSameReplyKeepsItsKeyAndAChangeOrASuccessRenewsIt() {
        var n = 0; val keys = ReplyKeys { "k${n++}" }
        val a = keys.key("t1", "hello"); assertEquals(a, keys.key("t1", "hello")); assertNotEquals("another thread", a, keys.key("t2", "hello")); assertNotEquals("a changed body", a, keys.key("t1", "hello!"))
        val b = keys.key("t1", "hello!"); keys.done("t1"); assertNotEquals("after a success", b, keys.key("t1", "hello!"))
    }

    @Test fun everyUndoOutcomeThatNeedsSayingHasFixedText() {
        assertEquals("parent", undoMessage(UndoResult.NeedsParent, "parent")); assertEquals("nope", undoMessage(UndoResult.Failed("nope"), "parent"))
        assertNull(undoMessage(UndoResult.Restored, "parent")); assertNull(undoMessage(UndoResult.Gone, "parent")); assertNull(undoMessage(UndoResult.Dropped, "parent"))
    }
}
