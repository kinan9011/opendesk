package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.botlook.BotLooks
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class BotPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private var next: String? = null
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun bot(id: String, name: String = "Support", isDefault: Boolean = false, usage: String = """{"widgets":[],"mailboxes":[],"api_keys":[]}""", look: String = BotLooks.OLLIE.toJson().toString(), instructions: String = "") =
        obj("""{"id":"$id","name":"$name","role":"Support assistant","language":"","look":$look,"image_url":null,"is_default":$isDefault,"position":0,"usage":$usage,
            "personality":{"tone":"friendly","custom_tone":"","instructions":"$instructions","reply_length":"short","emoji":"none","greeting":"","handoff_message":"","blocked_topics":[],"sign_off":""}}""")
    private val list = ListActions(
        { log += "open:$it" }, { log += "close" }, { e -> log += "save:${e.entries.joinToString { (k, v) -> "$k=$v" }}"; null },
        { id, e -> log += "change:$id"; null }, { id -> log += "delete:$id"; null }, { id, by -> log += "move:$id:$by"; null },
    )
    private val actions = BotActions(list, { id -> log += "duplicate:$id"; next }, { id -> log += "default:$id"; next })
    private fun page(state: SpecListState, canWrite: Boolean = true) = rule.setContent { OpendeskTheme { BotsPage(state, canWrite, actions, { log += "web" }, "s1") } }
    private fun items(vararg b: JsonObject) = SpecListState(b.toList(), loaded = true)

    @Test fun aViewerOrAgentGetsNoControls() {
        page(items(bot("b1", "Ollie", true), bot("b2")), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (t in listOf("bot-new", "bot-web", "bot-edit-b2", "bot-default-b2", "bot-duplicate-b2", "bot-up-b2", "bot-down-b1", "bot-delete-b2")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun theDefaultBotHasNoMakeDefaultAndNoDelete() {
        page(items(bot("b1", "Ollie", true), bot("b2")))
        rule.onNodeWithTag("bot-default-b1").assertDoesNotExist()
        rule.onNodeWithTag("bot-delete-b1").assertDoesNotExist()
        rule.onNodeWithTag("bot-default-b2").assertIsDisplayed()
        rule.onNodeWithTag("bot-delete-b2").assertIsDisplayed()
    }

    @Test fun moveUpIsNotDrawnOnTheFirstBotAndMoveDownNotOnTheLast() {
        page(items(bot("b1", "Ollie", true), bot("b2"), bot("b3")))
        rule.onNodeWithTag("bot-up-b1").assertDoesNotExist()
        rule.onNodeWithTag("bot-down-b3").assertDoesNotExist()
        rule.onNodeWithTag("bot-down-b1").assertIsDisplayed()
        rule.onNodeWithTag("bot-up-b3").assertIsDisplayed()
        rule.onNodeWithTag("bot-up-b2").performClick(); rule.waitForIdle()
        assertEquals(listOf("move:b2:-1"), log)
    }

    @Test fun aSingleBotCanMoveNowhere() {
        page(items(bot("b1", "Ollie", true)))
        for (t in listOf("bot-up-b1", "bot-down-b1")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun aBotThatAnswersSomewhereIsNotOfferedForDeletionAndSaysWhy() {
        page(items(bot("b1", "Ollie", true), bot("b2", usage = """{"widgets":[{"id":"w1","name":"Help widget","brand_id":"x"}],"mailboxes":[{"id":"m1","name":"Sales","email":"sales@acme.com"}],"api_keys":[]}""")))
        rule.onNodeWithTag("bot-delete-b2").assertDoesNotExist()
        rule.onNodeWithTag("bot-delete-hint-b2").assertIsDisplayed()
    }

    @Test fun theConfirmNamesTheBotAndNothingIsDeletedBeforeIt() {
        page(items(bot("b1", "Ollie", true), bot("b2", "Billing bot")))
        rule.onNodeWithTag("bot-delete-b2").performClick(); rule.waitForIdle()
        rule.onNodeWithText("The bot “Billing bot”", substring = true).assertIsDisplayed()
        assertTrue(log.none { it.startsWith("delete") })
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("delete:b2"), log)
    }

    @Test fun makeDefaultAndDuplicateAreTheStoresCalls() {
        page(items(bot("b1", "Ollie", true), bot("b2")))
        rule.onNodeWithTag("bot-default-b2").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("bot-duplicate-b2").performClick(); rule.waitForIdle()
        assertEquals(listOf("default:b2", "duplicate:b2"), log)
    }

    @Test fun aSecondTapWhileTheFirstRunsShowsNoFalseError() {
        next = SettingsText.BUSY
        page(items(bot("b1", "Ollie", true), bot("b2")))
        rule.onNodeWithTag("bot-duplicate-b2").performClick(); rule.waitForIdle()
        rule.onNodeWithText(SettingsText.BUSY).assertDoesNotExist()
        next = "Couldn't reach the server."
        rule.onNodeWithTag("bot-duplicate-b2").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Couldn't reach the server.").assertIsDisplayed()
    }

    @Test fun hostileNamesRolesAndUsageArePlainText() {
        page(items(bot("b1", "Ol<b>x</b>‮ie", true, usage = """{"widgets":[{"id":"w1","name":"W<i>1</i>‮","brand_id":"x"}],"mailboxes":[],"api_keys":[]}""")))
        rule.onNodeWithText("Ol<b>x</b>ie").assertIsDisplayed()
        rule.onNodeWithTag("bot-b1").assertIsDisplayed()
    }

    @Test fun anImageLookIsDrawnAsBuiltAndTheEditorSaysThePictureIsOnTheWeb() {
        val image = BotLooks.OLLIE.copy(kind = "image").toJson().toString()
        val record = bot("b2", look = image)
        page(SpecListState(listOf(record), loaded = true, open = OpenRecord("b2", 1, record)))
        rule.onNodeWithTag("bot-face-b2").assertIsDisplayed()
        rule.onNodeWithTag("look-image-note").performScrollTo().assertIsDisplayed()
    }

    @Test fun theLookEditorChangesTheLookThroughTheFormAndOnlyThen() {
        val record = bot("b2")
        page(SpecListState(listOf(record), loaded = true, open = OpenRecord("b2", 1, record)))
        rule.onNodeWithTag("bot-form-save").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("look-eyes-happy").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("bot-form-save").performScrollTo().assertIsEnabled().performClick(); rule.waitForIdle()
        val saved = log.single { it.startsWith("save:") }
        assertTrue(saved, saved.contains("look=Obj(") && saved.contains("\"eyes\":\"happy\""))
        assertTrue("nothing else was sent", !saved.contains("name=") && !saved.contains("personality"))
    }

    @Test fun aHexBoxThatIsNotAColourDoesNotChangeTheLook() {
        val record = bot("b2")
        page(SpecListState(listOf(record), loaded = true, open = OpenRecord("b2", 1, record)))
        rule.onNodeWithTag("look-hex-accent").performScrollTo().performTextInput("zz")
        rule.waitForIdle()
        rule.onNodeWithTag("bot-form-save").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Use a colour like #7c5cf2.").assertExists()
        rule.onNodeWithText("look.accent must be a #rrggbb colour").assertDoesNotExist() // the look never held the typed text
    }

    @Test fun anEmojiLookNeedsOneEmoji() {
        val record = bot("b2", look = BotLooks.OLLIE.copy(kind = "emoji", emoji = "🦊").toJson().toString())
        page(SpecListState(listOf(record), loaded = true, open = OpenRecord("b2", 1, record)))
        rule.onNodeWithTag("look-emoji").performScrollTo().performTextInput("abc")
        rule.waitForIdle()
        rule.onNodeWithText("Use one emoji.").assertIsDisplayed()
        rule.onNodeWithTag("bot-form-save").performScrollTo().assertIsNotEnabled()
    }

    @Test fun aFormOpenedAgainStartsFromTheCurrentBot() {
        var state by androidx.compose.runtime.mutableStateOf(SpecListState(listOf(bot("b2", "Old name")), loaded = true, open = OpenRecord("b2", 1, bot("b2", "Old name"))))
        rule.setContent { OpendeskTheme { BotsPage(state, true, actions, {}, "s1") } }
        rule.onNodeWithTag("bot-form-name").performScrollTo().assertTextContains("Old name")
        state = SpecListState(listOf(bot("b2", "New name")), loaded = true, open = OpenRecord("b2", 2, bot("b2", "New name")))
        rule.waitForIdle()
        rule.onNodeWithTag("bot-form-name").performScrollTo().assertTextContains("New name")
    }

    @Test fun typedInstructionsDoNotSurviveAnotherBot() {
        var state by androidx.compose.runtime.mutableStateOf(SpecListState(listOf(bot("b2"), bot("b3", "Sales")), loaded = true, open = OpenRecord("b2", 1, bot("b2"))))
        rule.setContent { OpendeskTheme { BotsPage(state, true, actions, {}, "s1") } }
        rule.onNodeWithTag("bot-form-personality.instructions").performScrollTo().performTextInput("secret playbook")
        rule.waitForIdle()
        state = SpecListState(listOf(bot("b2"), bot("b3", "Sales")), loaded = true, open = OpenRecord("b3", 2, bot("b3", "Sales")))
        rule.waitForIdle()
        rule.onNodeWithText("secret playbook").assertDoesNotExist()
    }

    @Test fun theUsageOfTheOpenBotIsListedAsPlainText() {
        val record = bot("b2", usage = """{"widgets":[{"id":"w1","name":"Help widget","brand_id":"x"}],"mailboxes":[{"id":"m1","name":"Sales","email":"sales@acme.com"}],"api_keys":[{"id":"k1","name":"CI key"}]}""")
        page(SpecListState(listOf(record), loaded = true, open = OpenRecord("b2", 1, record)))
        rule.onNodeWithText("Widget: Help widget").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Mailbox: Sales (sales@acme.com)").assertExists()
        rule.onNodeWithText("API key: CI key").assertExists()
    }

    @Test fun theUsageIsBoundedAtTwentyLinesPerKind() {
        val many = (1..25).joinToString(",", "[", "]") { "{\"id\":\"w$it\",\"name\":\"W$it\",\"brand_id\":\"x\"}" }
        val record = bot("b2", usage = "{\"widgets\":$many,\"mailboxes\":[],\"api_keys\":[]}")
        assertEquals(20, botUsageLines(record).size)
    }

    @Test fun aNewBotStartsFromTheDefaultsItWillSend() {
        page(SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 1, JsonObject(emptyMap()))))
        rule.onNodeWithTag("bot-form-name").performScrollTo().performTextInput("Billing")
        rule.onNodeWithTag("bot-form-save").performScrollTo().assertIsEnabled().performClick(); rule.waitForIdle()
        val saved = log.single { it.startsWith("save:") }
        assertTrue(saved, saved.contains("look=Obj(") && saved.contains("personality.tone=Pick(value=friendly)") && saved.contains("personality.reply_length=Pick(value=short)") && saved.contains("personality.emoji=Pick(value=none)"))
    }

    @Test fun anEmptyListSaysSoOnlyWhenItLoaded() {
        page(SpecListState(emptyList(), loaded = false))
        rule.onNodeWithTag("bots-empty").assertDoesNotExist()
    }

    @Test fun aLongTypedEmojiIsCutBetweenCodePointsAndTheBoxAndTheLookAreTheSameValue() {
        val record = bot("b2", look = BotLooks.OLLIE.copy(kind = "emoji", emoji = "\uD83E\uDD8A").toJson().toString())
        page(SpecListState(listOf(record), loaded = true, open = OpenRecord("b2", 1, record)))
        rule.onNodeWithTag("look-emoji").performScrollTo().performTextInput("\uD83E\uDD8A".repeat(12))
        rule.waitForIdle()
        rule.onNodeWithTag("look-emoji").assert(androidx.compose.ui.test.hasText("\uD83E\uDD8A".repeat(8), substring = true) and !androidx.compose.ui.test.hasText("\uD83E\uDD8A".repeat(9), substring = true))
        rule.onNodeWithText("Use one emoji.").assertDoesNotExist()
        rule.onNodeWithTag("bot-form-save").performScrollTo().assertIsEnabled()
    }

    @Test fun anExistingBotStillOffersTheCustomToneWithItsBox() {
        val record = bot("b2")
        page(SpecListState(listOf(record), loaded = true, open = OpenRecord("b2", 1, record)))
        rule.onNodeWithTag("bot-form-personality.tone-custom").performScrollTo().assertExists()
        rule.onNodeWithTag("bot-form-personality.custom_tone").performScrollTo().assertExists()
    }

    @Test fun aNewBotOffersNoCustomTone() {
        page(SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 1, JsonObject(emptyMap()))))
        rule.onNodeWithTag("bot-form-personality.tone-warm").performScrollTo().assertExists()
        rule.onNodeWithTag("bot-form-personality.tone-custom").assertDoesNotExist()
    }
}
