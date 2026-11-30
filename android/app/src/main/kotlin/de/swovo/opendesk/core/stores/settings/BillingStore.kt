package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Billing
import de.swovo.opendesk.core.model.Invoice
import de.swovo.opendesk.core.model.InvoiceList
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BillingState(
    val billing: Billing? = null,
    val invoices: List<Invoice> = emptyList(),
    val loaded: Boolean = false,
    /** The server does not use billing (`404 billing_disabled`). */
    val disabled: Boolean = false,
    val error: String? = null,
)

/**
 * Plan state, seats, limits, usage, the AI balance and the last invoices, read from the API and shown as it sent them: nothing is computed, no
 * feature is gated on the plan here, and nothing is changed: every payment action is the instance's own web page (`WebTarget`).
 */
class BillingStore(private val api: ApiClient, private val bound: Bound) : SettingsStore {
    private val mutable = MutableStateFlow(BillingState())
    val state: StateFlow<BillingState> = mutable.asStateFlow()
    @Volatile private var generation = 0

    suspend fun load() {
        val gen = ++generation
        try {
            val billing: Billing = api.get("v1/billing", emptyMap(), bound.scope)
            val invoices = if (billing.billingEnabled) runCatching { api.get<InvoiceList>("v1/billing/invoices", emptyMap(), bound.scope).data.filter { Ids.ok(it.id) } }.getOrDefault(emptyList()) else emptyList()
            if (gen == generation && bound.live()) mutable.value = BillingState(billing, invoices, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen != generation) return
            mutable.value = if (error is ApiError.Problem && error.status == 404 && error.code == "billing_disabled") BillingState(loaded = true, disabled = true) else mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    override fun stop() { generation++ }
}
