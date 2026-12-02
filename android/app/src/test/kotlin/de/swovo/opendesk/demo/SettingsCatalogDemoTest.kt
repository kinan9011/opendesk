package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.SettingsCatalog
import de.swovo.opendesk.core.settings.SettingsContext
import de.swovo.opendesk.ui.demo.DemoCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The demo lists only the pages it has finished, on top of the real role gate: it never grants a page the role does not get. */
class SettingsCatalogDemoTest {
    private val secretOrAdmin = setOf("me/security", "ws/api-keys", "ws/webhooks", "ws/ai-clients", "ws/billing", "ws/integrations", "ws/mailboxes", "ws/automations", "ws/assignment", "ws/triage", "ws/audit-log", "ws/ai", "ws/ai/bots")

    @Test fun anAgentInTheDemoSeesExactlyThePersonalPagesAndTheReadOnlyWorkspacePagesOfTheTable() {
        val menu = SettingsCatalog.menu(SettingsContext(Role.Agent, only = DemoCatalog.ids))
        assertEquals(
            listOf("me/account", "me/profile", "me/appearance", "me/device", "me/notifications", "me/saved-replies", "me/views", "me/shortcuts", "me/about",
                "ws/workspace", "ws/members", "ws/teams", "ws/tags", "ws/custom-fields", "ws/business-hours", "ws/sla"),
            menu,
        )
    }

    @Test fun noSecretPageIsListedWhateverTheRole() {
        for (role in Role.entries) {
            val menu = SettingsCatalog.menu(SettingsContext(role, aiOn = true, collabOn = true, only = DemoCatalog.ids))
            assertTrue("$role: ${menu.filter { it in secretOrAdmin }}", menu.none { it in secretOrAdmin })
            assertTrue("the demo adds nothing to the real gate for $role", menu.all { it in SettingsCatalog.menu(SettingsContext(role, aiOn = true, collabOn = true)) })
        }
    }

    @Test fun withoutTheFilterTheRealMenuIsUnchanged() {
        val real = SettingsCatalog.menu(SettingsContext(Role.Agent))
        assertTrue("me/security" in real && "ws/mailboxes" in real && "ws/ai-clients" in real)
    }
}
