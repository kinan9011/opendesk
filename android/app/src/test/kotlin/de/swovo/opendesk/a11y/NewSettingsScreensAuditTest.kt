package de.swovo.opendesk.a11y

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.stores.settings.agent.KnowledgeGap
import de.swovo.opendesk.core.stores.settings.agent.OverviewReport
import de.swovo.opendesk.core.stores.settings.agent.OverviewSetup
import de.swovo.opendesk.core.stores.settings.agent.OverviewState
import de.swovo.opendesk.core.stores.settings.agent.ReportDay
import de.swovo.opendesk.core.stores.settings.agent.ReviewItem
import de.swovo.opendesk.core.stores.settings.agent.SetupStep
import de.swovo.opendesk.core.stores.settings.agent.ToolUse
import de.swovo.opendesk.ui.settings.AgentOverviewPage
import de.swovo.opendesk.ui.settings.PeerActions
import de.swovo.opendesk.ui.settings.MailAccountActions
import de.swovo.opendesk.ui.settings.MailAccountsPage
import de.swovo.opendesk.ui.settings.CategoriesPage
import de.swovo.opendesk.ui.settings.CategoryActions
import de.swovo.opendesk.core.settings.collab.AccountAudience
import de.swovo.opendesk.core.settings.collab.Category
import de.swovo.opendesk.core.settings.collab.CategorySet
import de.swovo.opendesk.core.settings.collab.CategorySettings
import de.swovo.opendesk.core.settings.collab.MailAccountRow
import de.swovo.opendesk.core.settings.collab.TeamCategories
import de.swovo.opendesk.core.stores.settings.channels.CategoriesState
import de.swovo.opendesk.core.stores.settings.channels.MailAccountsState
import de.swovo.opendesk.ui.settings.PeerPage
import de.swovo.opendesk.core.settings.agent.PeerAccount
import de.swovo.opendesk.core.settings.agent.PeerPerson
import de.swovo.opendesk.core.settings.agent.PeerSettings
import de.swovo.opendesk.core.stores.settings.agent.PeerAsk
import de.swovo.opendesk.core.stores.settings.agent.PeerState
import de.swovo.opendesk.ui.settings.OverviewActions
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The settings pages W6b built, each composed over fixture state in light and dark at the three width classes (and the largest font on the narrowest and widest window), through the same semantics
 * audit as `ScreensAuditTest`. The page's own heading is audited (no demo frame is wrapped round it). Pages are added here as they are built; every built page of the wave must have a case.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35])
class NewSettingsScreensAuditTest(private val page: String, private val width: Int, private val dark: Boolean, private val fontScale: Float) {
    companion object {
        /** A page by name -> its composable over fixture state, and the choice controls it offers (each must say whether it is selected). */
        val pages: Map<String, Case> = mapOf(
            SettingsPage.AgentOverview.path to Case({ OverviewFixture() }, setOf("overview-range-7", "overview-range-30", "overview-range-90")),
            "brands/widget-form" to Case({ WidgetFormFixture() }, setOf("widget-topics-0-team-none", "widget-topics-0-team-t1", "widget-form-settings.attachment_types-png", "widget-form-settings.attachment_types-pdf")),
            SettingsPage.MailAccounts.path to Case({ AccountsFixture() }, setOf("account-vis-private-mine", "account-vis-shared-mine", "account-color-mine-gray", "account-color-mine-red")),
            SettingsPage.MailCategories.path to Case({ CategoriesFixture() }, setOf("cat-color-ws-0-gray", "cat-color-ws-1-blue", "cat-color-ws-1-red")),
            SettingsPage.AgentToAgent.path to Case({ PeerFixture() }, setOf("peer-share-everyone", "peer-share-chosen", "peer-scope-all", "peer-scope-chosen")),
        )
        /** The pages the wave builds: when one is built (its flag is true) it has a case above. */
        val wave = listOf(SettingsPage.AgentOverview, SettingsPage.AgentToAgent, SettingsPage.MailAccounts, SettingsPage.MailCategories)

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}dp dark={2} font={3}")
        fun cases(): List<Array<Any>> = pages.keys.flatMap { p ->
            listOf(360, 600, 840).flatMap { w -> listOf(false, true).map { d -> arrayOf<Any>(p, w, d, 1f) } } + listOf(360, 840).map { w -> arrayOf<Any>(p, w, false, 2f) }
        }
    }

    @get:Rule val rule = createComposeRule()

    @Test fun thePageWithItsStatePassesTheAudit() {
        RuntimeEnvironment.setQualifiers("w${width}dp-h900dp-xhdpi")
        RuntimeEnvironment.setFontScale(fontScale)
        var density: Density? = null
        val case = pages.getValue(page)
        val body = case.body; val choices = case.choices
        rule.setContent { OpendeskTheme(dark = dark) { density = LocalDensity.current; body() } }
        val findings = SemanticsAudit.run(rule, density!!, SemanticsAudit.Options(checkOverflow = false, choiceTags = choices))
        assertEquals("$page at ${width}dp dark=$dark font=$fontScale:\n" + findings.joinToString("\n"), emptyList<SemanticsAudit.Finding>(), findings)
    }

    @Test fun everyBuiltPageOfTheWaveHasACase() {
        val missing = wave.filter { it.built && it.path !in pages.keys }.map { it.path }
        assertEquals("built pages with no audit case", emptyList<String>(), missing)
    }
}

