package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeaturesStoreTest {
    private val desk = Desk()
    private val store = FeaturesStore(desk.scope, debounceMs = 30)
    @After fun tearDown() { store.stop(); desk.close() }

    @Test fun collabOffHidesMail() {
        desk.on("GET /v1/ai/config") { json(body = """{"enabled":true,"assistant_name":"Ollie"}""") }
        desk.on("GET /v1/collab") { json(body = """{"enabled":false,"reason":"plan"}""") }
        store.start(desk.client); desk.await { store.state.value.loaded }
        assertFalse(store.state.value.collabOn); assertEquals("plan", store.state.value.collab!!.reason); assertTrue(store.state.value.assistantOn)
    }

    @Test fun aiOffHidesOllie() {
        desk.on("GET /v1/ai/config") { json(404, """{"code":"ai_disabled"}""") }
        desk.on("GET /v1/collab") { json(body = """{"enabled":true}""") }
        store.start(desk.client); desk.await { store.state.value.loaded }
        assertFalse(store.state.value.assistantOn); assertTrue(store.state.value.collabOn)
    }

    @Test fun aRefusalFlipsCollabOffAndStopForgets() {
        desk.on("GET /v1/ai/config") { json(body = """{"enabled":true}""") }
        desk.on("GET /v1/collab") { json(body = """{"enabled":true}""") }
        store.start(desk.client); desk.await { store.state.value.loaded }
        store.collabRefused(); assertFalse(store.state.value.collabOn)
        store.stop(); assertFalse(store.state.value.loaded); assertEquals(null, store.state.value.collab)
    }
}
