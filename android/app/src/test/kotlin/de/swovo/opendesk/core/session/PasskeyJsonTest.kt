package de.swovo.opendesk.core.session

import de.swovo.opendesk.core.net.ApiJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PasskeyJsonTest {
    private fun parse(text: String?) = ApiJson.parseToJsonElement(text!!).jsonObject

    private val inner = buildJsonObject {
        put("challenge", "Y2hhbGxlbmdl"); put("rpId", "app.opendesk.sh"); put("userVerification", "required")
        put("allowCredentials", kotlinx.serialization.json.JsonArray(emptyList())); put("timeout", 300000)
    }

    @Test fun theServersOptionsGoToTheSystemUnwrappedAndUnchanged() {
        val wrapped = buildJsonObject { put("publicKey", inner) }
        assertEquals(inner, parse(PasskeyJson.requestOptions(wrapped, "other")))
        assertEquals("a bare options object works too", inner, parse(PasskeyJson.requestOptions(inner, "other")))
    }

    @Test fun theRpIdIsFilledOnlyWhenTheServerLeftItOut() {
        val without = JsonObject(inner - "rpId")
        assertEquals("app.opendesk.sh", parse(PasskeyJson.requestOptions(without, "app.opendesk.sh"))["rpId"]!!.jsonPrimitive.content)
        assertEquals("the server's own wins", "app.opendesk.sh", parse(PasskeyJson.requestOptions(inner, "evil.example"))["rpId"]!!.jsonPrimitive.content)
    }

    @Test fun optionsWithoutAUsableChallengeAreRefused() {
        assertNull(PasskeyJson.requestOptions(JsonObject(inner - "challenge"), "h"))
        assertNull(PasskeyJson.requestOptions(buildJsonObject { put("challenge", "") }, "h"))
        assertNull(PasskeyJson.requestOptions(buildJsonObject { put("challenge", "x".repeat(1025)) }, "h"))
        assertNull(PasskeyJson.requestOptions(buildJsonObject { put("challenge", 5) }, "h"))
        assertNull(PasskeyJson.requestOptions(kotlinx.serialization.json.JsonPrimitive("text"), "h"))
        assertNull(PasskeyJson.requestOptions(kotlinx.serialization.json.JsonNull, "h"))
    }

    @Test fun creationOptionsNeedAChallengeAnRpAndAUser() {
        val full = buildJsonObject {
            put("challenge", "abc"); put("rp", buildJsonObject { put("id", "app.opendesk.sh") }); put("user", buildJsonObject { put("id", "dQ") })
        }
        assertEquals(full, parse(PasskeyJson.creationOptions(buildJsonObject { put("publicKey", full) })))
        assertNotNull(PasskeyJson.creationOptions(full))
        assertNull(PasskeyJson.creationOptions(JsonObject(full - "rp")))
        assertNull(PasskeyJson.creationOptions(JsonObject(full - "user")))
        assertNull(PasskeyJson.creationOptions(JsonObject(full - "challenge")))
    }

    @Test fun theReasonsHavePlainMessages() {
        for (r in PasskeyResult.Reason.entries) assertTrue(r.message.isNotEmpty() && !r.message.contains('—'))
    }
}
