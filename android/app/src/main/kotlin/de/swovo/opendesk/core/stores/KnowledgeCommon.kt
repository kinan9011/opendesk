package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.session.DeviceAccount
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The account and workspace a piece of knowledge work was started under. A save, a debounce or a late answer asks [live] before it writes or
 * applies anything, so nothing typed in one account or workspace can be sent, stored or shown under another; every request carries the
 * workspace id of this binding, never "whatever is open now".
 */
class Bound(
    val owner: DeviceAccount,
    val workspaceId: String,
    private val account: () -> DeviceAccount?,
    private val workspace: () -> String?,
) {
    fun live(): Boolean = account()?.id == owner.id && workspace() == workspaceId

    /** Only the account is checked: sealing what was typed under its owner is right even after the workspace changed (it is the person's own text, keyed by the record). */
    fun accountLive(): Boolean = account()?.id == owner.id
    val scope: WorkspaceScope get() = WorkspaceScope.Id(workspaceId)
}

/** The record is gone for this person: a `404`, or a `403` on a read (the server hides what the person may not see). */
val Throwable.isGoneOnRead: Boolean get() = (this as? ApiError)?.statusOrZero.let { it == 404 || it == 403 }

/** A write answered `404`: the record is gone. (A `403` on a write is a rule, shown as text.) */
val Throwable.isGoneOnWrite: Boolean get() = (this as? ApiError)?.statusOrZero == 404

internal fun JsonElement?.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.str(key: String): String? = this[key].stringOrNull()

/** The workspace id an event names; an empty one is "no workspace" and passes (it is not one of another workspace). */
internal fun eventForOtherWorkspace(eventWorkspaceId: String, open: String?): Boolean = eventWorkspaceId.isNotEmpty() && eventWorkspaceId != open

internal fun ApiClient.workspaceOf(bound: Bound): WorkspaceScope = bound.scope

/** One idempotency key per user action: the same key for a retry of the same body, a new one as soon as the body changes (and after a success). */
class AttemptKey(private val make: () -> String = { java.util.UUID.randomUUID().toString() }) {
    private var body: Any? = null
    private var key: String? = null

    @Synchronized fun forBody(current: Any): String {
        if (key == null || body != current) { key = make(); body = current }
        return key!!
    }

    @Synchronized fun reset() { key = null; body = null }
}

/** One idempotency key per thread reply: the same for a retry of the same text, new after a success or when the text changes. */
class ReplyKeys(private val make: () -> String = { java.util.UUID.randomUUID().toString() }) {
    private val keys = HashMap<String, AttemptKey>()
    @Synchronized fun key(threadId: String, text: String): String = keys.getOrPut(threadId) { AttemptKey(make) }.forBody(text)
    @Synchronized fun done(threadId: String) { keys[threadId]?.reset() }
}
