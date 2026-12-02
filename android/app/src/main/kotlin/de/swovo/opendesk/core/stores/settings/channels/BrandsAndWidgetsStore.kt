package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Invalid
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.orThrow
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.stores.settings.workspaceCheck
import de.swovo.opendesk.core.stores.settings.workspaceOwner
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The workspace's brands and their chat widgets. Brands and widget settings are the form engine; a widget is made from its name, brand and team only (the server fills every
 * setting, so what is stored is its default) and its identity secret is handled apart: it is never in a list or a record, only on the secure overlay, and only for the account and
 * workspace the request was made for. Rotating it is an owner-level operation: the API asks for a second factor and a recent sign-in ([StepUp]), and the old secret stops working at once.
 * The install snippet is the server's text (`install.snippet`), never built here.
 */
class BrandsAndWidgetsStore(
    private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val stepUp: StepUp, private val secrets: SecretPresenter, scope: CoroutineScope,
) : SettingsStore {
    val brands = SpecListStore(api, bound, gate, scope, ChannelSpecs.brands)
    val widgets = SpecListStore(api, bound, gate, scope, ChannelSpecs.widgets)
    /** A brand's three pictures and its custom help center address: each answer replaces that brand's record in [brands]. */
    val images = BrandImagesStore(api, bound, gate, brands)
    val domain = HelpDomainStore(api, bound, gate, brands)
    private val sender = Sender(bound)
    private val createKey = AttemptKey()
    private val rotateKey = AttemptKey()

    suspend fun load() { brands.load(); widgets.load() }
    override fun handle(update: RealtimeUpdate) { brands.handle(update); widgets.handle(update) }
    override fun stop() { brands.stop(); widgets.stop() }

    /** Makes a brand the default one; the lists are read again, so what is shown is what the server holds. */
    suspend fun makeDefault(id: String): String? {
        if (!brands.canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        val result = sender.attempt { api.post<JsonObject>("v1/brands/${Ids.require(id)}/default", null, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { brands.forget(id); return SettingsText.GONE }
            gate.refuseFrom(brands.write, failure)
            return failure.userMessage
        }
        brands.load()
        return null
    }

    /** Deletes a brand (the server refuses the default one and one that has mailboxes). Its widgets go with it: the widget list is read again, so none of them is still shown. */
    suspend fun deleteBrand(id: String): String? {
        val line = brands.delete(id)
        if (line == null) widgets.load()
        return line
    }

    /** What the server would refuse in a widget's name: 1 to 60 characters of plain text. */
    private fun nameProblem(name: String): String? {
        val clean = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        val n = clean.codePointCount(0, clean.length)
        return if (n < 1 || n > 60 || clean.any { it == '<' || it == '>' || it.isISOControl() } || clean.codePoints().anyMatch { Character.getType(it) == Character.FORMAT.toInt() }) "Give the widget a name of up to 60 characters, without markup or hidden characters." else null
    }

    /**
     * Makes a widget. The answer may carry the identity secret (only when this person passes the owner-level check): it goes to the secure overlay and is cut out of the record that
     * is kept; without it, the row says to rotate the secret to see one. Null when it worked.
     */
    suspend fun createWidget(name: String, brandId: String, teamId: String?): String? {
        if (!widgets.canWrite()) return RefusalText.Write
        nameProblem(name)?.let { return it }
        if (!Ids.ok(brandId)) return "Choose a brand."
        if (teamId != null && !Ids.ok(teamId)) return "Choose a team."
        val body = buildJsonObject {
            put("brand_id", brandId); put("name", name.trim().split(Regex("\\s+")).joinToString(" "))
            if (teamId != null) put("team_id", teamId)
        }
        val result = sender.attempt { api.post<JsonObject>("v1/widgets", body, bound.scope, idempotencyKey = createKey.forBody(body.toString())) }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(widgets.write, failure); return failure.userMessage }
        createKey.reset()
        val answer = result.getOrNull() ?: return null
        val secret = (answer["secret"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        widgets.addRecord(JsonObject(answer - "secret" - "secret_available"))
        if (secret.isNullOrEmpty()) return null
        // Re-checked here, after the wait: a secret for someone who left is dropped, never shown to whoever is open now.
        val offered = secrets.offer("Chat widget secret", SecretPresenter.Kind.WidgetSecret, listOf(SecretPresenter.Item("Secret", Secret(secret))), owner = bound.workspaceOwner())
        return runCatching { offered.orThrow("Close the secret on screen first, then rotate the secret of the widget to see one.", SettingsText.WIDGET_LOST) }.exceptionOrNull()?.userMessage
    }

    /** Rotates a widget's identity secret through the sign-in check; the new one is shown once on the overlay. Null when it worked. */
    suspend fun rotateSecret(id: String): String? {
        if (!widgets.canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        // The one-time secret needs the overlay free: asked before anything is sent, so a secret is never replaced whose new value could not be shown.
        if (secrets.shown.value != null) return "Close the secret on screen first, then rotate it again."
        val result = sender.attempt {
            val answer: JsonObject = stepUp.await(bound.workspaceCheck, rotateKey) { api.post("v1/widgets/${Ids.require(id)}/secret/rotate", null, bound.scope, idempotencyKey = rotateKey.forBody(id)) }
            val secret = (answer["secret"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() } ?: throw Invalid(SettingsText.WIDGET_LOST)
            secrets.offer("Chat widget secret", SecretPresenter.Kind.WidgetSecret, listOf(SecretPresenter.Item("Secret", Secret(secret))), owner = bound.workspaceOwner())
                .orThrow("Close the secret on screen first, then rotate it again.", SettingsText.WIDGET_LOST)
        }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { widgets.forget(id); return SettingsText.GONE }
            gate.refuseFrom(widgets.write, failure)
            return failure.userMessage
        }
        return null
    }
}
