package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.settings.FakeClipboard
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.channels.BrandsAndWidgetsStore
import de.swovo.opendesk.core.stores.settings.channels.ChannelSpecs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C2: brands and chat widgets on the model server (`BrandsWidgetsServer`, from `brands/api.go` and `widget/widgets.go`). */
open class BrandsRig : ChannelRig() {
    val bw = BrandsWidgetsServer(server)
    val clip = FakeClipboard()
    var presenter = SecretPresenter(scope, clip, open = { SecretPresenter.Owner(owner.id, workspace) })
    fun store(secrets: SecretPresenter = presenter) = BrandsAndWidgetsStore(desk.client, bound, gate(), stepUp, secrets, scope).also { runBlocking { it.load() } }
    fun ids(s: de.swovo.opendesk.core.stores.settings.spec.SpecListStore) = s.state.value.items.map { it["id"]!!.jsonPrimitive.content }
}

class BrandsStoreTest : BrandsRig() {
    private fun body(prefix: String) = bw.bodyOf(prefix)

    @Test fun aNewBrandIsShownWithHelpCenterOnAndSavedOn() = runBlocking {
        val s = store()
        assertEquals("the form starts from the server's default", FieldValue.Flag(true), ChannelSpecs.brandPage.create.first { it.key == "help_center.enabled" }.createDefault)
        s.brands.open(null)
        val defaults = ChannelSpecs.brandPage.create.mapNotNull { f -> f.createDefault?.let { f.key to it } }.toMap()
        assertNull(s.brands.save(defaults + ("name" to FieldValue.Text("Beta"))))
        assertEquals(Json.parseToJsonElement("""{"name":"Beta","help_center":{"enabled":true}}""").jsonObject, body("POST brands"))
        val made = bw.brands.values.first { it["name"]!!.jsonPrimitive.content == "Beta" }
        assertEquals("true", made["help_center"]!!.jsonObject["enabled"]!!.jsonPrimitive.content)
    }

    @Test fun aCreateThatLeavesTheHelpCenterOutIsStillOnAtTheServer() = runBlocking {
        val s = store()
        s.brands.open(null)
        assertNull(s.brands.save(mapOf("name" to FieldValue.Text("Beta"))))
        assertEquals(setOf("name"), body("POST brands").keys)
        assertEquals("true", bw.brands.values.last()["help_center"]!!.jsonObject["enabled"]!!.jsonPrimitive.content)
    }

    @Test fun brandPatchNestsHelpCenterAndSendsOnlyChanged() = runBlocking {
        val s = store()
        assertNull(s.brands.change("b1", mapOf("help_center.title" to FieldValue.Text("Help"), "help_center.enabled" to FieldValue.Flag(true))))
        assertEquals(Json.parseToJsonElement("""{"help_center":{"title":"Help"}}""").jsonObject, body("PATCH brands/b1"))
        assertNull(s.brands.change("b1", mapOf("help_center.title" to FieldValue.Text("Help"))))
        assertEquals("the same value is not sent again", 1, bw.writes.count { it.startsWith("PATCH brands/b1") })
    }

    @Test fun slugRulesMirrorTheServer() = runBlocking {
        val s = store()
        for (bad in listOf("ab", "a--b", "-ab", "ab-", "a b", "x".repeat(41), "a_b")) assertNotNull(bad, s.brands.change("b1", mapOf("slug" to FieldValue.Text(bad))))
        assertTrue("refused here, so nothing left the app", desk.requests("PATCH /v1/brands/b1").isEmpty())
        assertNull(s.brands.change("b1", mapOf("slug" to FieldValue.Text("Help-Me2"))))
        assertEquals("help-me2", bw.brands["b1"]!!["slug"]!!.jsonPrimitive.content)
        // The server's own refusals are shown as its lines: a reserved word, and an address another brand has.
        assertNotNull(s.brands.change("b1", mapOf("slug" to FieldValue.Text("admin"))))
        bw.seedBrand("b2", "Other", slug = "taken")
        s.load()
        assertNotNull(s.brands.change("b1", mapOf("slug" to FieldValue.Text("taken"))))
    }

