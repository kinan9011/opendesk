package de.swovo.opendesk.core.push

import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.session.SessionStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

object PushDelivery {
    /**
     * The account a push is for. A push can wake the app cold, before the launch has read the accounts: this waits for the launch
     * to finish, at most [waitMs], and answers null when there is still no account (the notification then comes without actions).
     */
    suspend fun resolveAccount(session: SessionStore, payload: PushPayload, waitMs: Long = 4_000): DeviceAccount? {
        withTimeoutOrNull(waitMs) { session.state.first { it.phase != Phase.Launching } }
        val state = session.state.value
        if (state.phase == Phase.Launching) return null
        return PushPayload.accountFor(payload, state.accounts, state.activeAccountId)
    }
}
