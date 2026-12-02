package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.images.ImageUpload
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiRequest
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.channels.HelpDomainRules
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The words for the picture and address answers, by code: the server's own text is never shown. */
object BrandPictureText {
    const val TOO_LARGE = "Pictures can be at most 5 MB."
    const val DIMENSIONS = "Pictures must be 16 to 4096 pixels on each side, 16 megapixels at most."
    const val UNSUPPORTED = "Use a PNG, JPEG, GIF or WebP picture."
    const val IMAGE_RATE = "Too many pictures this hour. Try again later."
    const val SET_RATE = "Too many address changes this hour. Try again later."
    const val CHECK_RATE = "Checked a moment ago. Try again in a minute."
    const val HOSTNAME = "That address can't be used. Use a subdomain on a public domain, such as help.example.com."
    const val TAKEN = "Another help center already uses this address."
    const val NO_DOMAIN = "This brand has no address any more. It was read again."
    val IMAGE_LINES = mapOf("too_large" to TOO_LARGE, "image_too_large" to DIMENSIONS, "unsupported_image" to UNSUPPORTED, "rate_limited" to IMAGE_RATE)
}

/** [busy] holds `brand:slot` (a picture) or `domain:brand` for what a request is running for; [problem] the line for a picture that was refused before it left the phone, by `brand:slot`. */
data class BrandPicturesState(val busy: Set<String> = emptySet(), val problem: Map<String, String> = emptyMap())

/**
 * A brand's three pictures (`internal/helpdesk/brands/api.go` upload 436, delete 468: `PUT`/`DELETE /v1/brands/{id}/images/{slot}`, both answering the whole brand). The picture is prepared by [ImageUpload] before it gets here
 * (bounded, whole, metadata dropped), is sent as one multipart `PUT` and the brand's record is replaced by the answer. The pictures' addresses in a brand are NEVER requested: the page says "Set" or "Not set".
 */
class BrandImagesStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val brands: SpecListStore) {
    private val mutable = MutableStateFlow(BrandPicturesState())
    val state: StateFlow<BrandPicturesState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    val slots = listOf("logo", "help_center_logo", "help_center_favicon")

