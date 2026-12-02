package de.swovo.opendesk.demo

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.Membership
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.core.model.Workspace
import de.swovo.opendesk.core.model.WorkspaceSettings
import de.swovo.opendesk.core.session.DeviceAccount
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * The demo's people and workspaces: invented, plain, nobody real. Addresses are on `example.com` and `.example` (reserved
 * names that no one owns); nothing here looks like a secret.
 */
object DemoSeed {
    const val USER_ID = "usr-demo-1"
    const val WORKSPACE_ID = "ws-cedar"
    const val SECOND_WORKSPACE_ID = "ws-harbor"
    /** Not a credential: it names nothing real and exists only in the demo container's memory. */
    const val REFRESH_TOKEN = "demo-refresh-token"
    const val ACCESS_TOKEN = "demo-access-token"

    /** The API host never resolves (`.invalid` is reserved); the app origin is Cloud's so links look right. */
    val instance = Instance(
        appOrigin = Instance.CLOUD_APP_ORIGIN,
        apiUrl = "https://api.demo.opendesk.invalid".toHttpUrl(),
        gatewayUrl = null,
        selfHosted = false,
    )

    val user = User(id = USER_ID, email = "sam@cedar.example", name = "Sam Rivera", emailVerified = true, totpEnabled = false, timeFormat = "auto")

    private fun workspace(id: String, name: String, slug: String) = Workspace(
        id = id, name = name, slug = slug,
        settings = WorkspaceSettings(ticketsEnabled = true, pagesEnabled = true, mailEnabled = false, timezone = "Europe/Berlin"),
        mailAvailable = false,
    )

    /** The member is an agent (never an admin): the real role gate then lists only what an agent may read. */
    val memberships = listOf(
        Membership(workspace(WORKSPACE_ID, "Cedar Works", "cedar-works"), Role.Agent),
        Membership(workspace(SECOND_WORKSPACE_ID, "Harbor Notes", "harbor-notes"), Role.Agent),
    )

    val account = DeviceAccount(
        instance = instance, userId = USER_ID, name = user.name, email = user.email,
        workspaceIds = memberships.map { it.id }, lastWorkspaceId = WORKSPACE_ID,
    )
}
