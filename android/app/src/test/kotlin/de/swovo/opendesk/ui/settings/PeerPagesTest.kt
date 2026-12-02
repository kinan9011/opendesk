package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.agent.PeerAccount
import de.swovo.opendesk.core.settings.agent.PeerPerson
import de.swovo.opendesk.core.settings.agent.PeerSettings
import de.swovo.opendesk.core.stores.settings.PeopleChoices
import de.swovo.opendesk.core.stores.settings.PersonChoice
import de.swovo.opendesk.core.stores.settings.agent.PeerAsk
import de.swovo.opendesk.core.stores.settings.agent.PeerState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class PeerPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private val all = SettingsPage.entries.map { it.id }.toSet()
    private val settings = PeerSettings(true, false, "chosen", listOf(PeerPerson("u2", "Leo", "leo@example.test")), emptyList(), true, "summary", listOf(PeerAccount("a1", "me@example.test", "", "google", "summary", false)), "Be careful.")
    private fun actions(admin: Boolean = false, menu: Set<String> = all, save: String? = null) = PeerActions(
        { f -> log += "edit:" + f(settings).let { n -> listOf(n.enabled, n.shareWith, n.allAccounts, n.defaultMode, n.rules).joinToString(",") } }, { id, m -> log += "mode:$id:$m" }, { log += "discard" }, { log += "save"; save },
        { log += "retry" }, { log += "people" }, { log += "more" }, menu, { log += "page:$it" }, admin, "u1",
    )
    private fun page(state: PeerState, canWrite: Boolean = true, a: PeerActions = actions()) = rule.setContent { OpendeskTheme { PeerPage(state, canWrite, a, Any()) } }
    private val ready = PeerState(loaded = true, settings = settings, draft = settings, asksLoaded = true)

    @Test fun aFailedReadHasItsOwnLineAndRetry() {
        page(PeerState(loaded = true, error = "Couldn't load."))
        rule.onNodeWithTag("peer-retry").performClick()
        assertEquals(listOf("retry"), log); rule.onNodeWithTag("peer-enabled").assertDoesNotExist()
    }

    @Test fun mailOffAndWorkspaceOffAreDifferentLines() {
        page(PeerState(loaded = true, mailOff = true))
        rule.onNodeWithText("Mail isn't on").assertIsDisplayed()
    }

    @Test fun anAdminGetsALinkToAiSettingsWhenTheWorkspaceIsOff() {
        val off = settings.copy(available = false)
        page(PeerState(loaded = true, settings = off, draft = off), a = actions(admin = true))
        rule.onNodeWithTag("peer-open-ai").performClick()
        assertEquals(listOf("page:ws/ai"), log)
    }

    @Test fun aMemberGetsNoLink() {
        val off = settings.copy(available = false)
        page(PeerState(loaded = true, settings = off, draft = off))
        rule.onNodeWithTag("peer-open-ai").assertDoesNotExist()
        rule.onNodeWithText("An admin can allow it in Settings, AI.").assertExists()
    }

    @Test fun theSwitchAndEveryChoiceChangeTheDraftNotTheServer() {
        page(ready)
        rule.onNodeWithTag("peer-enabled").performScrollTo().performClick()
        rule.onNodeWithTag("peer-share-everyone").performScrollTo().performClick()
        rule.onNodeWithTag("peer-scope-chosen").performScrollTo().performClick()
        rule.onNodeWithTag("peer-default-verbatim").performScrollTo().performClick()
        rule.onNodeWithTag("peer-account-a1-none").performScrollTo().performClick()
        assertEquals(listOf("edit:true,chosen,true,summary,Be careful.", "edit:false,everyone,true,summary,Be careful.", "edit:false,chosen,false,summary,Be careful.", "edit:false,chosen,true,verbatim,Be careful.", "mode:a1:none"), log)
    }

    @Test fun saveAndDiscardAppearOnlyWhenDirty() {
        page(ready)
        rule.onNodeWithTag("peer-save").assertDoesNotExist(); rule.onNodeWithTag("peer-discard").assertDoesNotExist()
    }

    @Test fun saveAndDiscardWorkWhenDirty() {
        page(ready.copy(draft = settings.copy(rules = "Changed")))
        rule.onNodeWithTag("peer-save").performScrollTo().performClick()
        rule.onNodeWithTag("peer-discard").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("save", "discard"), log)
    }

    @Test fun chosenPeopleAreShownAndThePickerListsThePeopleOfTheWorkspace() {
        page(ready.copy(people = PeopleChoices(true, listOf(PersonChoice("u1", "Ada", "a", de.swovo.opendesk.core.model.Role.Agent), PersonChoice("u2", "Leo", "l", de.swovo.opendesk.core.model.Role.Agent), PersonChoice("u3", "Mia", "m", de.swovo.opendesk.core.model.Role.Agent)), null, emptyList(), null)))
        rule.onNodeWithTag("peer-user-u2").performScrollTo().assertExists()
        rule.onNodeWithTag("peer-pick").performScrollTo().performClick()
        assertEquals(listOf("people"), log)
        rule.onNodeWithTag("peer-aud-user-u3").performScrollTo().assertExists()
        rule.onNodeWithTag("peer-aud-user-u1").assertDoesNotExist()
    }

    @Test fun aViewerGetsNoControlsButSeesTheSettings() {
        page(ready.copy(draft = settings.copy(rules = "Changed")), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertExists()
        rule.onNodeWithTag("peer-save").assertDoesNotExist(); rule.onNodeWithTag("peer-pick").assertDoesNotExist(); rule.onNodeWithTag("peer-suggest").assertDoesNotExist()
        rule.onNodeWithTag("peer-enabled").performScrollTo().performClick()
        assertTrue("a read-only role changes nothing", log.isEmpty())
    }

    @Test fun asksAreTextWithTheirResultAndAShowMore() {
        page(ready.copy(asks = listOf(PeerAsk("k1", "Leo", "What did Maya decide?", "She agreed.", "answered", 2)), asksMore = true))
        rule.onNodeWithText("What did Maya decide?").performScrollTo().assertExists()
        rule.onNodeWithText("Leo · Answered").performScrollTo().assertExists()
        rule.onNodeWithTag("peer-asks-more").performScrollTo().performClick()
        assertEquals(listOf("more"), log)
    }

    @Test fun noControlIsInert() {
        page(ready.copy(draft = settings.copy(rules = "x")))
        for (t in listOf("peer-enabled", "peer-share-everyone", "peer-scope-all", "peer-default-none", "peer-account-a1-verbatim", "peer-suggest", "peer-pick", "peer-save", "peer-discard")) {
            log.clear(); rule.onNodeWithTag(t).performScrollTo().performClick(); rule.waitForIdle(); assertTrue("$t did nothing", log.isNotEmpty())
        }
    }

    @Test fun theChangedElsewhereLineIsShownOnlyForADirtyDraft() {
        page(ready.copy(draft = settings.copy(rules = "x"), changedElsewhere = true))
        rule.onNodeWithTag("peer-elsewhere").performScrollTo().assertExists()
    }

    @Test fun noChangedElsewhereLineForACleanDraft() {
        page(ready.copy(changedElsewhere = true))
        rule.onNodeWithTag("peer-elsewhere").assertDoesNotExist()
    }
}
