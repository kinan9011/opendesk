package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.AuthConfig
import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.model.Me
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.support.Secret
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Sign-in and the person: refresh, `me`, the auth options. The demo signs in with the constant demo token and nothing else. */
internal class DemoAccountArea : DemoBackend.Area {
    private fun <T> json(serializer: kotlinx.serialization.KSerializer<T>, value: T): JsonElement = ApiJson.encodeToJsonElement(serializer, value)

    override fun handle(call: DemoBackend.Call): DemoBackend.Reply? {
        if (call.match("POST", "auth/refresh") != null) {
            if (call.string("refresh_token") != DemoSeed.REFRESH_TOKEN) throw DemoBackend.Failure(401, "invalid_token", "The demo session ended.")
            val result = AuthResult(accessToken = Secret(DemoSeed.ACCESS_TOKEN), expiresIn = 900, refreshToken = Secret(DemoSeed.REFRESH_TOKEN), user = DemoSeed.user)
            return DemoBackend.Reply(200, json(AuthResult.serializer(), result))
        }
        if (call.match("POST", "auth/logout") != null) return DemoBackend.Reply(204, null)
        if (call.match("GET", "auth/config") != null) return DemoBackend.Reply(200, json(AuthConfig.serializer(), AuthConfig(passwordLogin = true, signupEnabled = false, passkeys = false)))
        if (call.match("GET", "me") != null) return DemoBackend.Reply(200, json(Me.serializer(), Me(DemoSeed.user, DemoSeed.memberships)))
        if (call.match("POST", "me/heartbeat") != null) return DemoBackend.Reply(204, null)
        return null
    }
}