    @Test fun colourAndLanguageMirrorTheServer() = runBlocking {
        val s = store()
        for (bad in listOf("red", "#12345", "#gggggg")) assertNotNull(bad, s.brands.change("b1", mapOf("color" to FieldValue.Text(bad))))
        for (bad in listOf("e", "english", "en_US")) assertNotNull(bad, s.brands.change("b1", mapOf("locale" to FieldValue.Text(bad))))
        assertNull(s.brands.change("b1", mapOf("color" to FieldValue.Text("#1A2B3C"), "locale" to FieldValue.Text("pt-BR"))))
        assertEquals(Json.parseToJsonElement("""{"color":"#1A2B3C","locale":"pt-BR"}""").jsonObject, body("PATCH brands/b1"))
    }

    @Test fun aBrandNameOfSixtyOneCharactersIsRefusedLocally() = runBlocking {
        val s = store()
        s.brands.open(null)
        assertNotNull(s.brands.save(mapOf("name" to FieldValue.Text("x".repeat(61)))))
        assertNotNull(s.brands.save(mapOf("name" to FieldValue.Text("visit acme.com"))))
        assertTrue(bw.writes.isEmpty())
    }

    @Test fun makeDefaultIsOneCallAndRereadsTheList() = runBlocking {
        bw.seedBrand("b2", "Other")
        val s = store()
        val reads = desk.requests("GET /v1/brands").size
        assertNull(s.makeDefault("b2"))
        assertEquals(listOf("POST brands/b2/default"), bw.writes)
        assertEquals(reads + 1, desk.requests("GET /v1/brands").size)
        assertEquals("true", s.brands.state.value.items.first { it["id"]!!.jsonPrimitive.content == "b2" }["is_default"]!!.jsonPrimitive.content)
    }

    @Test fun aBrandInUseAndTheDefaultBrandAreRefusedByTheServerAndStay() = runBlocking {
        bw.seedBrand("b2", "Other"); server.seedMailbox("m1", "Box", brand = "b2")
        val s = store()
        assertNotNull(s.deleteBrand("b2"))
        assertNotNull(s.deleteBrand("b1"))
        assertEquals(listOf("b1", "b2"), ids(s.brands))
    }

    @Test fun deletingABrandRemovesItsWidgetsFromEveryList() = runBlocking {
        bw.seedBrand("b2", "Other"); bw.seedWidget("w1", "Site", brand = "b1"); bw.seedWidget("w2", "Shop", brand = "b2")
        val s = store()
        assertEquals(listOf("w1", "w2"), ids(s.widgets))
        assertNull(s.deleteBrand("b2"))
        assertEquals(listOf("b1"), ids(s.brands))
        assertEquals("its widgets went with it", listOf("w1"), ids(s.widgets))
    }

    @Test fun aFailedDeleteLeavesTheBrand() = runBlocking {
        bw.seedBrand("b2", "Other")
        val s = store()
        bw.failNext = 500 to "internal"
        assertNotNull(s.deleteBrand("b2"))
        assertEquals(listOf("b1", "b2"), ids(s.brands))
    }

    @Test fun aGoneBrandLeavesTheList() = runBlocking {
        bw.seedBrand("b2", "Other")
        val s = store()
        bw.brands.remove("b2")
        assertEquals(SettingsText.GONE, s.brands.change("b2", mapOf("name" to FieldValue.Text("Else"))))
        assertEquals(listOf("b1"), ids(s.brands))
    }
}

class BrandSlugAndFormatTest : BrandsRig() {
    // ---- D: a slug typed and then cleared must not block a create the server would accept (it derives the slug) ----
    @Test fun aSlugTypedThenClearedIsLeftOutOfACreateAndTheServerDerivesIt() = runBlocking {
        val s = store()
        s.brands.open(null)
        assertNull(s.brands.save(mapOf("name" to FieldValue.Text("Beta Shop"), "slug" to FieldValue.Text(""))))
        assertEquals(setOf("name"), bw.bodyOf("POST brands").keys)
        assertEquals("beta-shop", bw.brands.values.last()["slug"]!!.jsonPrimitive.content)
    }

