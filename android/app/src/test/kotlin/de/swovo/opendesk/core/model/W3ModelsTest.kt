package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.net.ApiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CollabModelsTest {
    private fun <T> dec(s: kotlinx.serialization.KSerializer<T>, json: String) = ApiJson.decodeFromString(s, json)

    @Test fun accountWithIdentitiesAndAudience() {
        val a = dec(MailAccount.serializer(), """{"id":"a1","provider":"google","email":"Me@X.co","visibility":"shared","shared_with":{"everyone":true},"handling_enabled":true,
          "identities":[{"email":"Sales@x.co","can_send":true}],"categories":{"enabled":true,"categories":[{"key":"primary"},{"key":"promos","name":"Promos"}]},"future":1}""")
        assertEquals(MailProvider.Google, a.provider); assertFalse(a.isPrivate); assertTrue(a.handles); assertTrue(a.sharedWith.everyone)
        assertEquals(setOf("me@x.co", "sales@x.co"), a.addresses); assertEquals(2, a.inboxCategories.size)
    }

    @Test fun anUnknownProviderAndRoleFallBack() {
        val a = dec(MailAccount.serializer(), """{"id":"a1","provider":"carrier-pigeon"}""")
        assertEquals(MailProvider.Imap, a.provider); assertTrue("private until the server says shared", a.isPrivate)
        assertTrue("an unknown role is a custom folder", dec(MailFolder.serializer(), """{"id":"f","role":"weird"}""").isCustom)
    }

    @Test fun threadAndMessageWithAttachments() {
        val d = dec(MailThreadDetail.serializer(), """{"thread":{"id":"t1","subject":"","folder_ids":["f1"],"needs_action":true,"assignees":[{"id":"u1","name":"Ada"}]},
          "account":{"id":"a1","email":"m@x.co"},"can_act":true,"following":true,
          "messages":[{"id":"m1","thread_id":"t1","from":{"name":"Bo","email":"bo@y.co"},"body_html":"<p>x</p>","draft":false,"attachments":[{"id":"x1","filename":"a.pdf","inline":false,"url":"/v1/collab/attachments/m1/0?exp=1&sig=s"},{"id":"x2","inline":true}]}],
          "comments":[{"id":"c1","body_html":"<p>c</p>","reply_to":null,"parent_deleted":false}]}""")
        assertEquals("(no subject)", d.thread.displaySubject); assertTrue(d.canAct && d.following)
        assertEquals(listOf("x1"), d.messages.single().files.map { it.id }); assertEquals("Bo", d.messages.single().from.short)
        assertEquals(1, d.comments.size)
    }

    @Test fun countsNestedMapsAndStatus() {
        val c = dec(MailCounts.serializer(), """{"boxes":{"inbox":3},"addresses":{"a1":{"x@y.co":2}},"categories":{"a1":{"promos":1}}}""")
        assertEquals(3, c.boxes["inbox"]); assertEquals(2, c.addresses["a1"]!!["x@y.co"])
        assertFalse(dec(CollabStatus.serializer(), """{"enabled":false,"reason":"plan"}""").enabled)
    }

    @Test fun boxesAndActions() {
        assertEquals(MailBox.NeedsAction, MailBox.of("needs_action")); assertNull(MailBox.of("nope")); assertTrue(MailBox.Shared.spansAccounts)
        assertEquals(MailAction.Inbox, MailAction.Archive.undo); assertNull(MailAction.Move.undo)
    }
}

class AiModelsTest {
    @Test fun approvalCarriesEverythingAndRedactsItsToken() {
        val a = ApiJson.decodeFromString(AssistantApproval.serializer(), """{"action_id":"act1","tool":"update_ticket","token":"tok-secret","expires_at":"2026-01-01T10:15:00Z",
          "preview":{"title":"Close 3 tickets","changes":[{"field":"status","from":"open","to":"solved"}],"external":true,"arguments":"{\n \"a\": 1\n}","omitted":2,"clipped":true,"targets":[{"kind":"ticket","id":"t1","label":"Hello"}]}}""")
        assertEquals("act1", a.actionId); assertTrue(a.preview.external == true); assertEquals(2, a.preview.omitted); assertTrue(a.preview.clipped == true)
        assertEquals("tok-secret", a.token.reveal()); assertFalse(a.toString().contains("tok-secret"))
    }

    @Test fun stepStatusesAndPeer() {
        val s = ApiJson.decodeFromString(AssistantStep.serializer(), """{"id":"s1","tool":"ask_teammate","status":"awaiting_approval","action_id":"a1","auto":false,"peer":{"user":{"id":"u","name":"Maya"},"result":"answered","sources":3}}""")
        assertEquals("a1", s.actionId); assertEquals(3, s.peer!!.sources)
    }

