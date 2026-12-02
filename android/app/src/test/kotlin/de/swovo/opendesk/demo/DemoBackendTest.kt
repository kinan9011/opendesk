package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.Me
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.ApiError
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import de.swovo.opendesk.core.net.ApiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The in-process API: the shapes of contracts/api.md, answered through the app's own client. */
class DemoBackendTest {
    private val rig = DemoRig(DemoBackend.create(strict = false))

    @Test fun meDecodesThroughTheAppsOwnModelAndTheMemberIsAnAgent() = runBlocking {
        val me: Me = rig.api.get("v1/me")
        assertEquals(DemoSeed.USER_ID, me.user.id)
        assertTrue(me.memberships.isNotEmpty())
        assertTrue("the demo member is never an admin", me.memberships.all { it.role == Role.Agent })
    }

    @Test fun refreshAnswersConstantDemoTokensAndNothingElse() {
        val answer = rig.raw("POST", "auth/refresh", """{"refresh_token":"${DemoSeed.REFRESH_TOKEN}"}""")
        val body = ApiJson.parseToJsonElement(answer.body.string()).jsonObject
        assertEquals(200, answer.code)
        assertTrue(body["access_token"]!!.jsonPrimitive.content.startsWith("demo-"))
        assertTrue(body["refresh_token"]!!.jsonPrimitive.content == DemoSeed.REFRESH_TOKEN)
    }

    @Test fun aWrongRefreshTokenIsRefusedAndNoTokenIsIssued() {
        rig.raw("POST", "auth/refresh", """{"refresh_token":"another-token"}""").use {
            assertEquals(401, it.code)
            assertTrue("access_token" !in it.body.string())
        }
    }

    @Test fun anUnknownRouteIsAProblemWithACodeAndNeverAnHtmlPage() = runBlocking {
        try {
            rig.api.get<JsonObject>("v1/nothing-here")
            fail("expected a problem")
        } catch (error: ApiError.Problem) {
            assertEquals(404, error.status)
            assertEquals("not_found", error.code)
        }
    }

    @Test fun strictModeThrowsOnAnUnknownRouteAndRecordsEveryRouteHit() {
        val strict = DemoRig(DemoBackend.create(strict = true))
        strict.raw("GET", "me").close()
        try {
            strict.raw("GET", "nothing-here")
            fail("strict mode must refuse a route the demo does not serve")
        } catch (expected: DemoBackend.Unserved) {
            assertEquals("GET nothing-here", expected.route)
        }
        assertEquals(listOf("GET me", "GET nothing-here"), strict.backend.hits)
    }

    @Test fun anAnswerWithNoBodyIs204AndAProblemCarriesStatusCodeAndDetail() {
        val backend = DemoBackend.create(strict = false)
        backend.add { call -> if (call.match("DELETE", "things/*") != null) DemoBackend.Reply(204, null) else if (call.match("GET", "boom") != null) throw DemoBackend.Failure(422, "validation_failed", "Nope.") else null }
        val r = DemoRig(backend)
        r.raw("DELETE", "things/a").use { assertEquals(204, it.code); assertEquals(0, it.body.bytes().size) }
        val problem = r.raw("GET", "boom").use { ApiJson.parseToJsonElement(it.body.string()).jsonObject }
        assertEquals("validation_failed", problem["code"]!!.jsonPrimitive.content)
        assertEquals("422", problem["status"]!!.jsonPrimitive.content)
        assertNotNull(problem["detail"])
    }

    @Test fun aKeyedPostReplaysItsStoredAnswerAndRunsOnce() {
        val backend = DemoBackend.create(strict = false)
        var runs = 0
        backend.add { call -> if (call.match("POST", "things") != null) { runs++; DemoBackend.Reply(201, ApiJson.parseToJsonElement("""{"n":$runs}""")) } else null }
        val r = DemoRig(backend)
        val first = r.raw("POST", "things", "{}", key = "k1").use { it.body.string() }
        val second = r.raw("POST", "things", "{}", key = "k1").use { it.body.string() }
        assertEquals(first, second)
        assertEquals(1, runs)
        r.raw("POST", "things", "{}", key = "k2").close()
        assertEquals(2, runs)
    }

    @Test fun aChangedBodyUnderTheSameKeyIsRefusedLikeTheServer() {
        val backend = DemoBackend.create(strict = false)
        backend.add { call -> if (call.match("POST", "things") != null) DemoBackend.Reply(201, JsonObject(emptyMap())) else null }
        val r = DemoRig(backend)
        r.raw("POST", "things", """{"a":1}""", key = "k").close()
        r.raw("POST", "things", """{"a":2}""", key = "k").use {
            assertEquals(422, it.code)
            assertEquals("idempotency_key_reused", ApiJson.parseToJsonElement(it.body.string()).jsonObject["code"]!!.jsonPrimitive.content)
        }
    }