    @Test fun aSlugOfOneOrTwoCharactersIsStillRefused() = runBlocking {
        val s = store()
        s.brands.open(null)
        assertNotNull(s.brands.save(mapOf("name" to FieldValue.Text("Beta"), "slug" to FieldValue.Text("ab"))))
        assertTrue(desk.requests("POST /v1/brands").isEmpty())
        s.brands.close(); s.brands.open("b1")
        assertNotNull("a brand that has an address cannot have it emptied: refused here", s.brands.save(mapOf("slug" to FieldValue.Text(""))))
        assertTrue(desk.requests("PATCH /v1/brands/b1").isEmpty())
    }

    // ---- E: the widget texts refuse Unicode format characters (Cf) like the server's cleanLabel, cleanText and cleanGreeting ----
    @Test fun everyWidgetTextRefusesAFormatCharacterBeforeAnythingIsSent() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        val zwj = "a\u200Db"
        for (key in listOf("settings.greeting", "settings.intro", "settings.title", "settings.subtitle", "settings.launcher_label", "settings.offline_message")) {
            assertNotNull(key, s.widgets.change("w1", mapOf(key to FieldValue.Text(zwj))))
        }
        assertNotNull(s.widgets.change("w1", mapOf("name" to FieldValue.Text(zwj))))
        assertNotNull(s.widgets.change("w1", mapOf("settings.suggestions" to FieldValue.Multi(listOf(zwj)))))
        assertTrue("refused here: nothing left the app", desk.requests("PATCH /v1/widgets/w1").isEmpty())
        assertNotNull(s.createWidget(zwj, "b1", null)); assertTrue(desk.requests("POST /v1/widgets").isEmpty())
        // An emoji ZWJ sequence is the case a person meets; ordinary text and an emoji alone are fine.
        assertNull(s.widgets.change("w1", mapOf("settings.greeting" to FieldValue.Text("Hi \uD83D\uDE00"))))
    }

    // ---- repair round 2, N-d: a newline is allowed where Go allows it (cleanGreeting, cleanText), every other control character is not ----
    @Test fun aMultiLineGreetingIntroAndOfflineMessageSetOnTheWebCanBeEditedHere() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        for (key in listOf("settings.greeting", "settings.intro", "settings.offline_message")) {
            assertNull(key, s.widgets.change("w1", mapOf(key to FieldValue.Text("Hello\nHow can we help?"))))
        }
        assertEquals("Hello\nHow can we help?", bw.widgets["w1"]!!["settings"]!!.jsonObject["greeting"]!!.jsonPrimitive.content)
        val sentSoFar = desk.requests("PATCH /v1/widgets/w1").size
        for (key in listOf("settings.greeting", "settings.intro", "settings.offline_message")) {
            assertNotNull("$key: a tab or a bell is still refused", s.widgets.change("w1", mapOf(key to FieldValue.Text("a\tb"))))
            assertNotNull(key, s.widgets.change("w1", mapOf(key to FieldValue.Text("a\u0007b"))))
        }
        assertEquals("refused here: nothing left the app", sentSoFar, desk.requests("PATCH /v1/widgets/w1").size)
        // The one-line texts (title, subtitle, label, name, suggestion) do not allow a newline: cleanLabel refuses every control character.
        for (key in listOf("settings.title", "settings.subtitle", "settings.launcher_label")) assertNotNull(key, s.widgets.change("w1", mapOf(key to FieldValue.Text("a\nb"))))
        assertEquals("and so are the one-line texts", sentSoFar, desk.requests("PATCH /v1/widgets/w1").size)
    }

    @Test fun theModelServerRefusesFormatCharactersToo() = runBlocking {
        bw.seedWidget("w1", "Site")
        store()
        val zwj = "a\u200Db"
        for (key in listOf("greeting", "intro", "title", "subtitle", "launcher_label", "offline_message")) {
            val sent = runCatching { desk.client.patch<JsonObject>("v1/widgets/w1", buildJsonObject { put("settings", buildJsonObject { put(key, zwj) }) }, de.swovo.opendesk.core.net.WorkspaceScope.Id("w1")) }
            assertTrue("$key: the server model refuses it, so a request the app sent wrongly would fail", sent.isFailure)
        }
    }
}

