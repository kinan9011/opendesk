package de.swovo.opendesk.core.realtime

import de.swovo.opendesk.core.support.Secret
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PhoenixFrameTest {
    @Test fun encodesTheV2Array() {
        val frame = PhoenixFrame("1", "2", "workspace:w", "phx_join", JsonObject(mapOf("a" to JsonPrimitive(1))))
        assertEquals("""["1","2","workspace:w","phx_join",{"a":1}]""", frame.text)
        assertEquals("""[null,"5","phoenix","heartbeat",{}]""", PhoenixFrame(null, "5", "phoenix", "heartbeat", JsonObject(emptyMap())).text)
    }

    @Test fun roundTrips() {
        val frame = PhoenixFrame("1", null, "t", "e", JsonObject(mapOf("k" to JsonPrimitive("v"))))
        assertEquals(frame, PhoenixFrame.parse(frame.text))
    }

    @Test fun malformedFramesAreNull() {
        for (bad in listOf("", "{}", "[1,2]", "[null,null,1,2,{}]", "not json", """["1","2","t"]""")) assertNull(bad, PhoenixFrame.parse(bad))
    }

    @Test fun protocolEncodingIsUnpaddedBase64OfTheToken() {
        val endpoint = SocketEndpoint("wss://gw/socket/websocket?vsn=2.0.0", Secret("abc.def"))
        assertEquals("phoenix, base64url.bearer.phx.YWJjLmRlZg", endpoint.protocolHeader)
        assertEquals("a token whose base64 would pad", "phoenix, base64url.bearer.phx.YQ", SocketEndpoint("x", Secret("a")).protocolHeader)
    }

    @Test fun anEndpointNeverPrintsItsToken() {
        val text = SocketEndpoint("wss://gw/socket", Secret("SECRET-TOKEN")).toString()
        assertFalse(text.contains("SECRET"))
    }
}
