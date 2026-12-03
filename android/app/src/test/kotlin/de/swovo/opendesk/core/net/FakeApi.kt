package de.swovo.opendesk.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** The API model the app is tested against: users, sessions that rotate, a revocable refresh token, `/v1/me`. */
class FakeApi {
    class FakeUser(val id: String, val email: String, val name: String = "Ada", var password: String = "pw", var workspaces: List<String> = listOf("w1"), var totp: String? = null)
    class FakeSession(val id: String, val userId: String, var access: String, var refresh: String, var revoked: Boolean = false, val recent: Boolean = false)

    val users = CopyOnWriteArrayList<FakeUser>()
    private val byRefresh = ConcurrentHashMap<String, FakeSession>()
    private val byAccess = ConcurrentHashMap<String, FakeSession>()
    val sessions = CopyOnWriteArrayList<FakeSession>()
    val requests = CopyOnWriteArrayList<RecordedRequest>()
    val refreshCount = AtomicInteger()
    val logoutCount = AtomicInteger()
    val loginBodies = CopyOnWriteArrayList<JsonObject>()
    private val counter = AtomicInteger()
    val bodies = ConcurrentHashMap<String, CopyOnWriteArrayList<JsonObject>>()
    /** Login, registration and reset need a fresh Turnstile token (single use). */
    @Volatile var turnstileRequired = false
    private val usedTurnstile = ConcurrentHashMap.newKeySet<String>()
    @Volatile var changePasswordOnLogin = false
    @Volatile var requireRecentLogin = false
    @Volatile var turnstileSiteKey: String? = null
    /** `native.android_push` and `native.relay_url` of the auth config. */
    @Volatile var androidPush = "off"
    @Volatile var relayUrl: String? = null
    val devices = ConcurrentHashMap<String, JsonObject>()
    val passkeyTokens = ConcurrentHashMap<String, Boolean>()
    /** The signed-in passkeys: id to name. */
    val passkeys = ConcurrentHashMap<String, String>()
    /** One-time login codes: code -> the PKCE challenge its flow started with. */
    val oauthCodes = ConcurrentHashMap<String, String>()
    @Volatile var meDown = false
    /** When set, the two-factor setup and enable calls wait for it before answering: a request that is still out while the person signs out. */
    @Volatile var hold: java.util.concurrent.CountDownLatch? = null
    /** Keeps a password sign-in (the step of a sign-in prompt) in flight until the latch opens. */
    @Volatile var holdLogin: java.util.concurrent.CountDownLatch? = null
    /** Whose session the next passkey sign-in makes (a discoverable passkey can belong to anyone); the first user when unset. */
    @Volatile var passkeyUserId: String? = null
    /** A sign-in answer without the user (an older or odd server): it cannot be matched to the open account. */
    @Volatile var omitUser = false
    /** A sign-in answer without the refresh token (a server that does not know the app as a native client). */
    @Volatile var omitRefresh = false
    /** Answered once by the next login: a captcha refusal, to test how the app reports it. */
    @Volatile var loginError: Pair<Int, String>? = null

    fun user(id: String, workspaces: List<String> = listOf("w1")) = FakeUser(id, "$id@acme.com", "User $id", workspaces = workspaces).also { users += it }

    fun newSession(user: FakeUser, recent: Boolean = false): FakeSession {
        val n = counter.incrementAndGet()
        return FakeSession("s-$n", user.id, "acc-$n", "ref-$n", recent = recent).also { sessions += it; byRefresh[it.refresh] = it; byAccess[it.access] = it }
    }

    fun revoke(session: FakeSession) { session.revoked = true }
    fun live() = sessions.filter { !it.revoked }