class WidgetsStoreTest : BrandsRig() {
    private fun body(prefix: String) = bw.bodyOf(prefix)
    private val widgetDefaults get() = BrandsWidgetsServer(ChannelsServer(Desk())).let { it.seedWidget("x", "x")["settings"]!! }

    @Test fun aNewWidgetSendsNoSettingsAndTheStoredOnesAreTheDefaults() = runBlocking {
        val s = store()
        assertNull(s.createWidget(" Site  chat ", "b1", null))
        assertEquals(setOf("brand_id", "name"), body("POST widgets").keys)
        assertEquals("Site chat", body("POST widgets")["name"]!!.jsonPrimitive.content)
        val stored = bw.widgets.values.last()
        assertEquals(widgetDefaults, stored["settings"])
        assertEquals(1, ids(s.widgets).size)
    }

    @Test fun aNewWidgetWithATeamSendsTheTeam() = runBlocking {
        val s = store()
        assertNull(s.createWidget("Site", "b1", "team1"))
        assertEquals(setOf("brand_id", "name", "team_id"), body("POST widgets").keys)
        assertNotNull(s.createWidget("Site", "b1", "nope"))
    }

    @Test fun aWidgetNameTheServerWouldRefuseSendsNothing() = runBlocking {
        val s = store()
        for (bad in listOf("", "   ", "x".repeat(61), "a<b")) assertNotNull(bad, s.createWidget(bad, "b1", null))
        assertNotNull(s.createWidget("Site", "not an id", null))
        assertTrue(bw.writes.isEmpty())
    }

    @Test fun aCreateWithASecretOffersItAndTheRecordHoldsNone() = runBlocking {
        bw.passesStepUp = true
        val s = store()
        assertNull(s.createWidget("Site", "b1", null))
        val shown = presenter.shown.value!!
        assertEquals(SecretPresenter.Kind.WidgetSecret, shown.kind)
        assertTrue(shown.items.single().value.reveal().startsWith("wsec_"))
        val held = s.widgets.state.value.toString() + s.widgets.state.value.items.joinToString() + s.toString()
        assertFalse("the secret is in no record", held.contains("wsec_"))
        assertFalse(s.widgets.state.value.items.any { it.containsKey("secret") || it.containsKey("secret_available") })
        presenter.dismiss()
    }

    @Test fun aCreateWithoutASecretSaysNothingWasShownAndTheRecordHoldsNone() = runBlocking {
        bw.passesStepUp = false
        val s = store()
        assertNull(s.createWidget("Site", "b1", null))
        assertNull("the owner-level gate was not passed: no secret", presenter.shown.value)
        assertFalse(s.widgets.state.value.items.any { it.containsKey("secret") })
    }

    @Test fun aSecretThatCannotBeShownBecauseAnotherIsUpIsSaidAndNeverKept() = runBlocking {
        presenter.offer("Other", SecretPresenter.Kind.ApiKey, listOf(SecretPresenter.Item("S", de.swovo.opendesk.core.support.Secret("x"))), owner = SecretPresenter.Owner(owner.id, workspace))
        val s = store()
        val line = s.createWidget("Site", "b1", null)
        assertTrue("said, so the person rotates it again", line!!.startsWith("Close the secret on screen first"))
        assertEquals("the other secret is untouched and the widget's is not in the record", SecretPresenter.Kind.ApiKey, presenter.shown.value!!.kind)
        assertFalse(s.widgets.state.value.items.any { it.containsKey("secret") })
        presenter.dismiss()
    }

