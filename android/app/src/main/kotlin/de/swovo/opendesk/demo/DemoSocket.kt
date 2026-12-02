package de.swovo.opendesk.demo

import de.swovo.opendesk.core.realtime.PhoenixFrame
import de.swovo.opendesk.core.realtime.RealtimeSocket
import de.swovo.opendesk.core.realtime.SocketSignal
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The demo's realtime, in process: it joins the topics the app asks for and hands over the events the demo's own writes
 * publish, as the gateway would, so a reply shows in the list the moment it is sent. It is no connection: no object of
 * `java.net` or OkHttp is made here, nothing leaves the phone, and nothing arrives that this run did not publish.
 */
class DemoSocket(private val backend: DemoBackend) : RealtimeSocket {
    private val inbox = Channel<SocketSignal>(Channel.UNLIMITED)
    override val signals: Flow<SocketSignal> = inbox.receiveAsFlow()
    private val topics = LinkedHashSet<String>()
    private var listening: AutoCloseable? = null

    @Synchronized override fun connect() {
        inbox.trySend(SocketSignal.Connecting)
        inbox.trySend(SocketSignal.Open)
        for (topic in topics) inbox.trySend(SocketSignal.Joined(topic, true, JsonObject(emptyMap()), false))
        listening?.close()
        listening = backend.listen { topic, envelope -> if (topic in synchronized(this) { topics.toSet() }) inbox.trySend(SocketSignal.Message(PhoenixFrame(null, null, topic, "event", envelope))) }
    }

    @Synchronized override fun disconnect() { listening?.close(); listening = null }
    @Synchronized override fun finish() { disconnect(); inbox.close() }
    override fun nudge() = Unit
    @Synchronized override fun join(topic: String, payload: JsonElement) { topics += topic }
    @Synchronized override fun leave(topic: String) { topics -= topic }
    override fun push(topic: String, event: String, payload: JsonElement) = Unit
}
