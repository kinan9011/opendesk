package de.swovo.opendesk.core.session

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.Me
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.storage.SealedStore
import kotlinx.serialization.Serializable

/**
 * One account signed in on this phone: a person on a server. Each has its own session and refresh
 * token (contracts/native.md "Native sessions"); the app holds several at once, as a browser does
 * (contracts/tokens.md "Several accounts in one browser"), and one of them is open.
 */
@Serializable
data class DeviceAccount(
    val instance: Instance,
    val userId: String,
    val name: String = "",
    val email: String = "",
    val avatarUrl: String? = null,
    /** The workspaces the account belongs to as of its last load: a push names only its server and workspace. */
    val workspaceIds: List<String> = emptyList(),
    /** The workspace the account last had open. */
    val lastWorkspaceId: String? = null,
    /** A digest of the push token last registered for this account, so it is sent again only when it changes. */
    val pushDigest: String? = null,
    /** The server's id of this install's push device, for DELETE. */
    val deviceId: String? = null,
) {
    val id: String get() = id(instance, userId)
    /** The name of this account's refresh token record. */
    val tokenKey: String get() = "$userId@${instance.storageKey}"
    val displayName: String get() = name.ifEmpty { email }

    fun belongsTo(workspaceId: String?): Boolean = workspaceId != null && workspaceId in workspaceIds

    /** The same account with the person's current name, photo and workspaces; local choices kept. */
    fun refreshed(me: Me): DeviceAccount = copy(
        name = me.user.name, email = me.user.email, avatarUrl = me.user.avatarUrl, workspaceIds = me.memberships.map { it.id },
    )

    companion object {
        fun id(instance: Instance, userId: String) = instance.storageKey + "|" + userId
        fun from(instance: Instance, me: Me) = DeviceAccount(
            instance = instance, userId = me.user.id, name = me.user.name, email = me.user.email,
            avatarUrl = me.user.avatarUrl, workspaceIds = me.memberships.map { it.id },
        )
    }
}

/** The accounts on this phone and which one is open, sealed with their tokens (device only, never backed up). */
class AccountKeyring(private val store: SealedStore) {
    @Serializable
    data class Saved(val active: String? = null, val accounts: List<DeviceAccount> = emptyList())

    suspend fun load(): Saved {
        val raw = store.get(ITEM) ?: return Saved()
        return runCatching { ApiJson.decodeFromString(Saved.serializer(), raw.toString(Charsets.UTF_8)) }.getOrElse {
            store.remove(ITEM)
            Saved()
        }
    }

    suspend fun save(saved: Saved) {
        if (saved.accounts.isEmpty()) {
            store.remove(ITEM)
        } else {
            store.put(ITEM, ApiJson.encodeToString(Saved.serializer(), saved).toByteArray())
        }
    }

    companion object {
        /** As many as a browser holds (contracts/tokens.md). */
        const val MAX_ACCOUNTS = 5
        private const val ITEM = "accounts.v1"
    }
}
