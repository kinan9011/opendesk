package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.MemoryRefreshSlot
import de.swovo.opendesk.core.support.AppInfo
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** A demo backend with the app's own [ApiClient] on top of it, the way the container wires it, for tests that look at requests and answers. */
class DemoRig(val backend: DemoBackend = DemoBackend.create(strict = true)) {
    val guard = DemoNetworkGuard()
    val http = DemoHttp.client(backend, guard)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val api = ApiClient(DemoSeed.instance, http, MemoryRefreshSlot(), AppInfo("1.0.0", "test"), scope, allowDevHosts = false).also {
        runBlocking { it.adopt(AuthResult(accessToken = Secret("demo-access"), expiresIn = 900, refreshToken = Secret(DemoSeed.REFRESH_TOKEN))) }
        it.setWorkspace(DemoSeed.WORKSPACE_ID)
    }

    /** A request straight through the demo client (no app code in between). */
    fun raw(method: String, path: String, body: String? = null, key: String? = null, workspace: String? = DemoSeed.WORKSPACE_ID): Response {
        val b = Request.Builder().url("https://api.demo.opendesk.invalid/v1/$path").also { r -> workspace?.let { r.header("OD-Workspace", it) } }
        key?.let { b.header("Idempotency-Key", it) }
        when {
            body != null -> b.method(method, body.toRequestBody("application/json".toMediaType()))
            method == "GET" -> b.get()
            else -> b.method(method, ByteArray(0).toRequestBody(null))
        }
        return http.newCall(b.build()).execute()
    }
}