    /** A session as the real server answers it: the tokens and the user the session is for. */
    fun resultJson(s: FakeSession): String {
        if (omitRefresh) return """{"access_token":"${s.access}","expires_in":900,"user":{"id":"${s.userId}","email":"${users.firstOrNull { it.id == s.userId }?.email.orEmpty()}","name":"${users.firstOrNull { it.id == s.userId }?.name.orEmpty()}"}}"""
        if (omitUser) return tokens(s.access, s.refresh)
        val user = users.firstOrNull { it.id == s.userId } ?: return tokens(s.access, s.refresh)
        return tokens(s.access, s.refresh).dropLast(1) + ""","user":{"id":"${user.id}","email":"${user.email}","name":"${user.name}"}}"""
    }

    fun handle(request: RecordedRequest): MockResponse {
        requests += request
        val body = request.bodyText.takeIf { it.isNotBlank() }?.let { Json.parseToJsonElement(it).jsonObject }
        body?.let { bodies.getOrPut(request.route) { CopyOnWriteArrayList() } += it }
        if (request.route == "POST /v1/auth/login") holdLogin?.await()
        if (request.route == "POST /v1/auth/totp/setup" || request.route == "POST /v1/auth/totp/enable") hold?.await()
        if (turnstileRequired && request.route in setOf("POST /v1/auth/login", "POST /v1/auth/register", "POST /v1/auth/password/forgot")) {
            val token = body?.get("turnstile_token")?.jsonPrimitive?.content
            if (token.isNullOrEmpty() || !usedTurnstile.add(token)) return json(400, """{"code":"captcha_failed"}""")
        }
        return when (request.route) {
            "POST /v1/auth/register" -> {
                val email = body?.get("email")?.jsonPrimitive?.content.orEmpty()
                if (users.any { it.email == email }) json(409, """{"code":"email_taken"}""") else
                    json(body = resultJson(newSession(FakeUser("n${users.size + 1}", email, body?.get("name")?.jsonPrimitive?.content.orEmpty(), body?.get("password")?.jsonPrimitive?.content.orEmpty()).also { users += it })))
            }
            "POST /v1/auth/password/forgot" -> json(204, "")
            "POST /v1/auth/passkey/login/begin" -> {
                val token = "pk-${passkeyTokens.size + 1}"
                passkeyTokens[token] = true
                json(body = """{"options":{"publicKey":{"challenge":"Y2hhbGxlbmdl","rpId":"app.opendesk.sh","userVerification":"preferred"}},"passkey_token":"$token"}""")
            }
            "POST /v1/auth/passkey/login/finish" -> {
                val token = body?.get("passkey_token")?.jsonPrimitive?.content.orEmpty()
                if (passkeyTokens.put(token, false) != true) json(401, """{"code":"invalid_credentials"}""")
                else json(body = resultJson(newSession(users.first { it.id == (passkeyUserId ?: users.first().id) }, recent = true)))
            }
            "POST /v1/me/passkeys/register/begin" -> {
                caller(request) ?: return json(401, """{"code":"unauthenticated"}""")
                json(body = """{"options":{"publicKey":{"challenge":"Y2hhbGxlbmdl","rp":{"id":"app.opendesk.sh","name":"opendesk"},"user":{"id":"dQ","name":"a","displayName":"a"}}},"passkey_token":"reg-1"}""")
            }
            "POST /v1/me/passkeys/register/finish" -> {
                caller(request) ?: return json(401, """{"code":"unauthenticated"}""")
                passkeys["pk"] = body?.get("name")?.jsonPrimitive?.content ?: "Passkey"
                json(201, """{"id":"pk","name":"${passkeys["pk"]}","backed_up":true}""")
            }
            "POST /v1/auth/oauth/exchange" -> {
                val code = body?.get("code")?.jsonPrimitive?.content.orEmpty()
                val challenge = oauthCodes.remove(code) // spent whether or not the verifier fits
                val verifier = body?.get("code_verifier")?.jsonPrimitive?.content.orEmpty()
                if (challenge == null || de.swovo.opendesk.core.security.Pkce.challenge(verifier) != challenge) json(400, """{"code":"invalid_code"}""")
                else json(body = resultJson(newSession(users.first(), recent = true)))
            }
            "POST /v1/auth/login" -> {
                body?.let { loginBodies += it }
                loginError?.let { loginError = null; return json(it.first, it.second) }
                val user = users.firstOrNull { it.email == body?.get("email")?.jsonPrimitive?.content }
                when {
                    user == null || user.password != body?.get("password")?.jsonPrimitive?.content -> json(401, """{"code":"invalid_credentials"}""")
                    user.totp != null -> json(body = """{"mfa_required":true,"mfa_token":"mfa-${user.id}"}""")
                    else -> json(body = resultJson(newSession(user, recent = true)).let { if (changePasswordOnLogin) it.dropLast(1) + ""","change_password":true}""" else it })
                }
            }
            "POST /v1/auth/mfa" -> {
                val user = users.firstOrNull { "mfa-${it.id}" == body?.get("mfa_token")?.jsonPrimitive?.content }
                if (user != null && user.totp == body?.get("code")?.jsonPrimitive?.content) json(body = resultJson(newSession(user, recent = true))) else json(400, """{"code":"invalid_code"}""")
            }
            "POST /v1/auth/refresh" -> {
                refreshCount.incrementAndGet()
                val s = byRefresh[body?.get("refresh_token")?.jsonPrimitive?.content]
                if (s == null || s.revoked) json(401, """{"code":"unauthenticated"}""") else {
                    val n = counter.incrementAndGet()
                    byRefresh.remove(s.refresh); byAccess.remove(s.access)
                    s.access = "acc-$n"; s.refresh = "ref-$n"
                    byRefresh[s.refresh] = s; byAccess[s.access] = s
                    json(body = resultJson(s))
                }
            }
            "POST /v1/auth/logout" -> {
                logoutCount.incrementAndGet()
                byRefresh[body?.get("refresh_token")?.jsonPrimitive?.content]?.revoked = true
                json(204, "")
            }
            "GET /v1/me" -> {
                val s = byAccess[request.headers["Authorization"]?.removePrefix("Bearer ")]
                val user = s?.takeIf { !it.revoked }?.let { sess -> users.first { it.id == sess.userId } }
                when {
                    meDown -> json(503, """{"detail":"down"}""")
                    user == null -> json(401, """{"code":"unauthenticated"}""")
                    else -> json(body = """{"user":{"id":"${user.id}","email":"${user.email}","name":"${user.name}","totp_enabled":${user.totp != null}},"memberships":[${user.workspaces.joinToString(",") { """{"workspace":{"id":"$it","name":"WS $it"},"role":"agent"}""" }}]}""")
                }
            }
            "POST /v1/me/devices" -> {
                val s = caller(request) ?: return json(401, """{"code":"unauthenticated"}""")
                val hasToken = body?.get("token") != null
                val hasRelay = body?.get("relay_token") != null
                if (hasToken == hasRelay) return json(422, """{"code":"invalid_request"}""")
                val id = "d-${s.id}"
                devices[id] = body!!
                json(201, """{"id":"$id","platform":"android","current":true,"muted_types":[]}""")
            }
            "POST /v1/workspaces" -> {
                val s = caller(request) ?: return json(401, """{"code":"unauthenticated"}""")
                users.first { it.id == s.userId }.let { it.workspaces = it.workspaces + "w-new" }
                json(201, """{"id":"w-new","name":"${body?.get("name")?.jsonPrimitive?.content}"}""")
            }
            "DELETE /v1/me" -> {
                val s = caller(request) ?: return json(401, """{"code":"unauthenticated"}""")
                sessions.filter { it.userId == s.userId }.forEach { it.revoked = true }
                json(204, "")
            }
            "POST /v1/auth/totp/disable" -> { val s = caller(request) ?: return json(401, """{"code":"unauthenticated"}"""); if (requireRecentLogin && !s.recent) json(403, """{"code":"reauth_required"}""") else json(204, "") }
            "GET /v1/me/passkeys" -> { caller(request) ?: return json(401, """{"code":"unauthenticated"}"""); json(body = """{"data":[${passkeys.entries.joinToString(",") { """{"id":"${it.key}","name":"${it.value}","backed_up":false}""" }}],"next_cursor":null}""") }
            "POST /v1/me/password" -> {
                val s = caller(request) ?: return json(401, """{"code":"unauthenticated"}""")
                val user = users.first { it.id == s.userId }
                val new = body?.get("new_password")?.jsonPrimitive?.content.orEmpty()
                when {
                    user.password != body?.get("current_password")?.jsonPrimitive?.content -> json(400, """{"code":"invalid_credentials"}""")
                    new.length < 12 -> json(422, """{"code":"weak_password","detail":"Use at least 12 characters."}""")
                    else -> { user.password = new; sessions.filter { it !== s && it.userId == user.id }.forEach { it.revoked = true }; json(204, "") }
                }
            }
            "GET /v1/me/sessions" -> {
                val s = caller(request) ?: return json(401, """{"code":"unauthenticated"}""")
                json(body = """{"data":[${sessions.filter { it.userId == s.userId && !it.revoked }.joinToString(",") { """{"id":"${it.id}","current":${it === s}}""" }}],"next_cursor":null}""")
            }
            "POST /v1/auth/totp/setup" -> {
                val s = caller(request) ?: return json(401, """{"code":"unauthenticated"}""")
                if (requireRecentLogin && !s.recent) json(403, """{"code":"reauth_required"}""") else json(body = """{"secret":"JBSWY3DPEHPK3PXP","otpauth_url":"otpauth://totp/x"}""")
            }
            "POST /v1/auth/totp/enable" -> {
                caller(request) ?: return json(401, """{"code":"unauthenticated"}""")
                json(body = """{"recovery_codes":["aaaa-1111","bbbb-2222"]}""")
            }
            "GET /v1/auth/config" -> json(body = """{"providers":[],"password_login":true,${turnstileSiteKey?.let { """"turnstile_site_key":"$it",""" } ?: ""}"native":{"android_push":"$androidPush","relay_url":${relayUrl?.let { "\"$it\"" } ?: "null"}}}""")
            else -> if (request.method == "DELETE" && request.url.encodedPath.startsWith("/v1/me/devices/")) {
                devices.remove(request.url.encodedPath.substringAfterLast('/'))
                json(204, "")
            } else if (request.url.encodedPath.startsWith("/v1/me/passkeys/") && request.method == "PATCH") {
                val id = request.url.encodedPath.substringAfterLast('/')
                if (!passkeys.containsKey(id)) json(404, """{"code":"not_found"}""") else { passkeys[id] = body?.get("name")?.jsonPrimitive?.content.orEmpty(); json(body = """{"id":"$id","name":"${passkeys[id]}","backed_up":false}""") }
            } else if (request.url.encodedPath.startsWith("/v1/me/passkeys/") && request.method == "DELETE") {
                val id = request.url.encodedPath.substringAfterLast('/')
                val s = caller(request) ?: return json(401, """{"code":"unauthenticated"}""")
                if (requireRecentLogin && !s.recent) json(403, """{"code":"reauth_required"}""") else if (passkeys.remove(id) == null) json(404, """{"code":"not_found"}""") else json(204, "")
            } else if (request.method == "DELETE" && request.url.encodedPath.startsWith("/v1/me/sessions/")) {
                val id = request.url.encodedPath.substringAfterLast('/')
                sessions.firstOrNull { it.id == id }?.revoked = true
                json(204, "")
            } else json(404, """{"code":"not_found"}""")
        }
    }

    private fun caller(request: RecordedRequest): FakeSession? = byAccess[request.headers["Authorization"]?.removePrefix("Bearer ")]?.takeIf { !it.revoked }
}
