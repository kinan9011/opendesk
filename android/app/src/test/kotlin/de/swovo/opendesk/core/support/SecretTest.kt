package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.net.ApiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SecretTest {
    @Test fun toStringIsRedacted() {
        val secret = Secret("super-secret-value")
        assertEquals("Secret(***)", secret.toString())
        assertFalse("interpolated: ${secret}".contains("super-secret"))
        assertEquals("super-secret-value", secret.reveal())
    }

    @Test fun authResultToStringRedactsTokens() {
        val result = ApiJson.decodeFromString(
            AuthResult.serializer(),
            """{"access_token":"AAA-token","refresh_token":"RRR-token","mfa_token":"MMM-token","link_token":"LLL-token","expires_in":900}""",
        )
        val text = result.toString()
        for (value in listOf("AAA-token", "RRR-token", "MMM-token", "LLL-token")) assertFalse("leaked $value in $text", text.contains(value))
        assertEquals("AAA-token", result.accessToken?.reveal())
    }

    @Test fun serializesAsAPlainString() {
        val text = ApiJson.encodeToString(AuthResult.serializer(), AuthResult(refreshToken = Secret("r")))
        assertEquals("""{"refresh_token":"r"}""", text)
    }

    @Test fun appInfoNeverPutsAnUnsafeVersionInAHeader() {
        assertEquals("android/1.4.0-rc.1", AppInfo("1.4.0-rc.1", "x").clientHeader)
        assertEquals("android/0.0.0", AppInfo("1.0\r\nOrigin: x", "x").clientHeader)
    }
}
