package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.model.Role

/** A group of the workspace's settings, in the web app's order (Settings in the web's sidebar). */
enum class SettingsGroup(val title: String) {
    Workspace("Workspace"), Inbox("Inbox"), Channels("Channels"), Agent("AI agent"), Developers("Developers"), Admin("Admin"),
}

/** The least role a page or an operation is offered to. A hint for what to draw: the server decides, and a `403` removes the control. */
enum class Need {
    Member, Agent, Admin, Owner;

    fun met(role: Role): Boolean = when (this) {
        Member -> true
        Agent -> role != Role.Viewer
        Admin -> role.isAdmin
        Owner -> role == Role.Owner
    }
}

/** What a page needs from the workspace before it is listed (answers of the API, never a plan name). */
enum class Needs { Nothing, AiOrAdmin, Collab, AiAndCollab, AdminAndAi }

/** The person's own pages (Account is W1's panel, first). The path is the id the menu, the saved selection and a link use. */
enum class PersonalPage(val path: String, val title: String, val built: Boolean) {
    Account("me/account", "Account", true),
    Security("me/security", "Security", true),
    Profile("me/profile", "Profile", true),
    Appearance("me/appearance", "Appearance", true),
    Device("me/device", "This device", true),
    Notifications("me/notifications", "Notifications", true),
    SavedReplies("me/saved-replies", "Saved replies", true),
    Views("me/views", "Views", true),
    Shortcuts("me/shortcuts", "Keyboard shortcuts", true),
    About("me/about", "About", true);
}

/**
 * One of the workspace's settings pages. [path] is its path under the web app's `/settings/` (iOS `SettingsPage.rawValue`), which a link and
 * the web fallback use. [built] is false for a page this build does not have yet: such a page is not listed, so the menu never offers a dead row.
 */
enum class SettingsPage(
    val path: String,
    val group: SettingsGroup?,
    val title: String,
    val minRead: Need,
    val minWrite: Need,
    val built: Boolean,
    val ticketsOnly: Boolean = false,
    val webOnly: Boolean = false,
    val needs: Needs = Needs.Nothing,
) {
    General("workspace", SettingsGroup.Workspace, "General", Need.Member, Need.Admin, true),
    Members("members", SettingsGroup.Workspace, "Members", Need.Member, Need.Admin, true),
    Teams("teams", SettingsGroup.Workspace, "Teams", Need.Member, Need.Admin, true),
    Billing("billing", SettingsGroup.Workspace, "Plan and billing", Need.Admin, Need.Owner, true),
    Ai("ai", SettingsGroup.Workspace, "AI", Need.Member, Need.Admin, true, needs = Needs.AiOrAdmin),
    Integrations("integrations", SettingsGroup.Workspace, "Integrations", Need.Admin, Need.Admin, true),
    Import("import", SettingsGroup.Workspace, "Import", Need.Admin, Need.Admin, true, webOnly = true),

    Labels("tags", SettingsGroup.Inbox, "Labels", Need.Member, Need.Admin, true, ticketsOnly = true),
    CustomFields("custom-fields", SettingsGroup.Inbox, "Custom fields", Need.Member, Need.Admin, true, ticketsOnly = true),
    Assignment("assignment", SettingsGroup.Inbox, "Assignment", Need.Admin, Need.Admin, true, ticketsOnly = true),
    Triage("triage", SettingsGroup.Inbox, "Triage", Need.Admin, Need.Admin, true, ticketsOnly = true),
    BusinessHours("business-hours", SettingsGroup.Inbox, "Business hours", Need.Member, Need.Admin, true, ticketsOnly = true),
    Sla("sla", SettingsGroup.Inbox, "SLA policies", Need.Member, Need.Admin, true, ticketsOnly = true),
    Automations("automations", SettingsGroup.Inbox, "Automations", Need.Admin, Need.Admin, true, ticketsOnly = true),

    Mailboxes("mailboxes", SettingsGroup.Channels, "Mailboxes", Need.Agent, Need.Admin, true, ticketsOnly = true),
    Phone("phone", SettingsGroup.Channels, "Phone", Need.Admin, Need.Admin, true, ticketsOnly = true),
    SupportChannels("support-channels", SettingsGroup.Channels, "Support channels", Need.Admin, Need.Admin, true, ticketsOnly = true),
    MailAccounts("mail-accounts", SettingsGroup.Channels, "Mail accounts", Need.Member, Need.Member, true, needs = Needs.Collab),
    MailCategories("mail-categories", SettingsGroup.Channels, "Inbox categories", Need.Member, Need.Admin, true, needs = Needs.Collab),
    Routing("routing", SettingsGroup.Channels, "Routing", Need.Admin, Need.Admin, true, ticketsOnly = true),
    Brands("brands", SettingsGroup.Channels, "Brands and widgets", Need.Admin, Need.Admin, true, ticketsOnly = true),
    EmailDesign("email-design", SettingsGroup.Channels, "Email design", Need.Admin, Need.Admin, true, ticketsOnly = true, webOnly = true),

    AgentOverview("ai/agent", SettingsGroup.Agent, "Overview", Need.Admin, Need.Admin, true, needs = Needs.AdminAndAi),
    Bots("ai/bots", SettingsGroup.Agent, "Bots", Need.Member, Need.Admin, true, needs = Needs.AdminAndAi),
    Behaviour("ai/behaviour", SettingsGroup.Agent, "Behaviour", Need.Admin, Need.Admin, true, needs = Needs.AdminAndAi),
    Knowledge("ai/knowledge", SettingsGroup.Agent, "Knowledge", Need.Admin, Need.Admin, true, needs = Needs.AdminAndAi),
    Procedures("ai/procedures", SettingsGroup.Agent, "Procedures", Need.Admin, Need.Admin, true, needs = Needs.AdminAndAi),
    Tools("ai/tools", SettingsGroup.Agent, "Tools", Need.Admin, Need.Admin, true, needs = Needs.AdminAndAi),
    Playground("ai/playground", SettingsGroup.Agent, "Playground", Need.Admin, Need.Admin, true, needs = Needs.AdminAndAi),
    Tests("ai/tests", SettingsGroup.Agent, "Tests", Need.Admin, Need.Admin, true, needs = Needs.AdminAndAi),

    ApiKeys("api-keys", SettingsGroup.Developers, "API keys", Need.Admin, Need.Admin, true),
    AiClients("ai-clients", SettingsGroup.Developers, "AI clients", Need.Member, Need.Member, true),
    Webhooks("webhooks", SettingsGroup.Developers, "Webhooks", Need.Admin, Need.Admin, true),

    AuditLog("audit-log", SettingsGroup.Admin, "Audit log", Need.Admin, Need.Admin, true),

    /** Personal, but needs Mail and AI together: it sits with the agent pages in the build order. */
    AgentToAgent("agent-to-agent", null, "Agent-to-agent", Need.Member, Need.Member, true, needs = Needs.AiAndCollab);

    /** The id the menu and the saved selection use. */
    val id: String get() = "ws/$path"

    /** The web app's page, for the pages that stay there. */
    val webPath: String get() = "/settings/$path"

    companion object {
        fun byPath(path: String): SettingsPage? = entries.firstOrNull { it.path == path }
        fun byId(id: String): SettingsPage? = if (id.startsWith("ws/")) byPath(id.removePrefix("ws/")) else null
    }
}

