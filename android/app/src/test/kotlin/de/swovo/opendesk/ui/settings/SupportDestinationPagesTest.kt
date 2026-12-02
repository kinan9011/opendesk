package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.CredentialSpec
import de.swovo.opendesk.core.settings.channels.Destination
import de.swovo.opendesk.core.settings.channels.DestinationDraft
import de.swovo.opendesk.core.settings.channels.DestinationEdit
import de.swovo.opendesk.core.settings.channels.DestinationRules.Who
import de.swovo.opendesk.core.settings.channels.FoundChannel
import de.swovo.opendesk.core.stores.settings.PeopleChoices
import de.swovo.opendesk.core.stores.settings.PersonChoice
import de.swovo.opendesk.core.stores.settings.TeamChoice
import de.swovo.opendesk.core.stores.settings.channels.Discovery
import de.swovo.opendesk.core.stores.settings.channels.DestinationsState
import de.swovo.opendesk.core.stores.settings.channels.SupportProvider
import de.swovo.opendesk.core.stores.settings.channels.SupportProviders
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class SupportDestinationPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private val connection = obj("""{"id":"sc1","provider":"slackco","name":"Support Slack","external_account_name":"Acme HQ","external_account_handle":"","health_status":"healthy","health_detail":""}""")
    private val providers = SupportProviders(listOf(SupportProvider("slackco", "SlackCo", listOf(CredentialSpec("bot_token", "Bot token", true)), true)), loaded = true)
    private fun d(id: String = "d1", channel: String = "C100", team: String? = "t1", conditions: Int = 0, minRole: String = "agent", allowed: List<String> = emptyList()) =
        Destination(id, "sc1", team, null, channel, "general", false, "route", conditions, listOf("customer_replies", "agent_replies"), true, true, "", "standard", minRole, allowed)
    private val people = PeopleChoices(
        true, listOf(PersonChoice("u2", "Dana Admin", "d@x.co", Role.Admin), PersonChoice("u3", "Al Agent", "a@x.co", Role.Agent), PersonChoice("u4", "Vi Viewer", "v@x.co", Role.Viewer)),
        null, listOf(TeamChoice("t1", "Billing", false), TeamChoice("t3", "Secret", true)), null,
    )
    private var createAnswer: String? = null
    private var deleteAnswer: String? = null
    private var savedBase: Destination? = null
    private var state by mutableStateOf(DestinationsState())
    private val actions get() = DestinationActions(
        { id -> state = state.copy(open = id) }, { log += "discover:$it" }, { log += "people" },
        { draft -> log += "create:${draft.channel?.id}:${draft.teamId}:${draft.priority}:${draft.includeNotes}"; createAnswer }, { id, e, b -> savedBase = b; log += "save:$id:${e.who}:${e.mode}:${e.mirror.sorted()}:${e.allowed}:${e.includeNotes}:${e.length}:${e.personality}"; null },
        { id -> log += "delete:$id"; deleteAnswer }, { log += "retry" }, { log += "web" },
    )
    private fun page(items: List<Destination> = listOf(d()), canWrite: Boolean = true, discovery: Map<String, Discovery> = emptyMap(), key: Any = "s1") {
        state = DestinationsState(items, loaded = true, people = people, discovery = discovery)
        rule.setContent { OpendeskTheme { SupportChannelsPage(SpecListState(listOf(connection), loaded = true), providers, canWrite, SupportChannelActions({ _, _, _ -> null }, { null }, { null }, {}, {}), key, destinations = state, destinationActions = actions) } }
    }

    @Test fun theSectionAppearsPerConnectionForAdminsOnly() {
        page(canWrite = false)
        rule.onNodeWithTag("dest-title-sc1").assertIsDisplayed(); rule.onNodeWithTag("dest-d1").assertIsDisplayed()
        for (t in listOf("dest-add-sc1", "dest-edit-d1", "dest-remove-d1")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun anAlreadyAddedChannelIsTextNotAButton() {
        page(discovery = mapOf("sc1" to Discovery(loaded = true, items = listOf(FoundChannel("C100", "general"), FoundChannel("C200", "escalations")))))
        rule.onNodeWithTag("dest-add-sc1").performClick(); rule.waitForIdle()
        assertEquals(listOf("discover:sc1", "people"), log)
        rule.onNodeWithTag("dest-used-C100").assertIsDisplayed(); rule.onNodeWithTag("dest-channel-C100").assertDoesNotExist(); rule.onNodeWithTag("dest-channel-C200").assertIsDisplayed()
    }

    @Test fun aFailedDiscoveryIsAnErrorWithTryAgainNeverNoChannels() {
        page(discovery = mapOf("sc1" to Discovery(loaded = true, error = "Couldn't load the channels from the provider. Try again.")))
        rule.onNodeWithTag("dest-add-sc1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Couldn't load the channels from the provider. Try again.").assertIsDisplayed(); rule.onNodeWithTag("dest-found-empty-sc1").assertDoesNotExist()
        rule.onNodeWithTag("dest-found-retry-sc1").performClick(); assertTrue("discover:sc1" in log)
    }

    @Test fun theFormOffersOnlyPublicTeamsAndCreatesWithTheChoices() {
        page(discovery = mapOf("sc1" to Discovery(loaded = true, items = listOf(FoundChannel("C200", "escalations")))))
        rule.onNodeWithTag("dest-add-sc1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("dest-team-t1").assertIsDisplayed(); rule.onNodeWithTag("dest-team-t3").assertDoesNotExist()
        rule.onNodeWithTag("dest-channel-C200").performClick(); rule.onNodeWithTag("dest-team-t1").performClick(); rule.onNodeWithTag("dest-priority-high").performClick(); rule.onNodeWithTag("dest-new-notes").performClick()
        rule.onNodeWithTag("dest-create").performClick(); rule.waitForIdle()
        assertEquals("create:C200:t1:high:true", log.last())
    }

    @Test fun createIsOffTillAChannelIsPicked() {
        page(discovery = mapOf("sc1" to Discovery(loaded = true, items = listOf(FoundChannel("C200", "escalations")))))
        rule.onNodeWithTag("dest-add-sc1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("dest-create").performClick(); rule.waitForIdle()
        assertTrue("nothing was created", log.none { it.startsWith("create") })
    }

    @Test fun whoMayActShowsChosenPeopleChipsAndNeverAViewer() {
        page(listOf(d(minRole = "agent", allowed = listOf("u3"))))
        rule.onNodeWithTag("dest-edit-d1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("dest-aud-d1-user-u2").assertIsDisplayed(); rule.onNodeWithTag("dest-aud-d1-user-u3").assertIsDisplayed(); rule.onNodeWithTag("dest-aud-d1-user-u4").assertDoesNotExist()
        rule.onNodeWithTag("dest-aud-d1-user-u2").performClick(); rule.onNodeWithTag("dest-save-d1").performClick(); rule.waitForIdle()
        assertEquals("save:d1:Chosen:route:[agent_replies, customer_replies]:[u3, u2]:false:standard:", log.last())
    }

    @Test fun theConditionsRowOpensTheWebAndNeverEditsThem() {
        page(listOf(d(conditions = 3)))
        rule.onNodeWithTag("dest-edit-d1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("dest-conditions-d1").assertIsDisplayed()
        rule.onNodeWithTag("dest-conditions-web-d1").performClick()
        assertEquals(listOf("people", "web"), log)
    }

    @Test fun theDeleteConfirmNamesWhatLeaves() {
        page()
        rule.onNodeWithTag("dest-remove-d1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Its thread links in opendesk are removed", substring = true).assertIsDisplayed(); rule.onNodeWithText("Nothing is deleted at the provider", substring = true).assertIsDisplayed()
        assertTrue(log.none { it.startsWith("delete") })
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals("delete:d1", log.last())
    }

    @Test fun noControlIsInert() {
        page()
        rule.onNodeWithTag("dest-edit-d1").performClick(); rule.waitForIdle()
        // Every control of the form changes the draft (Save is off until one does) and the saved edit carries it.
        rule.onNodeWithTag("dest-save-d1").assertIsDisplayed()
        for (t in listOf("dest-notes-d1", "dest-mode-copy-d1", "dest-mirror-status_changes-d1", "dest-who-admins-d1", "dest-summary-d1", "dest-warnings-d1", "dest-length-brief-d1")) rule.onNodeWithTag(t).performClick()
        rule.onNodeWithTag("dest-personality-d1").performTextInput("warm")
        rule.onNodeWithTag("dest-save-d1").performClick(); rule.waitForIdle()
        assertEquals("save:d1:AdminsOnly:copy:[agent_replies, customer_replies, status_changes]:[]:true:brief:warm", log.last())
    }

    @Test fun aRefusalIsAnnouncedAtOnce() {
        createAnswer = "That channel already has a destination."
        page(discovery = mapOf("sc1" to Discovery(loaded = true, items = listOf(FoundChannel("C200", "escalations")))))
        rule.onNodeWithTag("dest-add-sc1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("dest-channel-C200").performClick(); rule.onNodeWithTag("dest-create").performClick(); rule.waitForIdle()
        val node = rule.onNodeWithText("That channel already has a destination.").fetchSemanticsNode()
        assertNotNull(node); assertEquals(LiveRegionMode.Assertive, node.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test fun aFormOfAnotherStoreCarriesNothingOver() {
        var key by mutableStateOf<Any>("s1")
        state = DestinationsState(listOf(d()), loaded = true, people = people)
        rule.setContent { OpendeskTheme { SupportChannelsPage(SpecListState(listOf(connection), loaded = true), providers, true, SupportChannelActions({ _, _, _ -> null }, { null }, { null }, {}, {}), key, destinations = state, destinationActions = actions) } }
        rule.onNodeWithTag("dest-edit-d1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("dest-personality-d1").performTextInput("typed")
        key = "s2"; state = state.copy(open = null); rule.waitForIdle()
        rule.onNodeWithTag("dest-personality-d1").assertDoesNotExist()
    }

    @Test fun saveIsOffUntilAnEditAndARowReadAgainUnderTheFormIsNotAnEdit() {
        page(listOf(d()))
        rule.onNodeWithTag("dest-edit-d1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("dest-save-d1").assertIsNotEnabled()
        // Somebody else changed the notes: the row is read again under the open form. Still no edit of ours.
        state = state.copy(items = listOf(d().copy(includeNotes = true))); rule.waitForIdle()
        rule.onNodeWithTag("dest-save-d1").assertIsNotEnabled()
        rule.onNodeWithTag("dest-length-brief-d1").performClick(); rule.onNodeWithTag("dest-save-d1").assertIsEnabled().performClick(); rule.waitForIdle()
        assertEquals("the form hands over the row it opened from, not the newer one", false, savedBase!!.includeNotes)
    }

    @Test fun aRemoveWhileAnotherRecordSavesKeepsTheDialogAndSaysSo() {
        deleteAnswer = de.swovo.opendesk.core.stores.settings.SettingsText.BUSY
        page()
        rule.onNodeWithTag("dest-remove-d1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Its thread links in opendesk are removed", substring = true).assertIsDisplayed()
        rule.onNodeWithText(de.swovo.opendesk.core.stores.settings.SettingsText.BUSY).assertIsDisplayed()
    }
}
