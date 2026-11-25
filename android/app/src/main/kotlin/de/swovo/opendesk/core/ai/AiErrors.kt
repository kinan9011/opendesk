package de.swovo.opendesk.core.ai

import de.swovo.opendesk.core.net.ApiError

/** What a person is told about an AI call that did not work. Fixed text keyed by the problem's code: nothing the server or the model wrote is shown. */
enum class AiNotice(val message: String) {
    /** The instance has no AI provider (`404 ai_disabled`): the controls are hidden, this is only for a stale screen. */
    Unavailable("AI isn't set up on this server."),
    TurnedOff("AI is turned off for this workspace. An admin can turn it on in settings."),
    AssistantOff("Ollie is turned off for this workspace. An admin can turn it on in settings."),
    UsageLimit("The AI usage limit has been reached. Try again after it resets, or ask an admin."),
    Busy("Ollie is busy right now. Try again in a moment."),
    Failed("Ollie couldn't answer. Try again."),
    Refused("Ollie can't help with that."),
    RateLimited("You're asking too fast. Wait a moment and try again."),
    Unsupported("This AI provider can't run Ollie."),
    RunInProgress("Ollie is still working on the last message."),
    NotPending("That change was already decided."),
    InvalidApproval("That approval is no longer valid."),
    Offline("Couldn't reach the server. Check your connection and try again."),
    ;

    companion object {
        fun of(error: Throwable): AiNotice = when (error) {
            is ApiError.Problem -> when {
                error.status == 404 && error.code == "ai_disabled" -> Unavailable
                error.status == 403 && error.code == "ai_off" -> TurnedOff
                error.status == 403 && error.code == "assistant_off" -> AssistantOff
                error.status == 402 -> UsageLimit
                error.status == 429 -> RateLimited
                error.status == 409 && error.code == "assistant_busy" -> RunInProgress
                error.status == 409 && error.code == "approval_not_pending" -> NotPending
                error.status == 403 && error.code == "approval_invalid" -> InvalidApproval
                error.status == 501 -> Unsupported
                error.status == 422 && error.code == "ai_refused" -> Refused
                error.status == 503 -> Busy
                else -> Failed
            }
            is ApiError.Transport -> Offline
            else -> Failed
        }

        /** The same by a status and code as an `error` event of a stream carries them. */
        fun ofStatus(status: Int, code: String?): AiNotice = of(ApiError.Problem(status = status, code = code, title = null, detail = null))
    }
}
