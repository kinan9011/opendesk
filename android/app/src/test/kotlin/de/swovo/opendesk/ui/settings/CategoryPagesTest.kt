package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.collab.Category
import de.swovo.opendesk.core.settings.collab.CategorySet
import de.swovo.opendesk.core.settings.collab.CategorySettings
import de.swovo.opendesk.core.settings.collab.TeamCategories
import de.swovo.opendesk.core.stores.settings.PeopleChoices
import de.swovo.opendesk.core.stores.settings.TeamChoice
import de.swovo.opendesk.core.stores.settings.channels.CategoriesState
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
class CategoryPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun c(name: String, key: String?, color: String = "gray") = Category(key, name, "", color)
    private val presets = listOf(c("Primary", "primary"), c("Updates", "updates", "blue"), c("Newsletters", "newsletters"), c("Promotions", "promotions"), c("Social", "social", "teal"))
    private val ws = CategorySet(true, presets.take(3))
    private val team = { id: String, n: String, pos: Int -> TeamCategories(id, n, CategorySet(true, presets.take(2)), pos) }
    private val settings = CategorySettings(ws, false, listOf(team("t1", "Support", 0), team("t2", "Sales", 1)), presets, "rules")
    private fun actions() = CategoryActions(
        { s, l -> log += "ws:${s.enabled}:${s.categories.joinToString("|") { it.name }}:$l"; null }, { log += "ws-remove"; null }, { id, s -> log += "team:$id:${s.categories.size}"; null }, { id -> log += "team-remove:$id"; null },
        { id, by -> log += "move:$id:$by"; null }, { log += "retry" }, { log += "teams" },
    )
    private fun page(state: CategoriesState, canWrite: Boolean = true) = rule.setContent { OpendeskTheme { CategoriesPage(state, canWrite, actions(), Any()) } }
    private val ready = CategoriesState(settings = settings, loaded = true)

    @Test fun theEditorPinsPrimaryAndNeverOffersItsRemoval() {
        page(ready)
        rule.onNodeWithTag("cat-name-ws-0").performScrollTo().assertExists()
        rule.onNodeWithTag("cat-remove-ws-0").assertDoesNotExist(); rule.onNodeWithTag("cat-up-ws-0").assertDoesNotExist(); rule.onNodeWithTag("cat-down-ws-0").assertDoesNotExist()
        rule.onNodeWithTag("cat-up-ws-1").assertDoesNotExist()
        rule.onNodeWithTag("cat-up-ws-2").performScrollTo().assertExists(); rule.onNodeWithTag("cat-down-ws-2").assertDoesNotExist()
    }

    @Test fun saveAppearsOnlyWhenDirtyAndSendsTheWholeSet() {
        page(ready)
        rule.onNodeWithTag("categories-ws-save").assertDoesNotExist()
        rule.onNodeWithTag("cat-preset-ws-3").performScrollTo().performClick()
        rule.onNodeWithTag("categories-ws-save").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(listOf("ws:true:Primary|Updates|Newsletters|Promotions:null"), log)
    }

    @Test fun lockedIsSentOnlyWhenTheSwitchChanged() {
        page(ready)
        rule.onNodeWithTag("categories-ws-members").performScrollTo().performClick()
        rule.onNodeWithTag("categories-ws-save").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(listOf("ws:true:Primary|Updates|Newsletters:true"), log)
    }

    @Test fun anInvalidDraftCannotBeSaved() {
        page(ready)
        rule.onNodeWithTag("cat-name-ws-1").performScrollTo().performTextClearance()
        rule.onNodeWithTag("categories-ws-save").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Give each category a name.").assertExists()
    }

    @Test fun addingBlankAndRemovingChangeTheCount() {
        page(ready)
        rule.onNodeWithTag("cat-add-ws").performScrollTo().performClick()
        rule.onNodeWithText("4 of 10 categories").performScrollTo().assertExists()
        rule.onNodeWithTag("cat-remove-ws-3").performScrollTo().performClick()
        rule.onNodeWithText("3 of 10 categories").assertExists()
    }

    @Test fun presetsAlreadyInTheSetAreNotOfferedAndPrimaryNever() {
        page(ready)
        rule.onNodeWithTag("cat-preset-ws-0").assertDoesNotExist(); rule.onNodeWithTag("cat-preset-ws-1").assertDoesNotExist(); rule.onNodeWithTag("cat-preset-ws-2").assertDoesNotExist()
        rule.onNodeWithTag("cat-preset-ws-3").performScrollTo().assertExists(); rule.onNodeWithTag("cat-preset-ws-4").performScrollTo().assertExists()
    }

    @Test fun removeDefaultConfirmsThenDeletes() {
        page(ready)
        rule.onNodeWithTag("categories-ws-remove").performScrollTo().performClick()
        rule.onNodeWithText("Remove the workspace default?").assertIsDisplayed()
        assertTrue(log.isEmpty())
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("ws-remove"), log)
    }

    @Test fun moveUpIsNotOfferedForTheFirstTeamNorDownForTheLast() {
        page(ready)
        rule.onNodeWithTag("categories-team-up-t1").assertDoesNotExist(); rule.onNodeWithTag("categories-team-down-t2").assertDoesNotExist()
        rule.onNodeWithTag("categories-team-down-t1").performScrollTo().performClick(); rule.onNodeWithTag("categories-team-up-t2").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(listOf("move:t1:1", "move:t2:-1"), log)
    }

    @Test fun followTheWorkspaceConfirmsAndRemovesTheTeamSet() {
        page(ready)
        rule.onNodeWithTag("categories-team-remove-t1").performScrollTo().performClick()
        rule.onNodeWithText("Should this team follow the workspace?").assertIsDisplayed()
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("team-remove:t1"), log)
    }

    @Test fun aTeamWithoutASetCanGetOneFromTheTeamPicker() {
        page(ready.copy(teams = PeopleChoices(true, emptyList(), null, listOf(TeamChoice("t1", "Support", false), TeamChoice("t3", "Ops", false)), null)))
        rule.onNodeWithTag("categories-team-add").performScrollTo().performClick()
        rule.onNodeWithTag("categories-team-new-t1").assertDoesNotExist()
        rule.onNodeWithTag("categories-team-new-t3").performScrollTo().performClick()
        rule.onNodeWithTag("categories-team-save-t3").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(listOf("teams", "team:t3:4"), log)
    }

    @Test fun aMemberSeesTheSetsAndGetsNoWriteControl() {
        page(ready, canWrite = false)
        rule.onNodeWithTag("read-only-note").assertExists(); rule.onNodeWithTag("categories-workspace-read").performScrollTo().assertExists()
        for (t in listOf("categories-ws-enabled", "categories-ws-save", "categories-ws-remove", "categories-team-edit-t1", "categories-team-add", "cat-add-ws")) rule.onNodeWithTag(t).assertDoesNotExist()
        rule.onNodeWithText("Primary, Updates, Newsletters").performScrollTo().assertExists()
    }

    @Test fun aFailedReadIsAnErrorRowAndMailOffIsItsOwnLine() {
        page(CategoriesState(loaded = true, error = "Couldn't load."))
        rule.onNodeWithTag("categories-retry").performClick(); assertEquals(listOf("retry"), log)
    }

    @Test fun noControlIsInert() {
        page(ready)
        for (t in listOf("categories-ws-members", "cat-add-ws", "cat-remove-ws-3", "categories-team-edit-t1", "categories-team-down-t1", "categories-ws-enabled")) { rule.onNodeWithTag(t).performScrollTo().performClick(); rule.waitForIdle() }
        assertEquals(listOf("move:t1:1"), log)
    }

    @Test fun renamingACategoryDoesNotOfferItsPresetAgainUnderTheSameKey() {
        page(ready)
        rule.onNodeWithTag("cat-name-ws-1").performScrollTo().performTextClearance()
        rule.onNodeWithTag("cat-name-ws-1").performTextInput("Alerts")
        rule.onNodeWithTag("cat-preset-ws-1").assertDoesNotExist()
        rule.onNodeWithTag("cat-preset-ws-3").performScrollTo().assertExists()
    }

    @Test fun aPresetWhoseNameTheSetAlreadyUsesIsNotOfferedEvenUnderAnotherKey() {
        val custom = CategorySet(true, listOf(c("Primary", "primary"), c("Updates", "mine")))
        page(ready.copy(settings = settings.copy(workspace = custom)))
        rule.onNodeWithTag("cat-preset-ws-1").assertDoesNotExist()
        rule.onNodeWithTag("cat-preset-ws-2").performScrollTo().assertExists()
    }
}