    private fun setBusy(key: String, on: Boolean) { if (bound.live()) mutable.value = mutable.value.copy(busy = if (on) mutable.value.busy + key else mutable.value.busy - key) }
    private fun problem(key: String, line: String?) { if (bound.live()) mutable.value = mutable.value.copy(problem = if (line == null) mutable.value.problem - key else mutable.value.problem + (key to line)) }
    private fun known(brandId: String, slot: String) = Ids.ok(brandId) && slot in slots && brands.state.value.items.any { (it["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content == brandId }

    /** The picker gave something that cannot be uploaded: the reason is said under that picture and nothing is sent. */
    fun refused(brandId: String, slot: String, reason: ImageUpload.Reason) { if (known(brandId, slot)) problem("$brandId:$slot", ImageUpload.line(reason)) }

    /** Uploads [bytes] (already prepared: a PNG when [png], else a JPEG) as the brand's [slot]. Null when it worked. */
    suspend fun upload(brandId: String, slot: String, bytes: ByteArray, png: Boolean): String? {
        if (!brands.canWrite()) return RefusalText.Write
        if (!known(brandId, slot)) return SettingsText.GONE
        val key = "$brandId:$slot"
        // Another change is running: the picture is not dropped in silence, the admin is told under the slot he picked it for.
        if (sender.busy) { problem(key, SettingsText.BUSY); return SettingsText.BUSY }
        setBusy(key, true); problem(key, null)
        try {
            val result = sender.attempt { api.uploadAs("PUT", "v1/brands/${Ids.require(brandId)}/images/$slot", if (png) "image.png" else "image.jpg", bytes, JsonObject.serializer(), bound.scope) }
            return finish(brandId, key, result)
        } finally {
            setBusy(key, false)
        }
    }

    /** Removes the picture. The answer is the brand (not a 204). Null when it worked. */
    suspend fun remove(brandId: String, slot: String): String? {
        if (!brands.canWrite()) return RefusalText.Write
        if (!known(brandId, slot)) return SettingsText.GONE
        if (sender.busy) return SettingsText.BUSY
        val key = "$brandId:$slot"
        setBusy(key, true); problem(key, null)
        try {
            val result = sender.attempt { api.send(ApiRequest("DELETE", "v1/brands/${Ids.require(brandId)}/images/$slot", workspace = bound.scope), JsonObject.serializer()) }
            return finish(brandId, key, result)
        } finally {
            setBusy(key, false)
        }
    }

    private fun finish(brandId: String, key: String, result: Result<JsonObject?>): String? {
        val failure = result.exceptionOrNull() ?: run { result.getOrNull()?.let { brands.adoptRecord(it) }; return null }
        if (failure.statusOrZero == 404) { brands.forget(brandId); return SettingsText.GONE }
        if (failure.statusOrZero == 403) gate.refuseFrom(brands.write, failure)
        val line = if (failure.statusOrZero == 429) BrandPictureText.IMAGE_RATE else AgentText.line(failure, BrandPictureText.IMAGE_LINES)
        problem(key, line)
        return line
    }
}

/**
 * A brand's custom help center address (`internal/helpdesk/helpdomains/api.go`: set 37, check 74, remove 95). The state is only ever what the server answered: the record of the brand carries `help_center.domain`
 * and it is replaced by each answer. Setting and checking wait for the server's own live DNS check (up to 12 seconds there). The DNS records are shown as text and copied on request; they are never logged or saved.
 */
class HelpDomainStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val brands: SpecListStore) {
    private val mutable = MutableStateFlow(BrandPicturesState())
    val state: StateFlow<BrandPicturesState> = mutable.asStateFlow()
    private val sender = Sender(bound)

    private fun setBusy(key: String, on: Boolean) { if (bound.live()) mutable.value = mutable.value.copy(busy = if (on) mutable.value.busy + key else mutable.value.busy - key) }
    private fun known(brandId: String) = Ids.ok(brandId) && brands.state.value.items.any { (it["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content == brandId }

    /** Sets (or changes) the address. The typed text is cleaned to its ASCII host like the server does, and only its shape is checked here. Null when it worked. */
    suspend fun set(brandId: String, typed: String): String? {
        if (!brands.canWrite()) return RefusalText.Write
        if (!known(brandId)) return SettingsText.GONE
        HelpDomainRules.problem(typed)?.let { return it }
        val host = HelpDomainRules.clean(typed) ?: return BrandPictureText.HOSTNAME
        if (sender.busy) return SettingsText.BUSY
        val key = "domain:$brandId"
        setBusy(key, true)
        try {
            val result = sender.attempt { api.put<JsonObject>("v1/brands/${Ids.require(brandId)}/help-domain", buildJsonObject { put("hostname", host) }, bound.scope) }
            return finish(brandId, result, check = false)
        } finally {
            setBusy(key, false)
        }
    }

    /** Asks the server to check the DNS records now (6 a minute). Null when it answered; what it found is in the brand's record. */
    suspend fun check(brandId: String): String? {
        if (!brands.canWrite()) return RefusalText.Write
        if (!known(brandId)) return SettingsText.GONE
        if (sender.busy) return SettingsText.BUSY
        val key = "domain:$brandId"
        setBusy(key, true)
        try {
            val result = sender.attempt { api.post<JsonObject>("v1/brands/${Ids.require(brandId)}/help-domain/check", null, bound.scope) }
            return finish(brandId, result, check = true)
        } finally {
            setBusy(key, false)
        }
    }

    /** Removes the address (`204`, and nothing to remove is the same). The brand is read again so what is shown is what the server holds. Null when it worked. */
    suspend fun remove(brandId: String): String? {
        if (!brands.canWrite()) return RefusalText.Write
        if (!known(brandId)) return SettingsText.GONE
        if (sender.busy) return SettingsText.BUSY
        val key = "domain:$brandId"
        setBusy(key, true)
        try {
            val result = sender.attempt { api.delete("v1/brands/${Ids.require(brandId)}/help-domain", workspace = bound.scope) }
            val failure = result.exceptionOrNull()
            if (failure != null && failure.statusOrZero != 404) { if (failure.statusOrZero == 403) gate.refuseFrom(brands.write, failure); return failure.userMessage }
            brands.load()
            return null
        } finally {
            setBusy(key, false)
        }
    }

    private suspend fun finish(brandId: String, result: Result<JsonObject?>, check: Boolean): String? {
        val failure = result.exceptionOrNull() ?: run { result.getOrNull()?.let { brands.adoptRecord(it) }; return null }
        when (failure.statusOrZero) {
            404 -> { if (check) { brands.load(); return BrandPictureText.NO_DOMAIN }; brands.forget(brandId); return SettingsText.GONE }
            403 -> gate.refuseFrom(brands.write, failure)
            429 -> return if (check) BrandPictureText.CHECK_RATE else BrandPictureText.SET_RATE
        }
        return AgentText.line(failure, mapOf("hostname_invalid" to BrandPictureText.HOSTNAME, "domain_taken" to BrandPictureText.TAKEN))
    }
}
