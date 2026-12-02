package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.botlook.BotLooks
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.AgentSpecs
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.stores.settings.agent.BotsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bots store on the bots model server (`BotsServer`, from `internal/ai/bots/api.go`): what it reads, what each edit sends, and what a refusal says. */
class BotsStoreTest : AgentRig() {
    private val server = BotsServer(desk)
    private fun seed3() { server.seed("b1", "Ollie", isDefault = true); server.seed("b2", "Support"); server.seed("b3", "Sales") }
    private fun store() = BotsStore(desk.client, bound, gate(), scope).also { runBlocking { it.list.load() } }
    private fun ids(s: BotsStore) = s.list.state.value.items.map { it["id"]!!.jsonPrimitive.content }
    private fun ollieJson() = BotLooks.OLLIE.toJson()
    private fun defaultsOfANewBot(): Map<String, FieldValue> = AgentSpecs.botPage.create.mapNotNull { f -> f.createDefault?.let { f.key to it } }.toMap()

    @Test fun readsTheListInServerOrderWithTheDefaultFirstAmongEquals() {
        seed3()
        assertEquals(listOf("b1", "b2", "b3"), ids(store()))
        server.bots["b2"] = JsonObject(server.bots.getValue("b2") + ("position" to JsonPrimitive(0)))
        assertEquals("a tie at position 0 puts the default first", listOf("b1", "b2", "b3"), ids(store()))
    }

    @Test fun aNewBotSendsTheOllieLookAndTheDefaultPersonality() = runBlocking {
        seed3(); val s = store()
        assertTrue(s.list.open(null))
        assertNull(s.list.save(defaultsOfANewBot() + ("name" to FieldValue.Text("Billing"))))
        val sent = server.bodyOf("POST /v1/bots")
        assertEquals(ollieJson(), sent["look"])
        assertEquals(buildJsonObject { put("tone", "friendly"); put("reply_length", "short"); put("emoji", "none") }, sent["personality"])
        val stored = server.bots.values.last()
        assertEquals("the stored look is the Go default (OllieLook)", ollieJson(), stored["look"])
        assertEquals("the stored personality is DefaultPersonality", server.bots.getValue("b1")["personality"], stored["personality"])
        assertEquals("Billing", stored["name"]!!.jsonPrimitive.content)
        assertTrue("the new bot joins the list", ids(s).contains(stored["id"]!!.jsonPrimitive.content))
    }

    @Test fun aNameOfFortyOneCharactersIsRefusedLocallyAndFortyIsSent() = runBlocking {
        seed3(); val s = store()
        s.list.open(null)
        assertNotNull(s.list.save(defaultsOfANewBot() + ("name" to FieldValue.Text("A".repeat(41)))))
        assertTrue(desk.requests("POST /v1/bots").isEmpty())
        assertNull(s.list.save(defaultsOfANewBot() + ("name" to FieldValue.Text("A".repeat(40)))))
        assertEquals(1, desk.requests("POST /v1/bots").size)
    }

    @Test fun aNameTheServerWouldRefuseIsRefusedLocally() = runBlocking {
        seed3(); val s = store()
        s.list.open(null)
        for (bad in listOf("Bot <b>", "Bot\u0001", "   ", "www.evil.com")) assertNotNull(bad, s.list.save(defaultsOfANewBot() + ("name" to FieldValue.Text(bad))))
        assertTrue(desk.requests("POST /v1/bots").isEmpty())
    }

