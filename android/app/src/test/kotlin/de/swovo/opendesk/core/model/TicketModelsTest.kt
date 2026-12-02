package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.support.DeepLink
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TicketModelsTest {
    private val ticketJson = """{"id":"t1","number":1234,"subject":"","status":"on_hold","priority":"urgent","severity":"sev2","channel":"chat",
      "mailbox_id":"m1","contact":{"id":"c1","email":"ada@acme.com","name":""},"assignee":{"id":"u1","name":"Grace"},"team_id":"tm1",
      "tags":[{"id":"g1","name":"vip","color":"violet"}],"fields":{"plan":"pro"},"sla":{"policy_id":"p1","breached":true,"first_response_due_at":"2026-01-01T10:00:00Z"},
      "last_message_preview":"Hello","message_count":3,"spam":false,"custom":{"ai_handoff":true},"created_at":"2026-01-01T09:00:00Z","unknown_member":1}"""

    @Test fun aTicketDecodesWithItsNestedShapes() {
        val t = ApiJson.decodeFromString(Ticket.serializer(), ticketJson)
        assertEquals(1234, t.number)
        assertEquals(TicketStatus.OnHold, t.status)
        assertEquals(Priority.Urgent, t.priority)
        assertEquals(Severity.Sev2, t.severity)
        assertEquals(Channel.Chat, t.channel)
        assertEquals("(no subject)", t.displaySubject)
        assertEquals("ada@acme.com", t.contactName)
        assertEquals("Grace", t.assignee?.displayName)
        assertEquals("vip", t.tags.single().name)
        assertTrue(t.sla!!.breached)
        assertTrue(t.aiHandedOff)
        assertEquals(3, t.messageCount)
    }

    @Test fun aSparseTicketAndUnknownEnumsFallBack() {
        val t = ApiJson.decodeFromString(Ticket.serializer(), """{"id":"t2","status":"future","priority":"???","channel":"smoke"}""")
        assertEquals(TicketStatus.Open, t.status)
        assertEquals(Priority.Normal, t.priority)
        assertEquals(Channel.Email, t.channel)
        assertEquals("Unknown", t.contactName)
        assertTrue(t.tags.isEmpty())
        assertFalse(t.aiHandedOff)
        assertNull(t.severity)
    }

    @Test fun statusAndPriorityHelpers() {
        assertTrue(TicketStatus.Solved.isDone && TicketStatus.Closed.isDone)
        assertFalse(TicketStatus.Open.isDone)
        assertTrue(Priority.Urgent.rank > Priority.Low.rank)
        assertEquals("S3", Severity.Sev3.short)
    }

    @Test fun aMessageWithAttachmentsAndAnAiAuthor() {
        val m = ApiJson.decodeFromString(
            Message.serializer(),
            """{"id":"m1","ticket_id":"t1","kind":"note","direction":"inbound","ai":true,"author":{"type":"ai","bot":{"id":"b","name":"Ollie","avatar_url":"x","look_kind":"blob"}},
               "body_html":"<p>Hi</p>","attachments":[{"id":"a1","filename":"x.png","content_type":"image/png","size_bytes":10,"inline":false,"url":"/f/a1"}],
               "to":["a@b.co"],"from_account":{"account_id":"acc","email":"me@x.co","reply_to":"inbox@x.co"}}""",
        )
        assertTrue(m.isNote && m.isInbound)
        assertEquals("Ollie", m.authorName)
        assertTrue(m.attachments.single().isImage)
        assertEquals("inbox@x.co", m.fromAccount?.replyTo)
        assertFalse(m.isLocal)
        assertTrue(ApiJson.decodeFromString(Message.serializer(), """{"id":"tmp-1"}""").isLocal)
    }

    @Test fun aMessageAuthorFallsBackToTheContactThenTheSender() {
        val byContact = ApiJson.decodeFromString(Message.serializer(), """{"id":"m","author":{"type":"contact","contact":{"id":"c","name":"Cy"}}}""")
        assertEquals("Cy", byContact.authorName)
        assertEquals("Fran", ApiJson.decodeFromString(Message.serializer(), """{"id":"m","from_name":"Fran"}""").authorName)
        assertEquals("a@b.co", ApiJson.decodeFromString(Message.serializer(), """{"id":"m","from_email":"a@b.co"}""").authorName)
    }

    @Test fun countsViewsAndTeams() {
        val c = ApiJson.decodeFromString(
            TicketCounts.serializer(),
            """{"unassigned":4,"mine":2,"open":9,"pending":3,"on_hold":1,"solved":7,"spam":5,"views":{"v1":3},"teams":{"tm":{"open":2,"unassigned":1}},
               "my_teams":{"open":6,"unassigned":2},"mailboxes":{"m1":{"unassigned":1,"mine":2,"open":3,"pending":4}}}""",
        )
        assertEquals(4, Folder.Unassigned.count(c))
        assertEquals("pending includes on hold", 4, Folder.Pending.count(c))
        assertNull(Folder.Solved.count(c))
        assertEquals(5, Folder.Spam.count(c))
        assertEquals(3, Folder.Open.count(c, "m1"))
        assertEquals("an inbox with no counts is zero", 0, Folder.Open.count(c, "unknown"))
        assertNull(Folder.Spam.count(c, "m1"))
        assertEquals(3, c.views["v1"])
        assertEquals(6, c.myTeams?.open)
        assertNull(Folder.Mine.count(null))
    }

    @Test fun savedViewsCarryFiltersAndAnIcon() {
        val v = ApiJson.decodeFromString(
            SavedView.serializer(),
            """{"id":"v1","name":"Urgent","shared":true,"position":2,"team_id":"tm","section":"Team","icon":{"kind":"emoji","value":"x"},
               "filters":{"status":["open"],"priority":["urgent"],"team_not":"t2","untagged":true,"fields":[{"key":"plan","op":"is","value":"pro"}]}}""",
        )
        assertEquals(listOf("open"), v.filters?.status)
        assertEquals("t2", v.filters?.teamNot)
        assertEquals(true, v.filters?.untagged)
        assertEquals("plan", v.filters?.fields?.single()?.key)
        assertEquals("emoji", v.icon?.kind)
    }

    @Test fun tagsTeamsAndRepliesDecodeAsLists() {
        val tags = ApiJson.decodeFromString(ListSerializer(Tag.serializer()), """[{"id":"t","name":"vip","applies_to":["ticket"],"archived":false}]""")
        assertEquals("vip", tags.single().ref.name)
        assertEquals(listOf("u1"), ApiJson.decodeFromString(Team.serializer(), """{"id":"tm","name":"Core","member_ids":["u1"]}""").memberIds)
        assertEquals("/hi", ApiJson.decodeFromString(SavedReply.serializer(), """{"id":"r","title":"Hi","shortcut":"/hi","body_html":"<p>x</p>"}""").shortcut)
    }

    @Test fun anActivityNamesItsActor() {
        val a = ApiJson.decodeFromString(Activity.serializer(), """{"id":"a","ticket_id":"t","actor":{"type":"ai"},"type":"assigned","data":{"to":"u"}}""")
        assertTrue(a.isAi)
    }

    // Inbox scope

    @Test fun foldersFilterLoadedTicketsLikeTheServerDoes() {
        fun t(status: String, assignee: String? = null, spam: Boolean = false) =
            ApiJson.decodeFromString(Ticket.serializer(), """{"id":"x","status":"$status","spam":$spam${assignee?.let { ""","assignee":{"id":"$it","name":"n"}""" } ?: ""}}""")
        assertTrue(Folder.Unassigned.contains(t("open"), "me"))
        assertFalse(Folder.Unassigned.contains(t("open", "u1"), "me"))
        assertTrue(Folder.Mine.contains(t("pending", "me"), "me"))
        assertFalse(Folder.Mine.contains(t("pending", "me"), null))
        assertTrue(Folder.Pending.contains(t("on_hold"), "me"))
        assertTrue(Folder.Solved.contains(t("closed"), "me"))
        assertFalse(Folder.Open.contains(t("open", spam = true), "me"))
        assertTrue(Folder.Spam.contains(t("open", spam = true), "me"))
        assertEquals(mapOf("spam" to "true"), Folder.Spam.query)
    }

    @Test fun scopeKeysRoundTripAndBuildWebPaths() {
        for (scope in listOf(InboxScope.FolderOf(Folder.Mine), InboxScope.View("v1"), InboxScope.Team("tm", TeamTab.Open), InboxScope.Mailbox("m1", Folder.Pending))) {
            assertEquals(scope, InboxScope.parse(scope.key))
        }
        assertNull(InboxScope.parse("nonsense"))
        assertNull(InboxScope.parse("folder:nope"))
        assertEquals("/inbox/mine/t1", InboxScope.FolderOf(Folder.Mine).webPath("t1"))
        assertEquals("/teams/tm?tab=open", InboxScope.Team("tm", TeamTab.Open).webPath())
        assertEquals("/teams/tm/t1", InboxScope.Team("tm", TeamTab.Unassigned).webPath("t1"))
        assertEquals("/inbox/open/t1?mailbox=m1", InboxScope.Mailbox("m1", Folder.Open).webPath("t1"))
        assertEquals("/views/v1", InboxScope.View("v1").webPath())
    }

    @Test fun aLinkOpensTheRightScope() {
        assertEquals(InboxScope.FolderOf(Folder.Open), InboxScope.of(DeepLink.parse("/inbox/open")!!))
        assertEquals(InboxScope.Mailbox("m1", Folder.Unassigned), InboxScope.of(DeepLink.parse("/inbox/unassigned?mailbox=m1")!!))
        assertEquals(InboxScope.View("v9"), InboxScope.of(DeepLink.parse("/views/v9/t1")!!))
        assertEquals(InboxScope.Team("tm", TeamTab.Pending), InboxScope.of(DeepLink.parse("/teams/tm?tab=pending")!!))
        assertEquals(InboxScope.FolderOf(Folder.Mine), InboxScope.of(DeepLink.parse("/inbox")!!))
        assertNull(InboxScope.of(DeepLink.Notifications))
    }
}
