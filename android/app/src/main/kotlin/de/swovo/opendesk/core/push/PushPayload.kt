package de.swovo.opendesk.core.push

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.support.DeepLink
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The data of a push (contracts/native.md "Push (Android)"): identifiers, the type, the ticket
 * number and the badge; never ticket text. It names its server and workspace, which tell the
 * account it is for.
 */
data class PushPayload(
    val version: Int,
    val kind: String,
    val server: String?,
    val workspaceId: String?,
    val notificationId: String?,
    val ticketId: String?,
    val ticketNumber: Int?,
    val type: String?,
    val badge: Int?,
    /** The Collab conversation of a collab_assigned or collab_mention alert. */
    val threadId: String? = null,
) {
    /** Where a tap goes: the ticket, the Collab conversation, or the notifications list for workspace alerts. */
    val target: DeepLink.Target get() = DeepLink.Target(
        ticketId?.let { DeepLink.Ticket(it, null) } ?: threadId?.takeIf { type == "collab_assigned" || type == "collab_mention" }?.let { DeepLink.Mail(it) } ?: DeepLink.Notifications,
        server, workspaceId,
    )

    /** Whether the push came from this server, compared by origin so a trailing slash or path never matters. */
    fun isFrom(instance: Instance): Boolean = fromServer(server, instance)

    companion object {
        /** From a message's data; null when it is not one of ours. Identifiers are kept short and plain. */
        fun fromData(data: Map<String, String?>): PushPayload? {
            val kind = data["kind"] ?: return null
            if (kind != "alert" && kind != "badge") return null
            fun id(key: String) = data[key]?.takeIf { ID.matches(it) }
            return PushPayload(
                version = data["v"]?.toIntOrNull() ?: 1, kind = kind, server = data["server"]?.takeIf { it.length <= 300 },
                workspaceId = id("workspace_id"), notificationId = id("notification_id"), ticketId = id("ticket_id"),
                ticketNumber = data["ticket_number"]?.toIntOrNull(), threadId = id("thread_id"), type = data["type"]?.takeIf { TYPE.matches(it) }, badge = data["badge"]?.toIntOrNull(),
            )
        }

        private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")
        private val TYPE = Regex("^[a-z_]{1,48}$")

        /** A push or link that names no server is taken to be from the account it is shown for; one that names another server is not. */
        fun fromServer(server: String?, instance: Instance): Boolean {
            val s = server?.toHttpUrlOrNull() ?: return server == null
            return origin(s.scheme, s.host, s.port) == origin(instance.apiUrl.scheme, instance.apiUrl.host, instance.apiUrl.port)
        }

        fun origin(scheme: String, host: String, port: Int): String =
            "$scheme://${host.lowercase()}" + if (port == okhttp3.HttpUrl.defaultPort(scheme)) "" else ":$port"

        /**
         * Which signed-in account a push is for: those on its server, narrowed by its workspace;
         * where several share the workspace, the one this server's push device belongs to, then the open one.
         */
        fun accountFor(payload: PushPayload, accounts: List<DeviceAccount>, activeId: String?): DeviceAccount? =
            accountFor(payload.server, payload.workspaceId, accounts, activeId)

        fun accountFor(server: String?, workspaceId: String?, accounts: List<DeviceAccount>, activeId: String?): DeviceAccount? {
            val onServer = accounts.filter { fromServer(server, it.instance) }
            if (onServer.isEmpty()) return null
            val members = onServer.filter { it.belongsTo(workspaceId) }
            val pool = members.ifEmpty { onServer }
            if (pool.size == 1) return pool[0]
            return pool.firstOrNull { it.deviceId != null } ?: pool.firstOrNull { it.id == activeId } ?: pool[0]
        }
    }
}
