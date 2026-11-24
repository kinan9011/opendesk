package de.swovo.opendesk.core.push

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.instance.InstanceUrl
import de.swovo.opendesk.core.instance.InstanceUrlResult
import de.swovo.opendesk.core.model.AuthConfig
import de.swovo.opendesk.core.model.PushDevice
import de.swovo.opendesk.core.model.PushMode
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.net.await
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.session.SessionStore
import de.swovo.opendesk.core.support.AppInfo
import de.swovo.opendesk.core.support.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest

/**
 * FCM registration and the device record on the server (contracts/native.md "Push (Android)").
 * With `native.android_push = direct` the registration token goes to the instance; with `relay`
 * it is first exchanged at the opendesk relay for a sealed relay token; with `off` nothing is
 * registered. A server keeps one device per token, so on each server the push device belongs to
 * the account last opened there; accounts on other servers keep theirs.
 */
class PushManager(
    private val session: SessionStore,
    private val tokens: PushTokenSource,
    private val http: OkHttpClient,
    private val app: AppInfo,
    /** Whether this build has a Firebase project (the four build values). */
    private val configured: Boolean,
    /** Whether notifications may be shown (Android 13 asks; earlier versions always may). */
    private val permitted: () -> Boolean,
    private val allowDevHosts: Boolean = de.swovo.opendesk.BuildConfig.DEBUG,
) {
    enum class Status { Unconfigured, Off, NeedsPermission, Enabled }

    private val mutableStatus = MutableStateFlow(if (configured) Status.Off else Status.Unconfigured)
    val status: StateFlow<Status> = mutableStatus.asStateFlow()
    private val lock = Mutex()
    @Volatile private var token: String? = null

    /** The open account is ready: register its phone if the server pushes to Android and notifications are allowed. */
    suspend fun sessionReady() {
        if (!configured) return
        val state = session.state.value
        val account = state.activeAccount ?: return
        val config = session.authConfig(account.instance) ?: state.authConfig
        updateStatus(config)
        if (config?.native?.androidPush == PushMode.Off || config == null || !permitted()) return
        lock.withLock { registerLocked(account, session.api, config, force = false) }
    }

    /** Notifications were allowed (or not) in the system prompt. */
    suspend fun permissionChanged() = sessionReady()

    /** Firebase made a new registration token: tell the open account's server, and the owner account of each other server. */
    suspend fun onNewToken(newToken: String) {
        if (!configured) return
        token = newToken
        val state = session.state.value
        val active = state.activeAccount
        lock.withLock {
            if (active != null && permitted()) {
                val config = session.authConfig(active.instance) ?: state.authConfig
                if (config != null) registerLocked(active, session.api, config, force = false)
            }
            val others = session.state.value.accounts.filter { it.instance.storageKey != active?.instance?.storageKey }.groupBy { it.instance.storageKey }
            for (group in others.values) {
                val owner = group.firstOrNull { it.deviceId != null } ?: group.first()
                if (owner.pushDigest == digest(newToken)) continue
                val config = session.authConfig(owner.instance) ?: continue
                if (permitted()) registerLocked(owner, session.client(owner), config, force = false)
            }
        }
    }

    /** Before an account's session is ended on the server: remove its phone from the server's list (the session's end would too). */
    suspend fun beforeRevoke(account: DeviceAccount, client: ApiClient) {
        val id = account.deviceId ?: return
        try {
            client.delete("v1/me/devices/$id", workspace = WorkspaceScope.None)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            AppLog.warn(AppLog.Event.DeviceRegistrationFailed)
        }
    }

    private fun updateStatus(config: AuthConfig?) {
        mutableStatus.value = when {
            !configured -> Status.Unconfigured
            config?.native?.androidPush == null || config.native.androidPush == PushMode.Off -> Status.Off
            !permitted() -> Status.NeedsPermission
            else -> Status.Enabled
        }
    }

    private suspend fun registerLocked(account: DeviceAccount, client: ApiClient, config: AuthConfig, force: Boolean) {
        val mode = config.native.androidPush
        if (mode == PushMode.Off) return
        val registration = token ?: tokens.token()?.also { token = it }
        if (registration.isNullOrEmpty() || registration.length > MAX_TOKEN) {
            AppLog.warn(AppLog.Event.PushTokenFailed)
            return
        }
        val current = digest(registration)
        val held = session.state.value.accounts.firstOrNull { it.id == account.id } ?: return
        if (!force && held.pushDigest == current && held.deviceId != null) return
        try {
            var relayToken: String? = null
            if (mode == PushMode.Relay) {
                val relay = config.native.relayUrl?.let { (InstanceUrl.normalize(it, allowDevHosts) as? InstanceUrlResult.Ok)?.origin } ?: return
                relayToken = exchangeAtRelay(relay, registration, account.instance)
            }
            val device: PushDevice = client.post(
                "v1/me/devices",
                jsonBody(
                    "platform" to "android", "token" to registration.takeIf { relayToken == null }, "relay_token" to relayToken,
                    "environment" to "production", "app_version" to app.version, "name" to app.deviceName.take(100),
                ),
                WorkspaceScope.None,
            )
            // The device now belongs to this account: another account on the same server no longer has one.
            session.updateAccount(account.id) { it.copy(pushDigest = current, deviceId = device.id) }
            for (other in session.state.value.accounts) {
                if (other.id != account.id && other.instance.storageKey == account.instance.storageKey && (other.deviceId != null || other.pushDigest != null)) {
                    session.updateAccount(other.id) { it.copy(pushDigest = null, deviceId = null) }
                }
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            AppLog.warn(AppLog.Event.PushRegistrationFailed)
        }
    }

    @Serializable
    private class RelayAnswer(val relay_token: String)

    /** `POST {relay}/v1/push/relay/register`: the relay seals the registration token for this instance. */
    private suspend fun exchangeAtRelay(relay: okhttp3.HttpUrl, registration: String, instance: Instance): String {
        val body = jsonBody(
            "platform" to "android", "token" to registration, "environment" to "production",
            "instance" to PushPayload.origin(instance.apiUrl.scheme, instance.apiUrl.host, instance.apiUrl.port),
        ).toString()
        val request = Request.Builder().url(relay.newBuilder().addPathSegments("v1/push/relay/register").build())
            .header("Accept", "application/json").header("OD-Client", app.clientHeader)
            .post(body.toRequestBody("application/json".toMediaType())).build()
        http.newBuilder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build().newCall(request).await().use { response ->
            if (!response.isSuccessful) error("relay refused")
            return ApiJson.decodeFromString(RelayAnswer.serializer(), response.body.string()).relay_token
        }
    }

    companion object {
        /** The server's own limit for a registration token (a sealed relay token must fit its field). */
        const val MAX_TOKEN = 1024

        /** A short digest, so the app can tell the token changed without keeping it. */
        fun digest(token: String): String =
            MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }
}
