package de.swovo.opendesk.core.push

import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.session.SessionStore
import de.swovo.opendesk.core.support.AppLog
import de.swovo.opendesk.core.support.HtmlText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

/**
 * Runs a notification's action for the account the push belongs to, open or not (the account named in the intent, checked against
 * the push's server and workspace): Reply sends the typed text as escaped HTML with an idempotency key, Assign to me sets the
 * assignee to that account's own user, Mark read posts the notification id. An action for an account that is signed out, for
 * another server or for a workspace the account is not in does nothing.
 */
class PushActionHandler(private val session: SessionStore, private val waitMs: Long = 8_000) {
    enum class Result { Done, Ignored, Failed }

    suspend fun run(request: PushActionRequest): Result {
        // A push can wake the app cold: the accounts are known once the launch has finished.
        withTimeoutOrNull(waitMs) { session.state.first { it.phase != Phase.Launching } } ?: return Result.Ignored
        val state = session.state.value
        val account = state.accounts.firstOrNull { it.id == request.accountId } ?: return Result.Ignored
        if (!PushPayload.fromServer(request.server, account.instance)) return Result.Ignored
        if (request.workspaceId != null && !account.belongsTo(request.workspaceId)) return Result.Ignored
        val scope = request.workspaceId?.let { WorkspaceScope.Id(it) } ?: WorkspaceScope.Current
        val client = session.client(account)
        return try {
            when (request.action) {
                PushActions.ACTION_REPLY -> {
                    val ticket = request.ticketId ?: return Result.Ignored
                    val text = request.text?.trim().orEmpty()
                    if (text.isEmpty() || text.length > MAX_REPLY) return Result.Ignored
                    client.post<Message>("v1/tickets/$ticket/messages", jsonBody("kind" to "reply", "body_html" to HtmlText.fromPlain(text)), scope, idempotencyKey = "push-reply-" + (request.notificationId ?: UUID.randomUUID()))
                }
                PushActions.ACTION_ASSIGN -> {
                    val ticket = request.ticketId ?: return Result.Ignored
                    client.patch<Ticket>("v1/tickets/$ticket", jsonBody("assignee_id" to account.userId), scope)
                }
                PushActions.ACTION_READ -> if (request.notificationId == null) return Result.Ignored
                else -> return Result.Ignored
            }
            // The action itself went through; a notification that could not be marked read is not a failed action (unless marking it read was the action).
            request.notificationId?.let {
                try {
                    client.post<EmptyBody>("v1/notifications/read", jsonBody("ids" to JsonArray(listOf(JsonPrimitive(it)))), scope)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (request.action == PushActions.ACTION_READ) throw error
                }
            }
            Result.Done
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AppLog.warn(AppLog.Event.ActionFailed)
            Result.Failed
        }
    }

    private companion object { const val MAX_REPLY = 10_000 }
}
