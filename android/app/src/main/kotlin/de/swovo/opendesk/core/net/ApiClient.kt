package de.swovo.opendesk.core.net

import de.swovo.opendesk.BuildConfig
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.instance.InstanceUrl
import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.support.AppInfo
import de.swovo.opendesk.core.support.AppLog
import de.swovo.opendesk.core.support.Clock
import de.swovo.opendesk.core.support.Secret
import de.swovo.opendesk.core.support.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.serializer
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The client every API call goes through: no cookies, no cache, no redirects, no logging. */
fun apiHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .cache(null)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

/** Which `OD-Workspace` a request carries. */
sealed interface WorkspaceScope {
    /** The workspace the app has open. */
    data object Current : WorkspaceScope
    /** No workspace header (account routes). */
    data object None : WorkspaceScope
    data class Id(val id: String) : WorkspaceScope
}

/** How many refused keys (and their substitutes) a client remembers; the least recently used one is forgotten first. */
internal const val MAX_REFUSED_KEYS = 2048

class ApiRequest(
    val method: String,
    val path: String,
    val query: Map<String, String> = emptyMap(),
    val body: String? = null,
    val authorized: Boolean = true,
    val workspace: WorkspaceScope = WorkspaceScope.Current,
    val idempotencyKey: String? = null,
    val accept: String = "application/json",
    val timeoutSeconds: Long = 30,
    /** A body that is not JSON text (a multipart upload); takes the place of [body]. */
    val rawBody: okhttp3.RequestBody? = null,
)

class ApiResponse(val status: Int, val body: ByteArray, val requestId: String?, val rateLimit: RateLimitInfo?, val retryAfterSeconds: Int? = null) {
    fun text(): String = body.toString(Charsets.UTF_8)
}

/** Where a client keeps its refresh token: the sealed store for an account, or memory during a sign-in. */
interface RefreshTokenSlot {
    /** The record this slot is, or null for memory. Two slots with one name are the same place. */
    val name: String? get() = null
    suspend fun get(): Secret?
    suspend fun set(token: Secret)
    suspend fun clear()
}

class MemoryRefreshSlot : RefreshTokenSlot {
    @Volatile private var token: Secret? = null
    override suspend fun get(): Secret? = token
    override suspend fun set(token: Secret) { this.token = token }
    override suspend fun clear() { token = null }
}

/**
 * The API for one signed-in account on one instance. The access token lives in memory only; the
 * refresh token lives in its [RefreshTokenSlot] (sealed at rest). A 401 refreshes once for every
 * caller at a time and retries the request once; a refused refresh, or a second 401, ends the
 * session ([onSignedOut]). Every request is a native request: `OD-Client: android/<version>` and
 * never an `Origin`.
 */