class Case(val body: @Composable () -> Unit, val choices: Set<String>)

@Composable
private fun OverviewFixture() {
    val report = OverviewReport(10, 14, 6, 2, 3, 1, 1.25, listOf(ReportDay("2026-01-01", 4, 2, 1)), listOf(ToolUse("shop__lookup_order", 8, 1)), listOf(KnowledgeGap("Do you ship to Norway?", 3)))
    val setup = OverviewSetup(2, 6, false, listOf(SetupStep("ai_on", "x", true, false), SetupStep("knowledge", "x", false, false)))
    val state = OverviewState(report = report, reportLoaded = true, setup = setup, setupLoaded = true, review = listOf(ReviewItem("m1", "t1", 41, true, "Where is my order?", "It ships soon.", "Ada")), reviewLoaded = true)
    val all = SettingsPage.entries.map { it.id }.toSet()
    AgentOverviewPage(state, true, OverviewActions({}, {}, {}, {}, { null }, { _, _, _, _ -> null }, all, {}, {}, {}), Any())
}

@Composable
private fun PeerFixture() {
    val settings = PeerSettings(true, true, "chosen", listOf(PeerPerson("u2", "Leo", "leo@example.test")), emptyList(), true, "summary", listOf(PeerAccount("a1", "me@example.test", "", "google", "summary", false)), "Be careful.")
    val state = PeerState(loaded = true, settings = settings, draft = settings.copy(rules = "Changed"), asks = listOf(PeerAsk("k1", "Leo", "What did Maya decide?", "She agreed.", "answered", 2)), asksLoaded = true, asksMore = true)
    PeerPage(state, true, PeerActions({}, { _, _ -> }, {}, { null }, {}, {}, {}, SettingsPage.entries.map { it.id }.toSet(), {}, true, "u1"), Any())
}

@Composable
private fun AccountsFixture() {
    fun row(id: String, owner: String?, vis: String, manage: Boolean, status: String = "active") = MailAccountRow(id, "google", "$id@x.test", "Work $id", "gray", owner, "Leo", vis, AccountAudience(), status, false, "2026-01-01T00:00:00Z", manage, false, false)
    val state = MailAccountsState(listOf(row("mine", "me", "private", true), row("team", "u2", "shared", false, "error"), row("orphan", null, "shared", true)), loaded = true, open = "mine")
    MailAccountsPage(state, MailAccountActions({}, { _, _ -> null }, { null }, { null }, {}, {}, {}, "me"), Any())
}

@Composable
private fun CategoriesFixture() {
    val presets = listOf(Category("primary", "Primary", "", "gray"), Category("updates", "Updates", "", "blue"), Category("newsletters", "Newsletters", "", "violet"))
    val settings = CategorySettings(CategorySet(true, presets), false, listOf(TeamCategories("t1", "Support", CategorySet(true, presets.take(2)), 0), TeamCategories("t2", "Sales", CategorySet(false, emptyList()), 1)), presets, "rules")
    CategoriesPage(CategoriesState(settings = settings, loaded = true), true, CategoryActions({ _, _ -> null }, { null }, { _, _ -> null }, { null }, { _, _ -> null }, {}, {}), Any())
}

@Composable
private fun WidgetFormFixture() {
    fun obj(t: String) = kotlinx.serialization.json.Json.parseToJsonElement(t).jsonObject
    val w = obj("""{"id":"w1","name":"Site","brand_id":"b1","key":"wk_w1","team_id":null,"settings":{"enabled":true,"attachments":true,"attachment_types":["png"],"offset_x":20,"offset_y":20,"topics":[{"id":"tp_1","label":"Billing","team_id":"t1"}]},"install":{"snippet":"x"}}""")
    val b = obj("""{"id":"b1","name":"Acme","slug":"acme","is_default":true,"color":"","locale":"","help_center":{"enabled":true,"title":"","url":"https://a.test"},"mailbox_count":0,"widget_count":1}""")
    val list = de.swovo.opendesk.ui.settings.ListActions({}, {}, { null }, { _, _ -> null }, { null }, { _, _ -> null })
    de.swovo.opendesk.ui.settings.BrandsPage(
        de.swovo.opendesk.core.stores.settings.spec.SpecListState(listOf(b), loaded = true), de.swovo.opendesk.core.stores.settings.spec.SpecListState(listOf(w), loaded = true, open = de.swovo.opendesk.core.stores.settings.spec.OpenRecord("w1", 1, w)),
        listOf("t1" to "Team one"), true, de.swovo.opendesk.ui.settings.BrandWidgetActions(list, list, { null }, { null }, { _, _, _ -> null }, { null }, {}, {}), Any(),
    )
}
