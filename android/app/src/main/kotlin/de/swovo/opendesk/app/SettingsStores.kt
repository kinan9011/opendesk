package de.swovo.opendesk.app

import de.swovo.opendesk.core.stores.settings.AiClientsStore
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