    @Test fun aStoredRefusalReplaysAndAServerErrorIsNotStored() {
        val backend = DemoBackend.create(strict = false)
        var runs = 0
        backend.add { call ->
            when {
                call.match("POST", "refuse") != null -> { runs++; throw DemoBackend.Failure(409, "conflict", "Taken.") }
                call.match("POST", "break") != null -> { runs++; throw DemoBackend.Failure(503, "unavailable", "Later.") }
                else -> null
            }
        }
        val r = DemoRig(backend)
        repeat(2) { r.raw("POST", "refuse", "{}", key = "a").close() }
        assertEquals("a 4xx is stored and replayed", 1, runs)
        runs = 0
        repeat(2) { r.raw("POST", "break", "{}", key = "b").close() }
        assertEquals("a 5xx is never stored", 2, runs)
    }

    @Test fun anAuthRouteIsNeverStoredUnderAKey() {
        val backend = DemoBackend.create(strict = false)
        var runs = 0
        backend.add { call -> if (call.match("POST", "auth/x") != null) { runs++; DemoBackend.Reply(200, JsonObject(emptyMap())) } else null }
        val r = DemoRig(backend)
        repeat(2) { r.raw("POST", "auth/x", "{}", key = "k").close() }
        assertEquals(2, runs)
    }

    @Test fun aClosedBackendAnswersNothing() {
        rig.backend.close()
        try {
            rig.raw("GET", "me")
            fail("a closed demo must not answer")
        } catch (expected: java.io.IOException) {
            assertTrue(expected.message.orEmpty().contains("demo"))
        }
    }

    @Test fun twoBackendsNeverShareState() {
        val a = DemoBackend.create(strict = false)
        val b = DemoBackend.create(strict = false)
        a.add { call -> if (call.match("GET", "only-a") != null) DemoBackend.Reply(200, JsonObject(emptyMap())) else null }
        DemoRig(a).raw("GET", "only-a").use { assertEquals(200, it.code) }
        DemoRig(b).raw("GET", "only-a").use { assertEquals(404, it.code) }
    }

    @Test fun theSecondWorkspaceHasNoDataAndIsNeverAnsweredWithTheFirstOnes() {
        val rig = DemoRig(DemoBackend.create(strict = false))
        rig.raw("GET", "tickets").use { assertEquals(200, it.code) }
        rig.raw("GET", "tickets", workspace = DemoSeed.SECOND_WORKSPACE_ID).use { assertEquals("Harbor Notes has no data in the demo", 404, it.code) }
        rig.raw("GET", "contacts", workspace = DemoSeed.SECOND_WORKSPACE_ID).use { assertEquals(404, it.code) }
        rig.raw("GET", "me", workspace = null).use { assertEquals("what is not a workspace's answers as before", 200, it.code) }
    }

    /** The pages of the W6b wave are not in the demo: the backend serves none of their routes, with any method. A later demo area that serves one of them must change this test on purpose (and the menu test beside it). */
    @Test fun noRouteOfTheCarriedSettingsPagesIsServedWithAnyMethod() {
        val routes = listOf(
            "GET" to "collab/accounts", "GET" to "collab/accounts?manage=true", "PATCH" to "collab/accounts/a1", "DELETE" to "collab/accounts/a1", "POST" to "collab/accounts/a1/sync",
            "GET" to "collab/categories", "PUT" to "collab/categories/workspace", "DELETE" to "collab/categories/workspace", "PUT" to "collab/categories/teams/t1", "DELETE" to "collab/categories/teams/t1", "PUT" to "collab/categories/team-order",
            "GET" to "me/assistant-peer", "PUT" to "me/assistant-peer", "GET" to "me/assistant-peer/asks",
            "GET" to "ai/agent/report?from=2026-01-01&to=2026-01-02", "GET" to "ai/agent/setup", "GET" to "ai/agent/review", "POST" to "ai/agent/review/x1/dismiss", "POST" to "ai/agent/improve",
            "GET" to "widgets", "PATCH" to "widgets/w1",
        )
        for ((method, path) in routes) rig.raw(method, path, if (method == "GET" || method == "DELETE") null else "{}").use { assertEquals("$method $path", 404, it.code) }
    }

    /** The channel items of W6c (support channel destinations, brand pictures and the custom help center address, a new mailbox) are not in the demo: the backend serves none of their routes, with any method. */
    @Test fun noRouteOfTheChannelItemsIsServedWithAnyMethod() {
        val routes = listOf(
            "GET" to "support-channels/destinations", "POST" to "support-channels/destinations", "PATCH" to "support-channels/destinations/d1", "DELETE" to "support-channels/destinations/d1", "GET" to "support-channels/connections/c1/destinations",
            "PUT" to "brands/b1/images/logo", "DELETE" to "brands/b1/images/logo", "PUT" to "brands/b1/help-domain", "POST" to "brands/b1/help-domain/check", "DELETE" to "brands/b1/help-domain",
            "POST" to "mailboxes", "GET" to "mailboxes/connect-options",
        )
        for ((method, path) in routes) rig.raw(method, path, if (method == "GET" || method == "DELETE") null else "{}").use { assertEquals("$method $path", 404, it.code) }
    }
}
