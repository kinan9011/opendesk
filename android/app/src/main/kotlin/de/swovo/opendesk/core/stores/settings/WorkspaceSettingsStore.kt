package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.Workspace
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** [uploadProblem] is the line for a logo that was refused or could not be used. */
data class WorkspaceSettingsState(val workspace: Workspace? = null, val loaded: Boolean = false, val error: String? = null, val uploadProblem: String? = null)

/**
 * The open workspace's general settings, and the two owner-level operations (hand it to someone else, delete it). Changes go through the form's
 * diff; the owner operations are offered to the owner only, need the API's own sign-in check ([StepUp]), carry one key per action, and change
 * nothing here until the server accepted them.
 */
class WorkspaceSettingsStore(
    private val api: ApiClient,
    private val bound: Bound,
    private val gate: Gate,
    private val stepUp: StepUp,
    private val scope: CoroutineScope,
    private val refreshSession: suspend () -> Unit,
    private val afterDelete: suspend () -> Unit = refreshSession,
) : SettingsStore {
    private val mutable = MutableStateFlow(WorkspaceSettingsState())
    val state: StateFlow<WorkspaceSettingsState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val transferKey = AttemptKey()
    val write = Capability.write(SettingsPage.General)
    @Volatile private var generation = 0

    suspend fun load() {
        val gen = ++generation
        try {
            val ws: Workspace = api.get("v1/workspace", emptyMap(), bound.scope)
            if (gen == generation && bound.live()) mutable.value = WorkspaceSettingsState(ws, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    override fun handle(update: RealtimeUpdate) {
        when (update) {
            RealtimeUpdate.Resync -> scope.launch { load() }
            is RealtimeUpdate.Event -> if (update.envelope.type == "workspace.updated") scope.launch { load() }
        }
    }

    /** Saves what changed in [form]; nothing is sent when nothing did. The form is validated first with the server's rules. */
    suspend fun save(form: WorkspaceForm): String? {
        if (!gate.offers(write)) return RefusalText.Write
        val ws = mutable.value.workspace ?: return SettingsText.GONE
        form.problem(ws.mailAvailable == true)?.let { return it }
        val body = form.diff(ws)
        if (body.isEmpty()) return null
        val result = sender.attempt { api.patch<Workspace>("v1/workspace", body, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(write, failure); return failure.userMessage }
        result.getOrNull()?.let { saved -> if (bound.live()) mutable.value = mutable.value.copy(workspace = saved, error = null) }
        runCatching { refreshSession() }
        return null
    }

    /** `PUT /v1/workspace/images/logo`: the prepared JPEG. */
    suspend fun uploadLogo(jpeg: ByteArray): String? {
        if (!gate.offers(write)) return RefusalText.Write
        if (bound.live()) mutable.value = mutable.value.copy(uploadProblem = null)
        val result = sender.attempt { api.uploadAs("PUT", "v1/workspace/images/logo", "logo.jpg", jpeg, Workspace.serializer(), bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            gate.refuseFrom(write, failure)
            val line = uploadLine(failure)
            if (bound.live()) mutable.value = mutable.value.copy(uploadProblem = line)
            return line
        }
        result.getOrNull()?.let { saved -> if (bound.live()) mutable.value = mutable.value.copy(workspace = saved) }
        runCatching { refreshSession() }
        return null
    }

    /** The picker gave something that is not a usable image. */
    fun reportLogoRefused() { if (bound.live()) mutable.value = mutable.value.copy(uploadProblem = "That image can't be used. Pick a PNG, JPEG, GIF or WebP image.") }

    /** Hands the workspace to [userId] (a member): the owner only, with the sign-in check, one key for the action. */
    suspend fun transfer(userId: String): String? {
        if (!gate.offers(Capability.TransferOwnership)) return RefusalText.Write
        if (!Ids.ok(userId)) return "Pick a member."
        val result = sender.attempt { stepUp.await(bound.workspaceCheck, transferKey) { api.post<EmptyBody>("v1/workspace/transfer", jsonBody("user_id" to userId), bound.scope, idempotencyKey = transferKey.forBody(userId)) } }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(Capability.TransferOwnership, failure); return failure.userMessage }
        transferKey.reset()
        runCatching { refreshSession() }
        scope.launch { load() }
        return null
    }

    /** Deletes the workspace and everything in it: the owner only, the typed name sent as `confirm_name`, the sign-in check first. Nothing changes here until the server says yes. */
    suspend fun deleteWorkspace(typedName: String): String? {
        if (!gate.offers(Capability.DeleteWorkspace)) return RefusalText.Write
        val name = mutable.value.workspace?.name ?: return SettingsText.GONE
        if (typedName.trim() != name) return "Type the workspace's name exactly to confirm."
        val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.delete("v1/workspace", jsonBody("confirm_name" to typedName.trim()), bound.scope) } }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) { gate.refuseFrom(Capability.DeleteWorkspace, failure); return failure.userMessage }
        runCatching { afterDelete() }
        return null
    }

    override fun stop() { generation++ }
}
