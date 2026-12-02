package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.json
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The test helper that holds an answer at the server: what a test acts on while a request is in flight is really in flight. */
class DeskHoldTest {
    private val desk = Desk()
    @After fun close() = desk.close()

    @Test fun aHeldRequestIsInFlightUntilTheTestReleasesIt() = runBlocking {
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        val held = desk.hold("GET /v1/things") { order += "answered"; json(body = """{"ok":true}""") }
        val call = async(kotlinx.coroutines.Dispatchers.IO) { desk.client.get<JsonObject>("v1/things") }
        held.awaitArrived()
        order += "released"; held.release()
        assertEquals("the answer is given only after the test released it", listOf("released", "answered"), call.let { it.await(); order.toList() })
        assertEquals("true", call.await()["ok"].toString())
        assertTrue(desk.requests("GET /v1/things").size == 1)
    }
}