    @Test fun aSecretForAWorkspaceThatWasLeftIsNeverShown() = runBlocking {
        val s = store()
        workspace = "w2" // the open workspace is no longer the one the widget was made for
        val line = s.createWidget("Site", "b1", null)
        assertNotNull(line)
        assertNull(presenter.shown.value)
    }

    @Test fun widgetPatchNestsSettingsAndSendsOnlyChangedKeys() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        assertNull(s.widgets.change("w1", mapOf("settings.greeting" to FieldValue.Text("Hello"), "settings.theme" to FieldValue.Pick("auto"), "settings.voice_max_seconds" to FieldValue.Whole(90))))
        assertEquals(Json.parseToJsonElement("""{"settings":{"greeting":"Hello","voice_max_seconds":90}}""").jsonObject, body("PATCH widgets/w1"))
        assertNull(s.widgets.change("w1", mapOf("settings.greeting" to FieldValue.Text("Hello"))))
        assertEquals(1, bw.writes.count { it.startsWith("PATCH widgets/w1") })
    }

    @Test fun clearingTheWidgetTeamSendsNullAndMovingTheBrandSendsTheBrand() = runBlocking {
        bw.seedWidget("w1", "Site", team = "team1"); bw.seedBrand("b2", "Other")
        val s = store()
        assertNull(s.widgets.change("w1", mapOf("team_id" to FieldValue.Pick(null))))
        assertEquals(buildJsonObject { put("team_id", JsonNull) }, body("PATCH widgets/w1"))
        assertEquals(JsonNull, bw.widgets["w1"]!!["team_id"])
        assertNull(s.widgets.change("w1", mapOf("brand_id" to FieldValue.Pick("b2"))))
        assertEquals(buildJsonObject { put("brand_id", "b2") }, body("PATCH widgets/w1"))
    }

    @Test fun originsAreSentWholeAfterAFreshRead() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        s.widgets.open("w1")
        val reads = desk.requests("GET /v1/widgets/w1").size
        assertNull(s.widgets.save(mapOf("settings.allowed_origins" to FieldValue.Multi(listOf("https://a.io", "https://b.io")))))
        assertEquals(reads + 1, desk.requests("GET /v1/widgets/w1").size)
        assertEquals(Json.parseToJsonElement("""{"settings":{"allowed_origins":["https://a.io","https://b.io"]}}""").jsonObject, body("PATCH widgets/w1"))
    }

    @Test fun aListSomeoneElseChangedMeanwhileIsNotOverwritten() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        s.widgets.open("w1")
        // Someone else sets the sites after this form was opened.
        val w = bw.widgets["w1"]!!
        bw.widgets["w1"] = JsonObject(w + ("settings" to JsonObject((w["settings"] as JsonObject) + ("allowed_origins" to JsonArray(listOf(JsonPrimitive("https://theirs.io")))))))
        assertEquals(SettingsText.CHANGED, s.widgets.save(mapOf("settings.allowed_origins" to FieldValue.Multi(listOf("https://mine.io")))))
        assertTrue(bw.writes.none { it.startsWith("PATCH widgets/w1") })
    }

    @Test fun anOriginTheServerRefusesIsRefusedLocally() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        for (bad in listOf("http://example.com", "https://a.io/path", "ftp://x.io", "a.io", "https://u:p@a.io")) assertNotNull(bad, s.widgets.change("w1", mapOf("settings.allowed_origins" to FieldValue.Multi(listOf(bad)))))
        assertTrue(bw.writes.isEmpty())
        assertNull(s.widgets.change("w1", mapOf("settings.allowed_origins" to FieldValue.Multi(listOf("http://localhost:3000")))))
        assertNotNull("more than 20", s.widgets.change("w1", mapOf("settings.allowed_origins" to FieldValue.Multi((1..21).map { "https://a$it.io" }))))
    }

    @Test fun greetingAndLabelBoundsMirrorTheServer() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        assertNotNull(s.widgets.change("w1", mapOf("settings.greeting" to FieldValue.Text("x".repeat(301)))))
        assertNotNull(s.widgets.change("w1", mapOf("settings.title" to FieldValue.Text("x".repeat(41)))))
        assertNotNull(s.widgets.change("w1", mapOf("settings.subtitle" to FieldValue.Text("x".repeat(81)))))
        assertNotNull(s.widgets.change("w1", mapOf("settings.launcher_label" to FieldValue.Text("x".repeat(25)))))
        assertNotNull(s.widgets.change("w1", mapOf("settings.intro" to FieldValue.Text("a<b"))))
        assertNotNull(s.widgets.change("w1", mapOf("settings.color" to FieldValue.Text("blue"))))
        assertTrue(bw.writes.isEmpty())
        assertNull(s.widgets.change("w1", mapOf("settings.greeting" to FieldValue.Text("😀".repeat(300)))))
    }

    @Test fun voiceSecondsRange5To300AndSuggestionsAtMostFour() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        assertNotNull(s.widgets.change("w1", mapOf("settings.voice_max_seconds" to FieldValue.Whole(4))))
        assertNotNull(s.widgets.change("w1", mapOf("settings.voice_max_seconds" to FieldValue.Whole(301))))
        assertNotNull(s.widgets.change("w1", mapOf("settings.suggestions" to FieldValue.Multi(listOf("aa", "bb", "cc", "dd", "ee")))))
        assertNotNull(s.widgets.change("w1", mapOf("settings.suggestions" to FieldValue.Multi(listOf("a")))))
        assertTrue(bw.writes.isEmpty())
        assertNull(s.widgets.change("w1", mapOf("settings.voice_max_seconds" to FieldValue.Whole(300), "settings.suggestions" to FieldValue.Multi(listOf("Pricing", "Refunds")))))
    }

    @Test fun theSnippetIsTheServersAndIsNeverBuiltLocally() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        val snippet = s.widgets.state.value.items.single()["install"]!!.jsonObject["snippet"]!!.jsonPrimitive.content
        assertTrue(snippet.contains("data-key=\"wk_w1\""))
        assertTrue("the app never writes a script tag itself", ChannelSpecs.widgetPage.edit.none { it.key.startsWith("install") })
    }

    @Test fun aGoneWidgetLeavesEveryList() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        s.widgets.open("w1")
        bw.widgets.remove("w1")
        assertEquals(SettingsText.GONE, s.widgets.change("w1", mapOf("name" to FieldValue.Text("Else"))))
        assertTrue(ids(s.widgets).isEmpty()); assertNull(s.widgets.state.value.open)
    }

    @Test fun aFailedWidgetReadIsAnErrorRowNotNoWidgets() = runBlocking {
        server.role = "agent"; role = de.swovo.opendesk.core.model.Role.Agent
        val s = store()
        assertNotNull(s.widgets.state.value.error)
        assertFalse(s.widgets.canWrite())
    }

    @Test fun aFailedDeleteLeavesTheWidget() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        bw.failNext = 500 to "internal"
        assertNotNull(s.widgets.delete("w1"))
        assertEquals(listOf("w1"), ids(s.widgets))
        assertNull(s.widgets.delete("w1"))
        assertTrue(ids(s.widgets).isEmpty())
    }
}