/** What the open workspace and account answer; nothing here knows a plan by name. */
/** [only] narrows the menu to these ids (the demo lists only the pages it has finished); it never adds a page the role would not get. */
data class SettingsContext(val role: Role, val ticketsOn: Boolean = true, val aiOn: Boolean = false, val collabOn: Boolean = false, val only: Set<String>? = null)

object SettingsCatalog {
    /** [built] is the page's own flag; a test passes another value to prove that an unbuilt page is never listed (every page is built now, so no real one could show it). */
    fun isVisible(page: SettingsPage, ctx: SettingsContext, onlyBuilt: Boolean = true, built: Boolean = page.built): Boolean {
        if (onlyBuilt && !built) return false
        if (ctx.only != null && page.id !in ctx.only) return false
        if (page.ticketsOnly && !ctx.ticketsOn) return false
        if (!page.minRead.met(ctx.role)) return false
        return when (page.needs) {
            Needs.Nothing -> true
            Needs.AiOrAdmin -> ctx.aiOn || ctx.role.isAdmin
            Needs.Collab -> ctx.collabOn
            Needs.AiAndCollab -> ctx.collabOn && ctx.aiOn
            Needs.AdminAndAi -> ctx.role.isAdmin && ctx.aiOn
        }
    }

    fun visible(group: SettingsGroup, ctx: SettingsContext, onlyBuilt: Boolean = true): List<SettingsPage> = SettingsPage.entries.filter { it.group == group && isVisible(it, ctx, onlyBuilt) }

    fun personal(ctx: SettingsContext? = null): List<PersonalPage> = PersonalPage.entries.filter { it.built && (ctx?.only == null || it.path in ctx.only) }

    /** Every menu id the person may open now, in menu order (the personal pages, then each group). */
    fun menu(ctx: SettingsContext): List<String> =
        personal(ctx).map { it.path } + SettingsGroup.entries.flatMap { g -> visible(g, ctx).map { it.id } } +
            SettingsPage.entries.filter { it.group == null && isVisible(it, ctx) }.map { it.id }

    /** What a link names: `settings/<path>[/<id>]`; the longest path wins. A bad id or an unknown path is null. A valid id is carried: the webhooks and members pages open that record from it, the others open the page. */
    fun parse(segments: List<String>): Pair<SettingsPage, String?>? {
        if (segments.firstOrNull() != "settings") return null
        val rest = segments.drop(1)
        if (rest.isEmpty()) return null
        val match = SettingsPage.entries.filter { p -> val parts = p.path.split('/'); rest.size >= parts.size && rest.take(parts.size) == parts }.maxByOrNull { it.path.length } ?: return null
        val extra = rest.drop(match.path.split('/').size)
        if (extra.size > 1) return null
        val id = extra.firstOrNull()
        if (id != null && !de.swovo.opendesk.core.support.Ids.ok(id)) return null
        return match to id
    }
}

/** What a link, a push or a notification asked the settings screens to show: stamped with a workspace, consumed once, kept across the restart a switch of workspace causes (lesson 9). */
data class SettingsRequest(val workspaceId: String, val pageId: String, val recordId: String?) {
    fun forWorkspace(open: String?): Boolean = open != null && open == workspaceId
}
