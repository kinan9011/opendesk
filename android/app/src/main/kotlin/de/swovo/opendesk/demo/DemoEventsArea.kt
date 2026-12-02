package de.swovo.opendesk.demo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** `GET /v1/events`: what the realtime service asks to find its place; the demo's outbox is only what this run published, so nothing is behind. */
internal class DemoEventsArea(private val backend: DemoBackend) : DemoBackend.Area {
    override fun handle(call: DemoBackend.Call): DemoBackend.Reply? {
        if (call.match("GET", "events") == null) return null
        return obj("data" to JsonArray(emptyList()), "latest_seq" to JsonPrimitive(backend.latestSeq), "resync" to JsonPrimitive(false))
    }
}