class WidgetSecretTest : BrandsRig() {
    private val io = CoroutineScope(Dispatchers.IO)

    @Test fun rotateAsksTheServerAndReplaysNothing() = runBlocking {
        bw.seedWidget("w1", "Site"); bw.rotateAsks = 1
        val s = store()
        val job = io.async { s.rotateSecret("w1") }
        asked()
        accounts.reauthenticate("pw", null)
        accounts.retryAfterReauth()
        assertNull(job.await())
        val keys = desk.requests("POST /v1/widgets/w1/secret/rotate").map { it.headers["Idempotency-Key"] }
        assertEquals(2, keys.size)
        assertNotEquals("the retry after a sign-in is a new request, not the stored refusal", keys[0], keys[1])
        assertEquals(0, desk.replayed.get())
        val shown = presenter.shown.value!!
        assertEquals(SecretPresenter.Kind.WidgetSecret, shown.kind)
        assertEquals(bw.widgetSecrets["w1"], shown.items.single().value.reveal())
        presenter.dismiss()
    }

    @Test fun aDeniedStepUpKeepsTheOldSecret() = runBlocking {
        bw.seedWidget("w1", "Site"); bw.rotateAsks = 1
        val s = store()
        val job = io.async { s.rotateSecret("w1") }
        asked(); accounts.dismissReauth()
        assertNotNull(job.await())
        assertEquals("wsec_initial_w1", bw.widgetSecrets["w1"])
        assertNull(presenter.shown.value)
    }

