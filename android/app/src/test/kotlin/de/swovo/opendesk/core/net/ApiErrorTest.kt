package de.swovo.opendesk.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class ApiErrorTest {
    private fun problem(status: Int, code: String? = null, detail: String? = null, title: String? = null) =
        ApiError.Problem(status, code, title, detail)

    @Test fun stableCodesGetPlainWords() {
        assertEquals("That code didn't work. Try a fresh one.", problem(400, "invalid_code").message)
        assertEquals("This device couldn't be verified. Try again, or sign in another way.", problem(400, "captcha_failed").message)
        assertEquals("An account with that email already exists.", problem(409, "email_taken").message)
        assertEquals("Choose a different password.", problem(422, "weak_password").message)
        assertEquals("Use a longer one.", problem(422, "password_breached", "Use a longer one.").message)
    }

    @Test fun fallsBackToDetailThenStatus() {
        assertEquals("Server words", problem(400, null, "Server words").message)
        assertEquals("Someone changed this at the same time. Refresh and try again.", problem(409).message)
        assertEquals("The server had a problem. Try again in a moment.", problem(503).message)
        assertEquals("Teapot", problem(418, title = "Teapot").message)
        assertEquals("Something went wrong.", problem(418).message)
    }

    @Test fun unauthenticatedMeansNoCodeOrTheUnauthenticatedCode() {
        assertTrue(problem(401).isUnauthenticated)
        assertTrue(problem(401, "unauthenticated").isUnauthenticated)
        assertFalse(problem(401, "invalid_credentials").isUnauthenticated)
        assertFalse(problem(403).isUnauthenticated)
    }

    @Test fun transportKinds() {
        assertEquals(ApiError.Kind.Timeout, ApiError.transport(SocketTimeoutException()).kind)
        assertEquals(ApiError.Kind.CannotReach, ApiError.transport(UnknownHostException("h")).kind)
        assertEquals(ApiError.Kind.CannotReach, ApiError.transport(ConnectException("c")).kind)
        assertEquals(ApiError.Kind.Certificate, ApiError.transport(SSLHandshakeException("s")).kind)
        assertEquals(ApiError.Kind.Connection, ApiError.transport(java.io.IOException("x")).kind)
    }

    @Test fun messageNeverContainsRequestData() {
        // A transport error wraps an exception whose text may name a host or a header; the message is ours.
        val error = ApiError.transport(java.io.IOException("Unable to resolve host \"api.example.com\" Authorization: Bearer abc.def"))
        assertFalse(error.message!!.contains("Bearer"))
        assertFalse(error.message!!.contains("example"))
        assertEquals("Something went wrong with the connection.", (java.io.IOException("x")).userMessage)
        assertEquals("Something went wrong.", RuntimeException("secret").userMessage)
    }
}
