package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.PushDevice
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray

data class DevicesState(val devices: List<PushDevice> = emptyList(), val loaded: Boolean = false, val error: String? = null)

/** The phones that get this account's push notifications (`/v1/me/devices`, not paginated), and which notification types each one mutes. Account level. */
class DevicesStore(private val api: ApiClient, private val bound: Bound) : SettingsStore {
    private val mutable = MutableStateFlow(DevicesState())
    val state: StateFlow<DevicesState> = mutable.asStateFlow()
    private val sender = Sender(bound, workspaceLevel = false)

    suspend fun load() {
        try {
            val element: JsonElement = api.get("v1/me/devices", emptyMap(), WorkspaceScope.None)
            val array = (element as? JsonArray) ?: ((element as? JsonObject)?.get("data") as? JsonArray) ?: JsonArray(emptyList())
            val rows = ApiJson.decodeFromJsonElement(ListSerializer(PushDevice.serializer()), array).filter { Ids.ok(it.id) }
            if (bound.accountLive()) mutable.value = DevicesState(rows, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    /** Mutes or unmutes one type on one phone (at most 32 types, the server's cap). Only that phone's list is replaced, from the shown copy. */
    suspend fun setMuted(deviceId: String, type: String, muted: Boolean): String? = sender.act {
        val device = mutable.value.devices.firstOrNull { it.id == deviceId } ?: throw Invalid(SettingsText.GONE)
        val next = (if (muted) device.mutedTypes + type else device.mutedTypes - type).distinct()
        if (next.size > 32) throw Invalid("A phone can mute up to 32 kinds.")
        if (next == device.mutedTypes) return@act
        val saved: PushDevice = api.patch("v1/me/devices/${Ids.require(deviceId)}", jsonBody("muted_types" to JsonArray(next.map { JsonPrimitive(it) })), WorkspaceScope.None)
        if (bound.accountLive()) mutable.value = mutable.value.copy(devices = mutable.value.devices.map { if (it.id == saved.id) saved else it })
    }

    /** Removes another phone (this one is managed by the push card, so it is never offered). A `404` is success. */
    suspend fun remove(deviceId: String): String? = sender.act {
        if (mutable.value.devices.firstOrNull { it.id == deviceId }?.current == true) throw Invalid("This phone is managed on the notifications card.")
        try { api.delete("v1/me/devices/${Ids.require(deviceId)}", workspace = WorkspaceScope.None) } catch (error: ApiError) { if (error.statusOrZero != 404) throw error }
        if (bound.accountLive()) mutable.value = mutable.value.copy(devices = mutable.value.devices.filter { it.id != deviceId })
    }
}