    @Test fun aRotateRetryRunsInTheContainerScopeAndRechecksTheOpenWorkspace() = runBlocking {
        bw.seedWidget("w1", "Site"); bw.rotateAsks = 1
        val s = store()
        val job = io.async { s.rotateSecret("w1") }
        asked()
        accounts.reauthenticate("pw", null)
        workspace = "w2" // switched after the sign-in, before the retry runs: the retry asks the binding first
        accounts.retryAfterReauth()
        assertEquals(SettingsText.ENDED, job.await())
        assertEquals("the old secret is still the server's", "wsec_initial_w1", bw.widgetSecrets["w1"])
        assertNull(presenter.shown.value)
    }

    @Test fun theRotatedSecretIsRefusedWhenTheWorkspaceChangedMeanwhile() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        desk.on("POST /v1/widgets/w1/secret/rotate") { workspace = "w2"; de.swovo.opendesk.core.net.json(200, """{"secret":"wsec_late"}""") }
        val line = s.rotateSecret("w1")
        assertEquals(SettingsText.WIDGET_LOST, line)
        assertNull("a secret that arrives for a workspace that was left is dropped, never shown", presenter.shown.value)
    }

    @Test fun aSecretThatCannotBeShownBecauseAnotherIsUpIsRefusedBeforeAnythingIsSent() = runBlocking {
        bw.seedWidget("w1", "Site")
        presenter.offer("Other", SecretPresenter.Kind.ApiKey, listOf(SecretPresenter.Item("S", de.swovo.opendesk.core.support.Secret("x"))), owner = SecretPresenter.Owner(owner.id, workspace))
        val s = store()
        assertNotNull(s.rotateSecret("w1"))
        assertTrue("nothing was rotated: the old secret still works", bw.writes.none { it.contains("rotate") })
        presenter.dismiss()
    }

    @Test fun aRotateOfAGoneWidgetLeavesTheList() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        bw.widgets.remove("w1")
        assertEquals(SettingsText.GONE, s.rotateSecret("w1"))
        assertTrue(ids(s.widgets).isEmpty())
    }

    @Test fun aSecretIsNeverInStateOrToString() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        assertNull(s.rotateSecret("w1"))
        val held = s.widgets.state.value.toString() + s.brands.state.value.toString() + s.toString() + presenter.shown.value.toString()
        assertFalse(held.contains("wsec_"))
        presenter.dismiss()
    }

    @Test fun theFlagResetsAfterAFailure() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        bw.failNext = null
        desk.on("POST /v1/widgets/w1/secret/rotate") { de.swovo.opendesk.core.net.json(500, """{"code":"internal"}""") }
        assertNotNull(s.rotateSecret("w1"))
        desk.on("POST /v1/widgets/w1/secret/rotate") { de.swovo.opendesk.core.net.json(200, """{"secret":"wsec_ok"}""") }
        assertNull("a second try is not stuck behind the first", s.rotateSecret("w1"))
        presenter.dismiss()
    }

    @Test fun aWidgetCreateAndARotateNeedWriteRights() = runBlocking {
        bw.seedWidget("w1", "Site")
        val s = store()
        role = de.swovo.opendesk.core.model.Role.Agent
        assertEquals(de.swovo.opendesk.core.settings.RefusalText.Write, s.rotateSecret("w1"))
        assertEquals(de.swovo.opendesk.core.settings.RefusalText.Write, s.createWidget("X", "b1", null))
        assertTrue(bw.writes.isEmpty())
    }
}
