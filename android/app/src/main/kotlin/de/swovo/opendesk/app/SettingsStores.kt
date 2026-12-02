package de.swovo.opendesk.app

import de.swovo.opendesk.core.stores.settings.AiClientsStore
import de.swovo.opendesk.core.stores.settings.AiProviderStore
import de.swovo.opendesk.core.stores.settings.BusinessHoursStore
import de.swovo.opendesk.core.stores.settings.IntegrationsStore
import de.swovo.opendesk.core.stores.settings.StarterSpaceStore
import de.swovo.opendesk.core.stores.settings.CustomFieldsStore
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonStore
import de.swovo.opendesk.core.stores.settings.LabelsStore
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.ui.settings.ListActions
import de.swovo.opendesk.core.stores.settings.ApiKeysStore
import de.swovo.opendesk.core.stores.settings.AuditStore
import de.swovo.opendesk.core.stores.settings.BillingStore
import de.swovo.opendesk.core.stores.settings.WebhooksStore
import de.swovo.opendesk.core.stores.settings.DevicesStore
import de.swovo.opendesk.core.stores.settings.MembersStore
import de.swovo.opendesk.core.stores.settings.TeamsStore
import de.swovo.opendesk.core.stores.settings.NotificationPrefsStore
import de.swovo.opendesk.core.stores.settings.ProfileStore
import de.swovo.opendesk.core.stores.settings.SavedRepliesStore
import de.swovo.opendesk.core.stores.settings.SecurityStore
import de.swovo.opendesk.core.stores.settings.ShortcutsStore
import de.swovo.opendesk.core.stores.settings.ViewsStore
import de.swovo.opendesk.core.stores.settings.WorkspaceSettingsStore
import de.swovo.opendesk.core.stores.settings.channels.BrandsAndWidgetsStore
import de.swovo.opendesk.core.stores.settings.channels.ChannelSpecs
import de.swovo.opendesk.core.stores.settings.channels.MailboxesStore
import de.swovo.opendesk.core.stores.settings.channels.PhoneStore
import de.swovo.opendesk.core.stores.settings.channels.SupportChannelsStore
import de.swovo.opendesk.core.stores.settings.agent.AgentConfigStore
import de.swovo.opendesk.core.stores.settings.agent.BotsStore
import de.swovo.opendesk.core.stores.settings.agent.KnowledgeStore
import de.swovo.opendesk.core.stores.settings.agent.AgentTestsStore
import de.swovo.opendesk.core.stores.settings.agent.PlaygroundStore
import de.swovo.opendesk.core.stores.settings.agent.AgentOverviewStore
import de.swovo.opendesk.core.stores.settings.agent.PeerStore
import de.swovo.opendesk.core.stores.settings.agent.ProceduresStore
import de.swovo.opendesk.core.stores.settings.channels.CategoriesStore
import de.swovo.opendesk.core.stores.settings.channels.MailAccountsStore
import de.swovo.opendesk.core.stores.settings.agent.ToolsStore

/** The settings stores of the open account, workspace and role, made on first use and forgotten with the hub's key (null until the hub has started). */
internal fun AppContainer.securityStore(): SecurityStore? = settings.store("security") { api, b -> SecurityStore(api, b, stepUp, secrets, session) }
internal fun AppContainer.profileStore(): ProfileStore? = settings.store("profile") { api, b -> ProfileStore(api, b, { session.state.value.user?.id }, { session.loadMe() }) }
internal fun AppContainer.devicesStore(): DevicesStore? = settings.store("devices") { api, b -> DevicesStore(api, b) }
internal fun AppContainer.notificationPrefsStore(): NotificationPrefsStore? = settings.store("notifications") { api, b -> NotificationPrefsStore(api, b) }
internal fun AppContainer.savedRepliesStore(): SavedRepliesStore? = settings.store("saved-replies") { api, b -> SavedRepliesStore(api, b, settings.gate, drafts, scope) }
internal fun AppContainer.viewsStore(): ViewsStore? = settings.store("views") { api, b -> ViewsStore(api, b, settings.gate, scope) { session.state.value.role } }
internal fun AppContainer.shortcutsStore(): ShortcutsStore? = settings.store("shortcuts") { api, b -> ShortcutsStore(api, b) { de.swovo.opendesk.ui.shortcuts.ShortcutPrefs.overrides = it } }
internal fun AppContainer.workspaceStore(): WorkspaceSettingsStore? = settings.store("workspace") { api, b -> WorkspaceSettingsStore(api, b, settings.gate, stepUp, scope, { session.loadMe() }, { session.membershipChanged() }) }
internal fun AppContainer.membersStore(): MembersStore? = settings.store("members") { api, b -> MembersStore(api, b, settings.gate, stepUp, secrets, scope, { session.state.value.user?.id }, { session.state.value.role }) }
internal fun AppContainer.teamsStore(): TeamsStore? = settings.store("teams") { api, b -> TeamsStore(api, b, settings.gate, scope, { session.state.value.role }) { lookups.reload() } }
internal fun AppContainer.billingStore(): BillingStore? = settings.store("billing") { api, b -> BillingStore(api, b) }
internal fun AppContainer.apiKeysStore(): ApiKeysStore? = settings.store("api-keys") { api, b -> ApiKeysStore(api, b, settings.gate, stepUp, secrets) }
internal fun AppContainer.webhooksStore(): WebhooksStore? = settings.store("webhooks") { api, b -> WebhooksStore(api, b, settings.gate, stepUp, secrets) }
internal fun AppContainer.auditStore(): AuditStore? = settings.store("audit") { api, b -> AuditStore(api, b, settings.gate) }
internal fun AppContainer.aiClientsStore(): AiClientsStore? = settings.store("ai-clients") { api, b -> AiClientsStore(api, b) }
internal fun AppContainer.customFieldsStore(): CustomFieldsStore? = settings.store("custom-fields") { api, b -> CustomFieldsStore(api, b, settings.gate, scope) }
internal fun AppContainer.slaStore(): SpecListStore? = settings.store("sla") { api, b -> SpecListStore(api, b, settings.gate, scope, de.swovo.opendesk.core.stores.settings.spec.InboxSpecs.sla) }
internal fun AppContainer.labelsStore(): LabelsStore? = settings.store("labels") { api, b -> LabelsStore(api, b, settings.gate, scope) }

