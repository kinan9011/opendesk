package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/** The brands the mailbox form can move an address to: `(id, name)`; an error is shown as an error, never as "no brands". */
data class BrandChoices(val items: List<Pair<String, String>> = emptyList(), val loaded: Boolean = false, val error: String? = null)

/** What a test of a mailbox said, for the row it was run for (an answer for another row or an earlier run never shows under this one: lesson 39). */
data class MailboxCheckState(val id: String? = null, val generation: Int = 0, val lines: List<String> = emptyList(), val problem: String? = null)

data class MailboxUsage(val tickets: Int, val open: Int)

/**
 * The workspace's mailboxes (the form engine over `/v1/mailboxes`, read page by page): the sender name and format, team, brand, on and off, the servers of an
 * IMAP or SMTP mailbox and their passwords (write-only, sent with `verify` through the sign-in check), a connection test, and the count a delete is confirmed with.
 * Adding a mailbox and connecting Google or Microsoft are the instance's own web page; the provider's sign-in address is never requested here.
 */
class MailboxesStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, stepUp: StepUp, scope: CoroutineScope) : SettingsStore {
    val list = SpecListStore(api, bound, gate, scope, ChannelSpecs.mailboxes, stepUp, onSaved = { id -> clearCheck(id) })
    /** A new mailbox from the app (forwarding or IMAP in, SMTP or opendesk out): what is offered is the server's answer, the passwords are write-only. */
    val create = MailboxCreateStore(api, bound, gate, stepUp, list)
    private val mutableBrands = MutableStateFlow(BrandChoices())
    val brands: StateFlow<BrandChoices> = mutableBrands.asStateFlow()
    private val mutableCheck = MutableStateFlow(MailboxCheckState())
    val check: StateFlow<MailboxCheckState> = mutableCheck.asStateFlow()
    private val sender = Sender(bound)
    @Volatile private var run = 0
    @Volatile private var brandGeneration = 0

    suspend fun load() { list.load(); loadBrands() }

    private suspend fun loadBrands() {
        val gen = ++brandGeneration
        try {
            val page: Page<JsonObject> = api.get("v1/brands", emptyMap(), bound.scope)
            val items = page.data.mapNotNull { b ->
                val id = (b["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(Ids::ok) ?: return@mapNotNull null
                id to PlainText.clean((b["name"] as? JsonPrimitive)?.content, 60)
            }
            if (gen == brandGeneration && bound.live()) mutableBrands.value = BrandChoices(items, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == brandGeneration) mutableBrands.value = mutableBrands.value.copy(loaded = true, error = error.userMessage)
        }
    }

    private fun clearCheck(id: String) { if (mutableCheck.value.id == id) mutableCheck.value = MailboxCheckState() }

    override fun handle(update: RealtimeUpdate) = list.handle(update)
    override fun stop() { list.stop(); create.stop(); run++; brandGeneration++ }

    /** Tests the connection of one mailbox. The lines are fixed text for each leg and the server's own named cause; the server's free text of a leg is never shown. */
    suspend fun check(id: String): String? {
        if (!list.canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        val mine = ++run
        val result = sender.attempt { api.post<JsonObject>("v1/mailboxes/${Ids.require(id)}/test", null, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { list.forget(id); return SettingsText.GONE }
            gate.refuseFrom(list.write, failure)
            return failure.userMessage
        }
        val answer = result.getOrNull() ?: return null
        if (mine == run && bound.live()) mutableCheck.value = MailboxCheckState(id, mine, lines(answer))
        return null
    }

    private fun leg(answer: JsonObject, key: String) = ((answer[key] as? JsonObject)?.get("ok") as? JsonPrimitive)?.booleanOrNull == true

    private fun lines(answer: JsonObject): List<String> = buildList {
        add(if (leg(answer, "inbound")) "Receiving works." else "Receiving did not work.")
        add(if (leg(answer, "outbound")) "Sending works." else "Sending did not work.")
        (answer["cause"] as? JsonObject)?.let { cause ->
            (cause["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { add(PlainText.clean(it, 120)) }
            (cause["fix"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { add(PlainText.clean(it, 200)) }
        }
    }

    /** How many tickets reply from this address, for the line a delete is confirmed with. Null when it could not be counted (that is not "none"). */
    suspend fun usage(id: String): MailboxUsage? {
        if (!Ids.ok(id)) return null
        val result = sender.attempt { api.get<JsonObject>("v1/mailboxes/${Ids.require(id)}/usage", emptyMap(), bound.scope) }
        val answer = result.getOrNull() ?: return null
        val tickets = (answer["tickets"] as? JsonPrimitive)?.intOrNull ?: return null
        val open = (answer["open"] as? JsonPrimitive)?.intOrNull ?: return null
        return MailboxUsage(tickets, open)
    }
}