class ApiClient(
    val instance: Instance,
    private val http: OkHttpClient,
    private var slot: RefreshTokenSlot,
    private val app: AppInfo,
    private val scope: CoroutineScope,
    private val clock: Clock = SystemClock,
    private val allowDevHosts: Boolean = BuildConfig.DEBUG,
    private var onSignedOut: suspend (ApiClient) -> Unit = {},
) {
    @Volatile private var accessToken: Secret? = null
    @Volatile private var accessExpiryMs: Long = 0
    @Volatile private var workspaceId: String? = null
    private val refreshLock = Mutex()
    private var inflight: Deferred<Unit>? = null

    init {
        val url = instance.apiUrl
        require(url.isHttps || (allowDevHosts && InstanceUrl.isDevHost(url.host))) { "the API address must be https" }
    }

    // MARK: Session state

    fun setWorkspace(id: String?) { workspaceId = id }
    fun currentWorkspace(): String? = workspaceId
    fun setSignedOutHandler(handler: suspend (ApiClient) -> Unit) { onSignedOut = handler }
    suspend fun hasRefreshToken(): Boolean = slot.get() != null

    /** Files the refresh token in another slot (the account's own, sealed), moving it from this one. */
    suspend fun bind(to: RefreshTokenSlot) {
        if (to.name != null && to.name == slot.name) {
            slot = to
            return
        }
        val token = slot.get()
        slot.clear()
        slot = to
        if (token != null) to.set(token)
    }

    /** Stores the tokens of a session-issuing answer. */
    suspend fun adopt(result: AuthResult) {
        result.accessToken?.let {
            accessToken = it
            accessExpiryMs = clock.nowMs() + maxOf((result.expiresIn ?: 900) - 30, 30) * 1000L
        }
        result.refreshToken?.takeIf { !it.isEmpty }?.let { slot.set(it) }
    }

    suspend fun clearTokens() {
        accessToken = null
        accessExpiryMs = 0
        slot.clear()
    }

    /** Ends the session on the server (`refresh_token` in the body), then forgets it here, whatever the network says. */
    suspend fun signOut() {
        val token = slot.get()
        if (token != null) {
            try {
                val body = jsonBody("refresh_token" to token.reveal()).toString()
                perform(ApiRequest("POST", "v1/auth/logout", body = body, authorized = false, workspace = WorkspaceScope.None, timeoutSeconds = 10), allowRefresh = false)
            } catch (_: Exception) {
                // The local wipe below is what counts; the server also ends sessions it no longer hears from.
            }
        }
        clearTokens()
    }

    /** A fresh access token (for the realtime token call's siblings and image loads). */
    suspend fun validAccessToken(): Secret {
        accessToken?.let { if (accessExpiryMs > clock.nowMs()) return it }
        refresh()
        return accessToken ?: throw ApiError.SignedOut()
    }

    /** Single-flight refresh: every caller waiting on an expired token shares one call. */
    suspend fun refresh() {
        val job = refreshLock.withLock {
            inflight ?: scope.async { performRefresh() }.also { inflight = it }
        }
        try {
            job.await()
        } finally {
            refreshLock.withLock { if (inflight === job) inflight = null }
        }
    }

    private suspend fun performRefresh() {
        val token = slot.get() ?: throw ApiError.SignedOut()
        val body = jsonBody("refresh_token" to token.reveal()).toString()
        try {
            val response = perform(ApiRequest("POST", "v1/auth/refresh", body = body, authorized = false, workspace = WorkspaceScope.None), allowRefresh = false)
            val result = try {
                ApiJson.decodeFromString(AuthResult.serializer(), response.text())
            } catch (_: Exception) {
                throw ApiError.Decoding()
            }
            if (result.accessToken == null) throw ApiError.SignedOut()
            adopt(result)
        } catch (error: ApiError.Problem) {
            if (error.status == 401 || error.status == 403) {
                endSession()
                throw ApiError.SignedOut()
            }
            throw error
        }
    }

    private suspend fun endSession() {
        clearTokens()
        AppLog.warn(AppLog.Event.RefreshRejected)
        val handler = onSignedOut
        scope.launch { handler(this@ApiClient) }
    }

    // MARK: Requests

    suspend fun <T> send(request: ApiRequest, serializer: KSerializer<T>): T {
        val response = perform(request, allowRefresh = true)
        if (serializer.descriptor.serialName == EmptyBody.serializer().descriptor.serialName) {
            @Suppress("UNCHECKED_CAST")
            return EmptyBody() as T
        }
        return try {
            ApiJson.decodeFromString(serializer, response.text())
        } catch (_: Exception) {
            throw ApiError.Decoding()
        }
    }

    suspend inline fun <reified T> get(
        path: String,
        query: Map<String, String> = emptyMap(),
        workspace: WorkspaceScope = WorkspaceScope.Current,
        authorized: Boolean = true,
    ): T = send(ApiRequest("GET", path, query, null, authorized, workspace), serializer<T>())

    suspend inline fun <reified T> post(
        path: String,
        body: JsonElement? = null,
        workspace: WorkspaceScope = WorkspaceScope.Current,
        authorized: Boolean = true,
        idempotencyKey: String? = null,
    ): T = send(ApiRequest("POST", path, body = (body ?: JsonObject(emptyMap())).toString(), authorized = authorized, workspace = workspace, idempotencyKey = idempotencyKey), serializer<T>())

    suspend inline fun <reified T> patch(path: String, body: JsonElement, workspace: WorkspaceScope = WorkspaceScope.Current): T =
        send(ApiRequest("PATCH", path, body = body.toString(), workspace = workspace), serializer<T>())

    suspend inline fun <reified T> put(path: String, body: JsonElement, workspace: WorkspaceScope = WorkspaceScope.Current): T =
        send(ApiRequest("PUT", path, body = body.toString(), workspace = workspace), serializer<T>())

    /** `POST` of one file as multipart `file` (the name already cleaned by the caller); the part's type is always opaque, the server decides what the file is. */
    suspend fun <T> upload(path: String, filename: String, bytes: ByteArray, serializer: KSerializer<T>, idempotencyKey: String? = null): T {
        val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("file", filename, bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        return send(ApiRequest("POST", path, rawBody = body, idempotencyKey = idempotencyKey, timeoutSeconds = 120), serializer)
    }

    /** A `PUT`/`PATCH` of one file as multipart `file` (an avatar). */
    suspend fun <T> uploadAs(method: String, path: String, filename: String, bytes: ByteArray, serializer: KSerializer<T>, workspace: WorkspaceScope = WorkspaceScope.Current): T {
        val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("file", filename, bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        return send(ApiRequest(method, path, rawBody = body, workspace = workspace, timeoutSeconds = 120), serializer)
    }

    /**
     * A streamed `POST` (`text/event-stream`, Ollie's runs). Goes through the same [build] as every request (https, no dot
     * segments), refreshes a 401 once, answers a non-2xx with the problem the other calls throw, hands a JSON answer over
     * as one `result` event and cancels the call when the collector goes away. The stream is not stored by the idempotency
     * layer; a key is still sent so the server can tell a retry of the same decision from a new one.
     */
    fun stream(path: String, body: JsonElement, idempotencyKey: String? = null, workspace: WorkspaceScope = WorkspaceScope.Current): Flow<SseEvent> = channelFlow {
        val request = ApiRequest("POST", path, body = body.toString(), workspace = workspace, idempotencyKey = idempotencyKey, accept = "text/event-stream", timeoutSeconds = STREAM_SECONDS)
        var token = validAccessToken()
        var refreshed = false
        while (true) {
            // A stream is never sent again by the transport: a decision whose connection dropped is read back by the caller, not repeated.
            val client = http.newBuilder().retryOnConnectionFailure(false).callTimeout(STREAM_SECONDS, TimeUnit.SECONDS).readTimeout(STREAM_SECONDS, TimeUnit.SECONDS).build()
            val call = client.newCall(build(request, token))
            val cancel = coroutineContext[Job]!!.invokeOnCompletion { call.cancel() }
            var retry = false
            try {
                withContext(Dispatchers.IO) {
                    val response = try { call.execute() } catch (error: IOException) { throw ApiError.transport(error) }
                    response.use { r ->
                        if (r.code !in 200..299) {
                            val failure = problem(ApiResponse(r.code, r.body.source().let { src -> src.request(MAX_PROBLEM_BYTES); src.buffer.readByteArray(minOf(src.buffer.size, MAX_PROBLEM_BYTES)) }, r.header("X-Request-Id"), null, r.header("Retry-After")?.trim()?.toIntOrNull()))
                            if (failure.isUnauthenticated && !refreshed) { retry = true; return@use }
                            if (failure.isUnauthenticated) { endSession(); throw ApiError.SignedOut() }
                            throw failure
                        }
                        val type = r.header("Content-Type").orEmpty()
                        if (type.contains("application/json")) {
                            val source = r.body.source()
                            source.request(MAX_STREAM_BYTES + 1)
                            if (source.buffer.size > MAX_STREAM_BYTES) throw ApiError.Decoding()
                            trySendBlocking(SseEvent("result", source.readUtf8()))
                        } else {
                            SseReader().read(r.body.source()) { trySendBlocking(it) }
                        }
                    }
                }
            } catch (error: IOException) {
                if (error is ApiError) throw error
                throw ApiError.transport(error)
            } finally {
                cancel.dispose()
            }
            if (!retry) break
            accessToken = null
            accessExpiryMs = 0
            refresh()
            token = accessToken ?: throw ApiError.SignedOut()
            refreshed = true
        }
    }

    suspend fun delete(path: String, body: JsonElement? = null, workspace: WorkspaceScope = WorkspaceScope.Current) {
        send(ApiRequest("DELETE", path, body = body?.toString(), workspace = workspace), EmptyBody.serializer())
    }

    // MARK: Plumbing

    /**
     * The key a caller's request is sent under. The server keeps every answer below 500 (not 429, not 499) of a POST under its Idempotency-Key for 24 hours and replays it to every request with the same
     * key, route, query and body, so a retry of a request the server REFUSED under the refused key never runs: it gets the stale refusal (a `409` that was true then, a provider that was down, a plan that
     * was full). So after a stored refusal the caller's key (the original) is answered for by a substitute, and the substitute is **stable**: every retry of that request goes out under the same one, which is
     * what makes a retry of a lost answer a replay and not a second run (a widget made twice, a reply sent twice). The substitute is replaced only when the server stores a refusal of the one that was sent.
     * A transport failure, a 5xx, a 429, a 499, a 401 and the two answers the middleware writes itself (`idempotency_in_progress`, `idempotency_key_reused`) keep it. A stored success keeps it too: a retry replays.
     * original key -> substitute, least recently used out first (a read refreshes the order).
     */
    private val substitutes = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > rememberedKeys
    }

    /** How many original keys are remembered (a test lowers it to look at the eviction). */
    @Volatile internal var rememberedKeys = MAX_REFUSED_KEYS

    /** The key to send for the caller's [original]: itself, or its substitute once the server has refused a request under it. */
    private fun sendKey(original: String?): String? = original?.let { synchronized(substitutes) { substitutes[it] ?: it } }

    /** The server's `skipPrefixes` (`internal/idempotency/idempotency.go`): POST routes it never keeps answers for. */
    private val unkept = listOf("/v1/auth/", "/v1/me/password", "/v1/me/passkeys/register/", "/v1/realtime/token", "/v1/inbound/", "/v1/billing/stripe/", "/v1/widget/", "/v1/public/", "/v1/admin/")

    private fun noteRefusal(request: ApiRequest, original: String?, error: ApiError.Problem) {
        if (original == null || request.method != "POST" || error.isUnauthenticated) return
        if (unkept.any { ("/" + request.path.trimStart('/')).startsWith(it) }) return
        if (error.status !in 400..498 || error.status == 429) return
        if (error.code == "idempotency_in_progress" || error.code == "idempotency_key_reused") return
        synchronized(substitutes) { substitutes[original] = java.util.UUID.randomUUID().toString() }
    }

    private fun build(request: ApiRequest, token: Secret?, key: String? = request.idempotencyKey): Request {
        val segments = request.path.trim('/').split('/').filter { it.isNotEmpty() }
        // An id that reached a path can never climb out of its route: OkHttp would resolve `..` against the API address.
        require(segments.none { it == "." || it == ".." }) { "a path segment must not be a dot segment" }
        val url: HttpUrl = instance.apiUrl.newBuilder().apply {
            segments.forEach { addPathSegment(it) }
            request.query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        require(url.isHttps || (allowDevHosts && InstanceUrl.isDevHost(url.host))) { "the API address must be https" }
        val builder = Request.Builder().url(url)
            .header("Accept", request.accept)
            .header("OD-Client", app.clientHeader)
        val body = request.rawBody ?: request.body?.toRequestBody(JSON)
        when {
            body != null -> builder.method(request.method, body)
            request.method == "GET" -> builder.get()
            else -> builder.method(request.method, ByteArray(0).toRequestBody(null))
        }
        key?.let { builder.header("Idempotency-Key", it) }
        when (val scopeOf = request.workspace) {
            WorkspaceScope.Current -> workspaceId?.let { builder.header("OD-Workspace", it) }
            is WorkspaceScope.Id -> builder.header("OD-Workspace", de.swovo.opendesk.core.support.Ids.require(scopeOf.id))
            WorkspaceScope.None -> Unit
        }
        token?.let { builder.header("Authorization", "Bearer ${it.reveal()}") }
        return builder.build()
    }

    private suspend fun perform(request: ApiRequest, allowRefresh: Boolean): ApiResponse {
        var rateRetried = false
        var token = if (request.authorized) validAccessToken() else null
        var refreshed = false
        val key = sendKey(request.idempotencyKey)
        while (true) {
            val response = transport(build(request, token, key), request.timeoutSeconds)
            if (response.status in 200..299) return response
            val error = problem(response)
            noteRefusal(request, request.idempotencyKey, error)
            if (allowRefresh && request.authorized && error.isUnauthenticated) {
                // Another caller may have refreshed while this request was in flight.
                if (refreshed) {
                    endSession()
                    throw ApiError.SignedOut()
                }
                val current = accessToken
                if (current == null || current === token) {
                    accessToken = null
                    accessExpiryMs = 0
                    refresh()
                }
                token = accessToken ?: throw ApiError.SignedOut()
                refreshed = true
                continue
            }
            val wait = error.retryAfterSeconds
            if (response.status == 429 && request.method == "GET" && !rateRetried && wait != null && wait <= MAX_AUTO_RETRY_SECONDS) {
                rateRetried = true
                delay(wait * 1000L)
                continue
            }
            throw error
        }
    }

    private fun problem(response: ApiResponse): ApiError.Problem {
        val parsed = try {
            ApiJson.decodeFromString(ApiError.ProblemBody.serializer(), response.text())
        } catch (_: Exception) {
            null
        }
        return ApiError.Problem(
            status = response.status,
            code = parsed?.code,
            title = parsed?.title,
            detail = parsed?.detail,
            fieldErrors = parsed?.errors.orEmpty(),
            requestId = response.requestId,
            retryAfterSeconds = response.retryAfterSeconds ?: response.rateLimit?.resetSeconds.takeIf { response.status == 429 },
            rateLimit = response.rateLimit,
        )
    }

    private suspend fun transport(request: Request, timeoutSeconds: Long): ApiResponse {
        // A request that changes something and has no idempotency key is never sent again by the transport after a reset (a refresh
        // token would be used twice, a message sent twice); reads and keyed requests are safe to resend and keep OkHttp's default.
        val unkeyedWrite = request.method != "GET" && request.header("Idempotency-Key") == null
        val client = if (timeoutSeconds == 30L && !unkeyedWrite) http else http.newBuilder().apply {
            if (timeoutSeconds != 30L) { callTimeout(timeoutSeconds, TimeUnit.SECONDS); readTimeout(timeoutSeconds, TimeUnit.SECONDS) }
            if (unkeyedWrite) retryOnConnectionFailure(false)
        }.build()
        val call = client.newCall(request)
        val response = try {
            call.await()
        } catch (error: IOException) {
            throw ApiError.transport(error)
        }
        return response.use {
            ApiResponse(
                status = it.code,
                body = it.body.bytes(),
                requestId = it.header("X-Request-Id"),
                rateLimit = RateLimitInfo(
                    it.header("RateLimit-Limit")?.toIntOrNull(),
                    it.header("RateLimit-Remaining")?.toIntOrNull(),
                    it.header("RateLimit-Reset")?.toIntOrNull(),
                ),
                retryAfterSeconds = it.header("Retry-After")?.trim()?.toIntOrNull(),
            )
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        const val MAX_AUTO_RETRY_SECONDS = 10
        const val STREAM_SECONDS = 300L
        const val MAX_STREAM_BYTES = 4L * 1024 * 1024
        const val MAX_PROBLEM_BYTES = 64L * 1024
    }
}