/** A list store's calls for a page, each run in the container's scope (leaving the page cancels the wait, never the write). */
internal fun SpecListStore.actions(inScope: suspend (suspend () -> String?) -> String?) = ListActions(
    open = { open(it) }, close = ::close, save = { e -> inScope { save(e) } }, change = { id, e -> inScope { change(id, e) } },
    delete = { id -> inScope { delete(id) } }, move = { id, by -> inScope { move(id, by) } }, moveIn = { id, by, within -> inScope { move(id, by, within) } },
)
internal fun AppContainer.assignmentStore(): SpecSingletonStore? = settings.store("assignment") { api, b -> SpecSingletonStore(api, b, settings.gate, InboxSpecs.assignment) }
internal fun AppContainer.triageStore(): SpecSingletonStore? = settings.store("triage") { api, b -> SpecSingletonStore(api, b, settings.gate, InboxSpecs.triage) }
internal fun AppContainer.businessHoursStore(): BusinessHoursStore? = settings.store("business-hours") { api, b -> BusinessHoursStore(api, b, settings.gate) }
internal fun AppContainer.automationsStore(): SpecListStore? = settings.store("automations") { api, b -> SpecListStore(api, b, settings.gate, scope, InboxSpecs.automations) }
internal fun AppContainer.aiSettingsStore(): SpecSingletonStore? = settings.store("ai") { api, b -> SpecSingletonStore(api, b, settings.gate, InboxSpecs.ai) }
internal fun AppContainer.aiProviderStore(): AiProviderStore? = settings.store("ai-provider") { api, b -> AiProviderStore(api, b, settings.gate, stepUp) }
internal fun AppContainer.integrationsStore(): IntegrationsStore? = settings.store("integrations") { api, b -> IntegrationsStore(api, b, settings.gate, stepUp, scope) }
internal fun AppContainer.starterSpaceStore(): StarterSpaceStore? = settings.store("starter") { _, b -> StarterSpaceStore(spaces, b, settings.gate) }

internal fun AppContainer.mailboxesStore(): MailboxesStore? = settings.store("mailboxes") { api, b -> MailboxesStore(api, b, settings.gate, stepUp, scope) }
internal fun AppContainer.brandsStore(): BrandsAndWidgetsStore? = settings.store("brands") { api, b -> BrandsAndWidgetsStore(api, b, settings.gate, stepUp, secrets, scope) }
internal fun AppContainer.routingRulesStore(): SpecListStore? = settings.store("routing-rules") { api, b -> SpecListStore(api, b, settings.gate, scope, ChannelSpecs.routingRules) }
internal fun AppContainer.phoneStore(): PhoneStore? = settings.store("phone") { api, b -> PhoneStore(api, b, settings.gate, stepUp, secrets, scope) }
internal fun AppContainer.supportChannelsStore(): SupportChannelsStore? = settings.store("support-channels") { api, b -> SupportChannelsStore(api, b, settings.gate, stepUp, scope) }

internal fun AppContainer.botsStore(): BotsStore? = settings.store("bots") { api, b -> BotsStore(api, b, settings.gate, scope) }
internal fun AppContainer.agentConfigStore(): AgentConfigStore? = settings.store("agent-config") { api, b -> AgentConfigStore(api, b, settings.gate, scope) }
internal fun AppContainer.knowledgeStore(): KnowledgeStore? = settings.store("knowledge") { api, b -> KnowledgeStore(api, b, settings.gate, scope) }
internal fun AppContainer.proceduresStore(): ProceduresStore? = settings.store("procedures") { api, b -> ProceduresStore(api, b, settings.gate, scope) }
internal fun AppContainer.toolsStore(): ToolsStore? = settings.store("tools") { api, b -> ToolsStore(api, b, settings.gate, stepUp, scope) }
internal fun AppContainer.playgroundStore(): PlaygroundStore? = settings.store("playground") { api, b -> PlaygroundStore(api, b, settings.gate) }
internal fun AppContainer.agentOverviewStore(): AgentOverviewStore? = settings.store("agent-overview") { api, b -> AgentOverviewStore(api, b, settings.gate, scope) }
internal fun AppContainer.peerStore(): PeerStore? = settings.store("peer") { api, b -> PeerStore(api, b, settings.gate, scope) }
internal fun AppContainer.mailAccountsStore(): MailAccountsStore? = settings.store("mail-accounts") { api, b -> MailAccountsStore(api, b, settings.gate, scope) }
internal fun AppContainer.categoriesStore(): CategoriesStore? = settings.store("mail-categories") { api, b -> CategoriesStore(api, b, settings.gate, scope) }
internal fun AppContainer.agentTestsStore(): AgentTestsStore? = settings.store("agent-tests") { api, b -> AgentTestsStore(api, b, settings.gate, scope) }
