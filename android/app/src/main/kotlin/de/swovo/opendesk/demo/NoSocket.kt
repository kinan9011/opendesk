package de.swovo.opendesk.demo

import de.swovo.opendesk.core.realtime.RealtimeSocket
import de.swovo.opendesk.core.realtime.SocketSignal
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonElement

/** The demo's realtime: nothing connects, nothing is joined, nothing arrives. */
class NoSocket : RealtimeSocket {
    override val signals: Flow<SocketSignal> = emptyFlow()
    override fun connect() = Unit
    override fun disconnect() = Unit
    override fun finish() = Unit
    override fun nudge() = Unit
    override fun join(topic: String, payload: JsonElement) = Unit
    override fun leave(topic: String) = Unit
    override fun push(topic: String, event: String, payload: JsonElement) = Unit
}
