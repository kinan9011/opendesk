package de.swovo.opendesk.core.ai

import de.swovo.opendesk.core.net.ApiError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.IOException

class AiErrorsTest {
    private fun p(status: Int, code: String?, detail: String? = "SECRET prompt text") = ApiError.Problem(status, code, "t", detail)

    @Test fun everyDocumentedCodeHasANotice() {
        assertEquals(AiNotice.Unavailable, AiNotice.of(p(404, "ai_disabled")))
        assertEquals(AiNotice.TurnedOff, AiNotice.of(p(403, "ai_off")))
        assertEquals(AiNotice.AssistantOff, AiNotice.of(p(403, "assistant_off")))
        assertEquals(AiNotice.UsageLimit, AiNotice.of(p(402, "ai_balance_empty")))
        assertEquals(AiNotice.Busy, AiNotice.of(p(503, "ai_busy")))
        assertEquals(AiNotice.Failed, AiNotice.of(p(502, "ai_unavailable")))
        assertEquals(AiNotice.Failed, AiNotice.of(p(502, "ai_bad_output")))
        assertEquals(AiNotice.Failed, AiNotice.of(p(502, "ai_key_rejected")))
        assertEquals(AiNotice.Refused, AiNotice.of(p(422, "ai_refused")))
        assertEquals(AiNotice.RateLimited, AiNotice.of(p(429, "rate_limited")))
        assertEquals(AiNotice.RunInProgress, AiNotice.of(p(409, "assistant_busy")))
        assertEquals(AiNotice.NotPending, AiNotice.of(p(409, "approval_not_pending")))
        assertEquals(AiNotice.InvalidApproval, AiNotice.of(p(403, "approval_invalid")))
        assertEquals(AiNotice.Unsupported, AiNotice.of(p(501, "ai_unsupported")))
    }

    @Test fun fixedMessagesOnly() {
        for (n in AiNotice.entries) assertFalse(n.message.contains("SECRET") || n.message.contains("—"))
        assertFalse(AiNotice.of(p(500, "x")).message.contains("SECRET"))
        assertEquals(AiNotice.Offline, AiNotice.of(ApiError.transport(IOException("x"))))
        assertEquals(AiNotice.UsageLimit, AiNotice.ofStatus(402, null))
    }
}