    @Test fun transcriptAndRunResult() {
        val t = ApiJson.decodeFromString(AssistantTranscript.serializer(), """{"session":{"id":"s"},"items":[{"role":"user","text":"hi"},{"role":"assistant","text":"yo","steps":[{"id":"x"}]}],"approval":null}""")
        assertEquals(2, t.items.size); assertNull(t.approval)
        assertEquals("done", ApiJson.decodeFromString(AssistantRunResult.serializer(), """{"text":"a","status":"done"}""").status)
    }

    @Test fun aiConfigTellsWhetherOllieIsOn() {
        assertFalse(ApiJson.decodeFromString(AIConfig.serializer(), """{"enabled":false}""").assistantOn)
        assertFalse(ApiJson.decodeFromString(AIConfig.serializer(), """{"enabled":true,"features":{"assistant":false}}""").assistantOn)
        assertTrue(ApiJson.decodeFromString(AIConfig.serializer(), """{"enabled":true,"assistant_name":"Ollie"}""").assistantOn)
    }

    @Test fun suggestionsFromTicketCustom() {
        val custom = ApiJson.parseToJsonElement("""{"ai_suggestions":{"priority":{"value":"high","confidence":0.8},"spam":{"value":false},"team":{"value":null}}}""") as kotlinx.serialization.json.JsonObject
        assertEquals(listOf(SuggestionField.Priority), AISuggestion.all(custom).map { it.field })
    }

    @Test fun summaryReadsEitherName() {
        assertEquals("x", ApiJson.decodeFromString(AISummary.serializer(), """{"summary":"x"}""").body)
        assertEquals("y", ApiJson.decodeFromString(AISummary.serializer(), """{"text":"y","key_points":["a"]}""").body)
    }
}

class DirectoryModelsTest {
    @Test fun contactAndCompany() {
        val c = ApiJson.decodeFromString(Contact.serializer(), """{"id":"c1","email":"a@b.co","company":{"id":"co","name":"Acme","domain":"acme.com"},"tags":[{"id":"t","name":"vip"}],"fields":{"plan":"pro"},"blocked":true,"ticket_count":4,"created_at":"2026-01-01T00:00:00Z"}""")
        assertEquals("a@b.co", c.displayName); assertEquals("acme.com", c.company!!.domain); assertTrue(c.blocked)
        assertEquals("Acme", ApiJson.decodeFromString(Company.serializer(), """{"id":"co","name":"Acme","contact_count":2}""").name)
    }

    @Test fun patchTrimsAndNullClears() {
        val p = DirectoryPatch().text("name", "  Ada ").text("phone", "  ", clearsWhenEmpty = true).company(null).tags(listOf("a")).field("plan", null)
        assertEquals("""{"name":"Ada","phone":null,"company_id":null,"tags":["a"],"fields":{"plan":null}}""", p.json().toString())
        assertTrue(DirectoryPatch().isEmpty)
    }
}

class SpacesModelsTest {
    @Test fun unknownItemKindIsKept() {
        val s = ApiJson.decodeFromString(Space.serializer(), """{"id":"s1","name":"Morning","color":"magenta","sections":[{"id":"a","items":[{"workspace_id":"w","kind":"hologram","id":"x"}]}]}""")
        assertEquals(SpaceColor.Grey, s.color); assertEquals("hologram", s.sections.single().items.single().kind); assertTrue(s.marks)
    }

    @Test fun overviewWithMailCountsAbsent() {
        val o = ApiJson.decodeFromString(OverviewList.serializer(), """{"workspaces":[{"id":"w1","name":"A","ticket_counts":{"mine":3},"mail_counts":null,"role":"agent"}]}""")
        assertEquals(3, o.workspaces.single().ticketCounts!!.mine); assertNull(o.workspaces.single().mailCounts)
    }

    @Test fun rulesRefuseWhatTheServerWould() {
        fun space(n: Int, name: String = "S", id: String = "s") = Space(id, name, sections = listOf(SpaceSection("a", items = List(n) { SpaceItem(kind = "team", id = "t$it") })))
        assertNull(SpaceRules.problem(listOf(space(60))))
        assertEquals("too_many_items", SpaceRules.problem(listOf(space(61))))
        assertEquals("bad_name", SpaceRules.problem(listOf(space(1, name = " "))))
        assertEquals("bad_name", SpaceRules.problem(listOf(space(1, name = "x".repeat(41)))))
        assertEquals("duplicate_space", SpaceRules.problem(listOf(space(1), space(1))))
        assertEquals("too_many_spaces", SpaceRules.problem(List(21) { space(1, id = "s$it") }))
    }
}
