package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.model.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCatalogTest {
    private fun ctx(role: Role, tickets: Boolean = true, ai: Boolean = false, collab: Boolean = false) = SettingsContext(role, tickets, ai, collab)

    @Test fun viewersSeeNoAdminOnlyPages() {
        val viewer = ctx(Role.Viewer, ai = true, collab = true)
        for (page in listOf(SettingsPage.ApiKeys, SettingsPage.Webhooks, SettingsPage.AuditLog, SettingsPage.Billing, SettingsPage.Integrations)) {
            assertFalse("${page.path} for a viewer", SettingsCatalog.isVisible(page, viewer, onlyBuilt = false))
        }
        assertTrue(SettingsCatalog.isVisible(SettingsPage.Members, viewer, onlyBuilt = false))
        assertTrue(SettingsCatalog.isVisible(SettingsPage.ApiKeys, ctx(Role.Admin), onlyBuilt = false))
        assertFalse("an agent is not an admin", SettingsCatalog.isVisible(SettingsPage.AuditLog, ctx(Role.Agent), onlyBuilt = false))
    }

    @Test fun visibilityFollowsFeaturesAndTicketsFlag() {
        val none = ctx(Role.Admin)
        assertTrue("AI settings for an admin even with AI off, as iOS", SettingsCatalog.isVisible(SettingsPage.Ai, none, onlyBuilt = false))
        assertFalse(SettingsCatalog.isVisible(SettingsPage.Ai, ctx(Role.Agent), onlyBuilt = false))
        assertTrue(SettingsCatalog.isVisible(SettingsPage.Ai, ctx(Role.Agent, ai = true), onlyBuilt = false))
        assertFalse("mail pages need Collab", SettingsCatalog.isVisible(SettingsPage.MailAccounts, none, onlyBuilt = false))
        assertTrue(SettingsCatalog.isVisible(SettingsPage.MailAccounts, ctx(Role.Agent, collab = true), onlyBuilt = false))
        assertFalse("agent pages need an admin and AI", SettingsCatalog.isVisible(SettingsPage.Bots, none, onlyBuilt = false))
        assertTrue(SettingsCatalog.isVisible(SettingsPage.Bots, ctx(Role.Admin, ai = true), onlyBuilt = false))
        assertFalse(SettingsCatalog.isVisible(SettingsPage.Bots, ctx(Role.Agent, ai = true), onlyBuilt = false))
        assertFalse("agent-to-agent needs both", SettingsCatalog.isVisible(SettingsPage.AgentToAgent, ctx(Role.Agent, ai = true), onlyBuilt = false))
        assertTrue(SettingsCatalog.isVisible(SettingsPage.AgentToAgent, ctx(Role.Agent, ai = true, collab = true), onlyBuilt = false))
        for (page in SettingsPage.entries.filter { it.ticketsOnly }) assertFalse("${page.path} with Tickets off", SettingsCatalog.isVisible(page, ctx(Role.Admin, tickets = false, ai = true, collab = true), onlyBuilt = false))
    }

    @Test fun everyListedPageIsBuilt() {
        val everything = ctx(Role.Owner, ai = true, collab = true)
        val listed = SettingsCatalog.menu(everything)
        for (id in listed) {
            val page = SettingsPage.byId(id)
            if (page != null) assertTrue("$id is listed but not built", page.built)
            else assertTrue("$id is a personal page", PersonalPage.entries.any { it.path == id && it.built })
        }
        assertEquals("Account comes first", PersonalPage.Account.path, listed.first())
        assertEquals(listed.size, listed.toSet().size)
    }

    @Test fun pathsAreUniqueAndPlain() {
        val paths = SettingsPage.entries.map { it.path } + PersonalPage.entries.map { it.path }
        assertEquals(paths.size, paths.toSet().size)
        for (p in paths) assertTrue(p, Regex("^[a-z0-9/_-]+$").matches(p))
    }

    @Test fun deepLinkLongestPathWinsAndIdsAreValidated() {
        assertEquals(SettingsPage.Members to null, SettingsCatalog.parse(listOf("settings", "members")))
        assertEquals(SettingsPage.Bots to "b1", SettingsCatalog.parse(listOf("settings", "ai", "bots", "b1")))
        assertEquals("ai/agent beats ai", SettingsPage.AgentOverview to null, SettingsCatalog.parse(listOf("settings", "ai", "agent")))
        assertEquals(SettingsPage.Ai to null, SettingsCatalog.parse(listOf("settings", "ai")))
        assertEquals(SettingsPage.General to null, SettingsCatalog.parse(listOf("settings", "workspace")))
        assertNull(SettingsCatalog.parse(listOf("settings", "nothing")))
        assertNull(SettingsCatalog.parse(listOf("inbox", "members")))
        assertNull("a bad id", SettingsCatalog.parse(listOf("settings", "teams", "a b")))
        assertNull("a dot segment", SettingsCatalog.parse(listOf("settings", "teams", "..")))
        assertNull("two extra parts", SettingsCatalog.parse(listOf("settings", "teams", "a", "b")))
    }

    @Test fun aRequestIsForTheWorkspaceItWasStampedWith() {
        val r = SettingsRequest("w1", "ws/members", null)
        assertTrue(r.forWorkspace("w1"))
        assertFalse(r.forWorkspace("w2"))
        assertFalse(r.forWorkspace(null))
    }

    @Test fun aPageThatIsNotBuiltIsNeverListedEvenIfEveryRealOneIs() {
        val ctx = SettingsContext(Role.Admin, aiOn = true, collabOn = true)
        for (page in SettingsPage.entries) {
            assertFalse("${page.id} stays out of the menu while it is unbuilt", SettingsCatalog.isVisible(page, ctx, onlyBuilt = true, built = false))
            assertTrue("${page.id} is listed once built", SettingsCatalog.isVisible(page, ctx, onlyBuilt = true, built = true) == SettingsCatalog.isVisible(page, ctx, onlyBuilt = false))
        }
    }
}