    @Test fun aLookTheServerWouldRefuseIsRefusedLocally() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        val bad = JsonObject(BotLooks.OLLIE.toJson() + ("shape" to JsonPrimitive("star")))
        assertNotNull(s.list.save(mapOf("look" to FieldValue.Obj(bad))))
        assertTrue("nothing left the app: the server was not asked", desk.requests("PATCH /v1/bots/b2").isEmpty() && desk.requests("GET /v1/bots/b2").isEmpty())
    }

    @Test fun renameSendsOnlyName() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        assertNull(s.list.save(mapOf("name" to FieldValue.Text(" Help desk "), "role" to FieldValue.Text(""))))
        assertEquals("""{"name":"Help desk"}""", server.writes.last().substringAfter("PATCH b2 "))
        assertEquals(null, s.list.state.value.open)
    }

    @Test fun changingOneEyeStyleSendsTheWholeLookAndNothingElse() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        val changed = BotLooks.OLLIE.copy(eyes = "happy").toJson()
        assertNull(s.list.save(mapOf("look" to FieldValue.Obj(changed))))
        val sent = server.bodyOf("PATCH b2")
        assertEquals(setOf("look"), sent.keys)
        assertEquals("every key of the look goes", 10, sent["look"]!!.jsonObject.size)
        assertEquals("a fresh read comes first: the look is replaced whole", 1, desk.requests("GET /v1/bots/b2").size)
        assertEquals("happy", server.bots.getValue("b2")["look"]!!.jsonObject["eyes"]!!.jsonPrimitive.content)
    }

    @Test fun aLookThatDidNotChangeIsNotSent() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        assertNull(s.list.save(mapOf("look" to FieldValue.Obj(ollieJson()))))
        assertTrue(server.writes.isEmpty())
        assertTrue(desk.requests("GET /v1/bots/b2").isEmpty())
    }

    @Test fun aLookSomeoneElseChangedIsNotOverwritten() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        server.bots["b2"] = JsonObject(server.bots.getValue("b2") + ("look" to BotLooks.OLLIE.copy(shape = "cloud").toJson()))
        assertEquals(SettingsText.CHANGED, s.list.save(mapOf("look" to FieldValue.Obj(BotLooks.OLLIE.copy(eyes = "happy").toJson()))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun personalityKeysAreSentAloneAndMerged() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        assertNull(s.list.save(mapOf("personality.tone" to FieldValue.Pick("warm"), "personality.greeting" to FieldValue.Text("Hi there"), "personality.emoji" to FieldValue.Pick("none"))))
        assertEquals(buildJsonObject { put("personality", buildJsonObject { put("tone", "warm"); put("greeting", "Hi there") }) }, server.bodyOf("PATCH b2"))
        val stored = server.bots.getValue("b2")["personality"]!!.jsonObject
        assertEquals("warm", stored["tone"]!!.jsonPrimitive.content)
        assertEquals("the keys not sent are kept", "short", stored["reply_length"]!!.jsonPrimitive.content)
    }

    @Test fun aToneOfCustomNeedsACustomTone() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        assertNotNull(s.list.save(mapOf("personality.tone" to FieldValue.Pick("custom"))))
        assertTrue("nothing left the app: the server was not asked", desk.requests("PATCH /v1/bots/b2").isEmpty())
        assertNull(s.list.save(mapOf("personality.tone" to FieldValue.Pick("custom"), "personality.custom_tone" to FieldValue.Text("dry and short"))))
        assertEquals(setOf("tone", "custom_tone"), server.bodyOf("PATCH b2")["personality"]!!.jsonObject.keys)
    }

    @Test fun blockedTopicsAreSentWholeAfterAFreshRead() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        assertNull(s.list.save(mapOf("personality.blocked_topics" to FieldValue.Multi(listOf("Legal advice", "Taxes")))))
        assertEquals(buildJsonObject { put("personality", buildJsonObject { put("blocked_topics", JsonArray(listOf(JsonPrimitive("Legal advice"), JsonPrimitive("Taxes")))) }) }, server.bodyOf("PATCH b2"))
        assertEquals(1, desk.requests("GET /v1/bots/b2").size)
    }

    @Test fun aTopicListSomeoneElseChangedIsNotOverwritten() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        val pers = server.bots.getValue("b2")["personality"]!!.jsonObject
        server.bots["b2"] = JsonObject(server.bots.getValue("b2") + ("personality" to JsonObject(pers + ("blocked_topics" to JsonArray(listOf(JsonPrimitive("Refunds")))))))
        assertEquals(SettingsText.CHANGED, s.list.save(mapOf("personality.blocked_topics" to FieldValue.Multi(listOf("Legal advice")))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aTopicTheServerWouldRefuseIsRefusedLocally() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        for (bad in listOf("a", "x".repeat(101), "a<b", "zero​width")) assertNotNull(bad, s.list.save(mapOf("personality.blocked_topics" to FieldValue.Multi(listOf(bad)))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun duplicateIsOneAttemptAndReplaysOnceTheAnswerIsLost() = runBlocking {
        seed3(); val s = store()
        desk.loseAnswers.set(8) // the server commits it and the answer never arrives (OkHttp's own silent resends are lost too)
        assertNotNull("the answer was lost", s.duplicate("b2"))
        assertEquals("the server made the copy", 4, server.bots.size)
        desk.loseAnswers.set(0) // the network is back
        assertNull(s.duplicate("b2"))
        assertEquals("the retry replayed the stored answer: still one copy", 4, server.bots.size)
        assertTrue(desk.replayed.get() >= 1)
        assertTrue(ids(s).contains("b101"))
    }

    @Test fun aDuplicateIsPlacedRightAfterItsOriginal() = runBlocking {
        seed3(); val s = store()
        assertNull(s.duplicate("b2"))
        assertEquals(listOf("b1", "b2", "b101", "b3"), ids(s))
        assertEquals("Support copy", s.list.state.value.items[2]["name"]!!.jsonPrimitive.content)
    }

    @Test fun aSecondTapOnDuplicateWhileItRunsDoesNothing() = runBlocking {
        seed3(); val s = store()
        server.delayMs = 400
        val first = CoroutineScope(Dispatchers.IO).async { s.duplicate("b2") }
        desk.await { desk.requests("POST /v1/bots/b2/duplicate").isNotEmpty() }
        assertEquals(SettingsText.BUSY, s.duplicate("b3"))
        assertNull(first.await())
        assertEquals(1, desk.requests("POST /v1/bots/b2/duplicate").size)
        assertTrue(desk.requests("POST /v1/bots/b3/duplicate").isEmpty())
    }

    @Test fun makeDefaultRereadsTheListAndExactlyOneDefaultShows() = runBlocking {
        seed3(); val s = store()
        assertNull(s.makeDefault("b2"))
        val defaults = s.list.state.value.items.filter { it["is_default"]!!.jsonPrimitive.content == "true" }.map { it["id"]!!.jsonPrimitive.content }
        assertEquals(listOf("b2"), defaults)
    }

    @Test fun reorderSendsEveryIdAndAStaleOrderReloads() = runBlocking {
        seed3(); val s = store()
        assertNull(s.list.move("b2", -1))
        assertEquals("every bot id goes, the two exchanging places", listOf("b2", "b1", "b3"), server.writes.last().substringAfter("REORDER ").split(','))
        assertEquals(listOf("b2", "b1", "b3"), ids(s))
        server.bots.remove("b3")
        assertEquals(SettingsText.REORDER_STALE, s.list.move("b1", 1))
        assertEquals("the list was read again, nothing dropped by guessing", listOf("b2", "b1"), ids(s))
    }

    @Test fun reorderIsDisabledWhileASaveIsInFlight() = runBlocking {
        seed3(); val s = store()
        desk.on("PATCH /v1/bots/b1") { Thread.sleep(300); de.swovo.opendesk.core.net.json(200, Json.encodeToString(JsonObject.serializer(), server.bots.getValue("b1"))) }
        val slow = CoroutineScope(Dispatchers.IO).async { s.list.change("b1", mapOf("name" to FieldValue.Text("Renamed"))) }
        delay(100)
        assertEquals(SettingsText.BUSY, s.list.move("b2", -1))
        slow.await()
        assertTrue(server.writes.none { it.startsWith("REORDER") })
    }

    @Test fun theDefaultBotCannotBeDeletedAndTheRowStays() = runBlocking {
        seed3(); val s = store()
        assertEquals(AgentText.BOT_IS_DEFAULT, s.delete("b1"))
        assertEquals(listOf("b1", "b2", "b3"), ids(s))
    }

    @Test fun aBotThatIsInUseShowsTheFixedLineAndNotTheServersWords() = runBlocking {
        seed3(); val s = store()
        server.inUse["b2"] = "the Acme Secret widget, boss@acme.com"
        val line = s.delete("b2")
        assertEquals(AgentText.BOT_IN_USE, line)
        assertFalse("the workspace's own names are not in the line", line!!.contains("Acme") || line.contains("boss@"))
        assertTrue(ids(s).contains("b2"))
    }

    @Test fun aFailedDeleteLeavesTheRowAndSaysSo() = runBlocking {
        seed3(); val s = store()
        server.failNext = 500 to "internal"
        assertNotNull(s.delete("b2"))
        assertTrue(ids(s).contains("b2"))
        assertNull(s.delete("b2"))
        assertFalse(ids(s).contains("b2"))
    }

    @Test fun aGoneBotLeavesTheListAndClosesTheForm() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        server.bots.remove("b2")
        assertNull("a bot that is gone is success", s.delete("b2"))
        assertFalse(ids(s).contains("b2"))
        assertNull(s.list.state.value.open)
    }

    @Test fun aViewerGetsNoControlsAndNothingIsSent() = runBlocking {
        seed3(); role = Role.Viewer
        val s = store()
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.duplicate("b2"))
        assertEquals(RefusalText.Write, s.makeDefault("b2"))
        assertEquals(RefusalText.Write, s.delete("b2"))
        s.list.open("b2")
        assertEquals(RefusalText.Write, s.list.save(mapOf("name" to FieldValue.Text("X"))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aForbiddenAnswerRemovesTheControls() = runBlocking {
        seed3(); server.role = "agent"
        val s = store()
        assertTrue(s.canWrite())
        assertNotNull(s.duplicate("b2"))
        assertFalse("the 403 took the controls away", s.canWrite())
    }

    @Test fun aRealtimeEventReloadsTheList() = runBlocking {
        seed3(); val s = store()
        server.seed("b4", "Fourth")
        s.handle(Desk.event("bot.created"))
        desk.await { ids(s).size == 4 }
        server.bots.remove("b4")
        s.handle(RealtimeUpdate.Resync)
        desk.await { ids(s).size == 3 }
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        seed3(); val s = store()
        workspace = null
        assertEquals(SettingsText.ENDED, s.list.change("b2", mapOf("name" to FieldValue.Text("B"))))
        assertEquals(SettingsText.ENDED, s.duplicate("b2"))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun hostileNamesAreNeverTrustedByTheList() {
        server.seed("b1", "Ollie<b>x</b>‮", isDefault = true, look = buildJsonObject { put("kind", "svg") })
        val s = store()
        assertEquals(1, ids(s).size)
        assertEquals("the raw record is kept as it came; what is drawn is cleaned by the page and the look is read leniently", "Ollie<b>x</b>‮", s.list.state.value.items[0]["name"]!!.jsonPrimitive.content)
        assertEquals(BotLooks.OLLIE, BotLooks.read(s.list.state.value.items[0]["look"]))
    }

    @Test fun aListThatFailedToLoadIsAnErrorRowNotNoBots() = runBlocking {
        seed3()
        desk.on("GET /v1/bots") { de.swovo.opendesk.core.net.json(500, """{"code":"internal","detail":"boom"}""") }
        val s = BotsStore(desk.client, bound, gate(), scope)
        s.list.load()
        assertTrue(s.list.state.value.loaded)
        assertNotNull(s.list.state.value.error)
        assertTrue(s.list.state.value.items.isEmpty())
    }

    private fun emojiLook(e: String) = BotLooks.OLLIE.copy(kind = "emoji", emoji = e).toJson()

    @Test fun theModelRefusesALookEmojiTheWayGoDoes() = runBlocking {
        seed3()
        fun post(e: String) = runCatching { runBlocking { desk.client.post<JsonObject>("v1/bots", buildJsonObject { put("name", "X$e"); put("look", emojiLook(e)) }, bound.scope) } }
        for (bad in listOf("a\uD83D\uDE00", "ab", "9", "\uD83D\uDE00x", "\uD83D\uDE00".repeat(11), "\uD83D\uDE00\u200d\uD83D\uDE00\u200d\uD83D\uDE00\u200d\uD83D\uDE00\u200d\uD83D\uDE00\u200d")) assertTrue("refused: $bad", post(bad).isFailure)
        for (ok in listOf("\uD83D\uDE00", "\u2764\uFE0F", "1\uFE0F\u20E3", "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67")) assertTrue("accepted: $ok", post(ok).isSuccess)
    }

    @Test fun anEmojiThatIsNotOneIsNeverSentByTheApp() = runBlocking {
        seed3(); val s = store()
        s.list.open("b2")
        assertNotNull(s.list.save(mapOf("look" to FieldValue.Obj(emojiLook("a\uD83D\uDE00")))))
        assertTrue("nothing left the app", desk.requests("PATCH /v1/bots/b2").isEmpty())
        assertNull(s.list.save(mapOf("look" to FieldValue.Obj(emojiLook("\uD83E\uDD8A")))))
        assertEquals("\uD83E\uDD8A", server.bots.getValue("b2")["look"]!!.jsonObject["emoji"]!!.jsonPrimitive.content)
    }

    @Test fun aBotWithAPictureCanBeEditedAndKeepsItsImageLook() = runBlocking {
        server.seed("b1", "Ollie", isDefault = true)
        server.seed("b2", "Picture", look = BotLooks.OLLIE.copy(kind = "image").toJson(), hasImage = true)
        val s = store()
        s.list.open("b2")
        assertNull(s.list.save(mapOf("name" to FieldValue.Text("Picture bot"))))
        assertEquals("""{"name":"Picture bot"}""", server.writes.last().substringAfter("PATCH b2 "))
        s.list.open("b2")
        assertNull(s.list.save(mapOf("look" to FieldValue.Obj(BotLooks.OLLIE.copy(kind = "image", eyes = "happy").toJson()))))
        assertEquals("image", server.bots.getValue("b2")["look"]!!.jsonObject["kind"]!!.jsonPrimitive.content)
        assertEquals("happy", server.bots.getValue("b2")["look"]!!.jsonObject["eyes"]!!.jsonPrimitive.content)
    }

    @Test fun theModelRefusesAnImageLookWithoutAPictureOnCreateAndOnUpdate() = runBlocking {
        seed3()
        val image = BotLooks.OLLIE.copy(kind = "image").toJson()
        assertTrue(runCatching { runBlocking { desk.client.post<JsonObject>("v1/bots", buildJsonObject { put("name", "New"); put("look", image) }, bound.scope) } }.isFailure)
        assertTrue(runCatching { runBlocking { desk.client.patch<JsonObject>("v1/bots/b2", buildJsonObject { put("look", image) }, bound.scope) } }.isFailure)
    }
}
