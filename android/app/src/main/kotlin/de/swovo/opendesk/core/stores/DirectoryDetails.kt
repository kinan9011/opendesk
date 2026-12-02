package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.Company
import de.swovo.opendesk.core.model.Contact
import de.swovo.opendesk.core.model.CustomFieldDef
import de.swovo.opendesk.core.model.DirectoryEntity
import de.swovo.opendesk.core.model.DirectoryPatch
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.Tag
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The contacts and companies routes, shared by the list and detail stores. Ids are checked before they reach a path. */
object DirectoryRequests {
    suspend inline fun <reified T> create(entity: DirectoryEntity, patch: DirectoryPatch, api: ApiClient, key: String?): T =
        api.post(entity.path, patch.json(), idempotencyKey = key)

    suspend inline fun <reified T> update(entity: DirectoryEntity, id: String, patch: DirectoryPatch, api: ApiClient): T =
        api.patch("${entity.path}/${Ids.require(id)}", patch.json())

    suspend fun delete(entity: DirectoryEntity, id: String, api: ApiClient) { api.delete("${entity.path}/${Ids.require(id)}") }
}

private fun Exception.isNotFound() = this is ApiError.Problem && status == 404

data class ContactDetailState(
    val contact: Contact? = null,
    val fields: List<CustomFieldDef> = emptyList(),
    val tickets: List<Ticket> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    /** The contact is a `404`: deleted, merged away or never there. Nothing of it is kept. */
    val gone: Boolean = false,
    val busy: Boolean = false,
    /** A person-facing line about the last change that failed (fixed text from the status, never the contact's data). */
    val notice: String? = null,
)

/** One contact: the record, the workspace's contact fields, its latest tickets, and every change to it (iOS `ContactDetailStore`). */
class ContactDetailStore(id: String, private val api: ApiClient, private val scope: CoroutineScope, private val onGone: (String) -> Unit = {}, private val onChanged: (Contact) -> Unit = {}, private val workspaceId: String? = null) {
    val id: String = Ids.require(id)
    private val mutable = MutableStateFlow(ContactDetailState())
    val state: StateFlow<ContactDetailState> = mutable.asStateFlow()

    private fun markGone() {
        mutable.value = ContactDetailState(loading = false, gone = true)
        onGone(id)
    }

    suspend fun load() {
        try {
            coroutineScope {
                val contact = async { api.get<Contact>("v1/contacts/$id") }
                val fields = async { runCatching { api.get<Page<CustomFieldDef>>("v1/custom-fields", mapOf("entity" to "contact", "archived" to "false")).data }.getOrDefault(emptyList()) }
                val c = contact.await()
                mutable.update { it.copy(contact = c, fields = fields.await(), loading = false, error = null, gone = false) }
            }
            loadTickets()
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (e.isNotFound()) markGone() else mutable.update { it.copy(error = e.userMessage, loading = false) }
        }
    }

    suspend fun loadTickets() {
        runCatching { api.get<Page<Ticket>>("v1/contacts/$id/tickets", mapOf("limit" to "25")).data }.getOrNull()?.let { t -> mutable.update { it.copy(tickets = t) } }
    }

    /** A realtime copy of this contact (`contact.updated`). A deleted one makes it gone. */
    fun handle(update: RealtimeUpdate) {
        val e = (update as? RealtimeUpdate.Event)?.envelope ?: return
        when (e.type) {
            "contact.deleted" -> if (e.string("contact_id") == id) markGone()
            "contact.updated", "contact.merged" -> scope.launch { runCatching { api.get<Contact>("v1/contacts/$id") }.onSuccess { c -> mutable.update { it.copy(contact = c) } }.onFailure { if (it is Exception && it.isNotFound()) markGone() } }
        }
    }

    private suspend fun change(photo: Boolean = false, block: suspend () -> Contact?): Boolean {
        mutable.update { it.copy(busy = true, notice = null) }
        return try {
            val next = block()
            mutable.update { it.copy(contact = next ?: it.contact, busy = false) }
            next?.let(onChanged)
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (e.isNotFound()) markGone() else mutable.update { it.copy(busy = false, notice = if (photo && e is ApiError.Problem && e.status in setOf(413, 422, 429)) de.swovo.opendesk.core.stores.settings.uploadLine(e) else noticeFor(e)) }
            false
        }
    }

    suspend fun update(patch: DirectoryPatch): Boolean = change { DirectoryRequests.update<Contact>(DirectoryEntity.Contact, id, patch, api) }
    suspend fun setBlocked(blocked: Boolean): Boolean = update(DirectoryPatch().flag("blocked", blocked))

    /**
     * The workspace this store was made for: a photo is sent to it even if another has been opened since. A store that was made for none (the hub was reset) sends
     * nothing: it never falls back to whatever is open now.
     */
    private val photoScope get() = workspaceId?.let { de.swovo.opendesk.core.net.WorkspaceScope.Id(it) }

    private fun photoEnded(): Boolean { mutable.update { it.copy(notice = PHOTO_ENDED) }; return false }

    /** `PUT /v1/contacts/{id}/avatar`: the prepared JPEG. The server answers the record, which is what is held from then on. */
    suspend fun uploadAvatar(jpeg: ByteArray): Boolean {
        val where = photoScope ?: return photoEnded()
        return change(photo = true) { api.uploadAs("PUT", "v1/contacts/$id/avatar", "photo.jpg", jpeg, Contact.serializer(), where) }
    }

    suspend fun removeAvatar(): Boolean {
        val where = photoScope ?: return photoEnded()
        return change(photo = true) { api.send(de.swovo.opendesk.core.net.ApiRequest("DELETE", "v1/contacts/$id/avatar", workspace = where), Contact.serializer()) }
    }

    /** The picked file was not an image the app could use: said in fixed words, nothing was sent. */
    fun photoRefused() { mutable.update { it.copy(notice = PHOTO_REFUSED) } }
    suspend fun addEmail(email: String): Boolean = change { api.post<Contact>("v1/contacts/$id/emails", jsonBody("email" to email.trim())) }
    /** An address that reaches a path is a plain address: nothing that could add a segment or a query (the client encodes the one segment itself). */
    private fun pathAddress(email: String): String { require(ADDRESS.matches(email.trim())) { "not a plain address" }; return email.trim() }
    suspend fun removeEmail(email: String): Boolean { val e = pathAddress(email); return change { api.send(de.swovo.opendesk.core.net.ApiRequest("DELETE", "v1/contacts/$id/emails/$e"), Contact.serializer()) } }
    suspend fun makePrimary(email: String): Boolean { val e = pathAddress(email); return change { api.post<Contact>("v1/contacts/$id/emails/$e/make-primary") } }

    /** Merges this contact into [target] (admins; the server decides). On success this one is gone. */
    suspend fun mergeInto(target: String): Boolean {
        Ids.require(target)
        mutable.update { it.copy(busy = true, notice = null) }
        return try {
            api.post<Contact>("v1/contacts/$id/merge", jsonBody("into" to target))
            markGone(); true
        } catch (c: CancellationException) { throw c } catch (e: Exception) { mutable.update { it.copy(busy = false, notice = noticeFor(e)) }; false }
    }

    suspend fun delete(): Boolean {
        mutable.update { it.copy(busy = true, notice = null) }
        return try { DirectoryRequests.delete(DirectoryEntity.Contact, id, api); markGone(); true } catch (c: CancellationException) { throw c } catch (e: Exception) {
            if (e.isNotFound()) markGone() else mutable.update { it.copy(busy = false, notice = noticeFor(e)) }
            false
        }
    }

    private companion object { const val PHOTO_REFUSED = "That image can't be used. Pick a PNG, JPEG, GIF or WebP image."; const val PHOTO_ENDED = "That workspace isn't open any more. Nothing was changed."; val ADDRESS = Regex("""^[A-Za-z0-9._+\-]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9.\-]{0,251}[A-Za-z0-9])?\.[A-Za-z]{2,63}$""") }

    private fun noticeFor(e: Exception): String = when ((e as? ApiError.Problem)?.status) {
        403 -> "You can't change this."
        409 -> "That address belongs to another contact."
        422 -> "Check the fields and try again."
        else -> "Couldn't save. Try again."
    }
}

data class CompanyDetailState(
    val company: Company? = null,
    val fields: List<CustomFieldDef> = emptyList(),
    val people: List<Contact> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val gone: Boolean = false,
    val busy: Boolean = false,
    val notice: String? = null,
)

/** One company: the record, its fields and its people (iOS `CompanyDetailStore`). */
class CompanyDetailStore(id: String, private val api: ApiClient, private val scope: CoroutineScope, private val onGone: (String) -> Unit = {}, private val onChanged: (Company) -> Unit = {}, private val workspaceId: String? = null) {
    val id: String = Ids.require(id)
    private val mutable = MutableStateFlow(CompanyDetailState())
    val state: StateFlow<CompanyDetailState> = mutable.asStateFlow()

    private fun markGone() { mutable.value = CompanyDetailState(loading = false, gone = true); onGone(id) }

    suspend fun load() {
        try {
            coroutineScope {
                val company = async { api.get<Company>("v1/companies/$id") }
                val fields = async { runCatching { api.get<Page<CustomFieldDef>>("v1/custom-fields", mapOf("entity" to "company", "archived" to "false")).data }.getOrDefault(emptyList()) }
                val people = async { runCatching { api.get<Page<Contact>>("v1/contacts", mapOf("company_id" to id, "limit" to "100")).data }.getOrDefault(emptyList()) }
                val c = company.await()
                mutable.update { it.copy(company = c, fields = fields.await(), people = people.await(), loading = false, error = null, gone = false) }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (e.isNotFound()) markGone() else mutable.update { it.copy(error = e.userMessage, loading = false) }
        }
    }

    fun handle(update: RealtimeUpdate) {
        val e = (update as? RealtimeUpdate.Event)?.envelope ?: return
        when (e.type) {
            "company.deleted" -> if (e.string("company_id") == id) markGone()
            "company.updated" -> scope.launch { runCatching { api.get<Company>("v1/companies/$id") }.onSuccess { c -> mutable.update { it.copy(company = c) } }.onFailure { if (it is Exception && it.isNotFound()) markGone() } }
        }
    }

    suspend fun update(patch: DirectoryPatch): Boolean {
        mutable.update { it.copy(busy = true, notice = null) }
        return try {
            val next = DirectoryRequests.update<Company>(DirectoryEntity.Company, id, patch, api)
            mutable.update { it.copy(company = next, busy = false) }; onChanged(next); true
        } catch (c: CancellationException) { throw c } catch (e: Exception) {
            if (e.isNotFound()) markGone() else mutable.update { it.copy(busy = false, notice = if ((e as? ApiError.Problem)?.status == 403) "You can't change this." else "Couldn't save. Try again.") }
            false
        }
    }

    private val photoScope get() = workspaceId?.let { de.swovo.opendesk.core.net.WorkspaceScope.Id(it) }

    private fun photoEnded(): Boolean { mutable.update { it.copy(notice = "That workspace isn't open any more. Nothing was changed.") }; return false }

    private suspend fun changePhoto(block: suspend () -> Company): Boolean {
        mutable.update { it.copy(busy = true, notice = null) }
        return try {
            val next = block()
            mutable.update { it.copy(company = next, busy = false) }; onChanged(next); true
        } catch (c: CancellationException) { throw c } catch (e: Exception) {
            if (e.isNotFound()) markGone() else mutable.update { it.copy(busy = false, notice = if (e is ApiError.Problem && e.status in setOf(413, 422, 429)) de.swovo.opendesk.core.stores.settings.uploadLine(e) else "Couldn't save. Try again.") }
            false
        }
    }

    suspend fun uploadAvatar(jpeg: ByteArray): Boolean {
        val where = photoScope ?: return photoEnded()
        return changePhoto { api.uploadAs("PUT", "v1/companies/$id/avatar", "photo.jpg", jpeg, Company.serializer(), where) }
    }

    suspend fun removeAvatar(): Boolean {
        val where = photoScope ?: return photoEnded()
        return changePhoto { api.send(de.swovo.opendesk.core.net.ApiRequest("DELETE", "v1/companies/$id/avatar", workspace = where), Company.serializer()) }
    }

    fun photoRefused() { mutable.update { it.copy(notice = "That image can't be used. Pick a PNG, JPEG, GIF or WebP image.") } }

    suspend fun delete(): Boolean {
        mutable.update { it.copy(busy = true, notice = null) }
        return try { DirectoryRequests.delete(DirectoryEntity.Company, id, api); markGone(); true } catch (c: CancellationException) { throw c } catch (e: Exception) {
            if (e.isNotFound()) markGone() else mutable.update { it.copy(busy = false, notice = "Couldn't delete. Try again.") }
            false
        }
    }
}

/** The labels a contact or company can carry (`GET /v1/tags?applies_to=contacts|companies`). */
class ContactLabelsStore {
    private val mutable = MutableStateFlow<List<Tag>>(emptyList())
    val labels: StateFlow<List<Tag>> = mutable.asStateFlow()
    suspend fun load(api: ApiClient, entity: DirectoryEntity) {
        runCatching { api.get<Page<Tag>>("v1/tags", mapOf("archived" to "false", "applies_to" to entity.tagScope)).data }.getOrNull()?.let { mutable.value = it }
    }
    fun clear() { mutable.value = emptyList() }
}

/** A photo being chosen for a record: the account and workspace it was asked in, and the record. A picture that comes back after either changed is dropped, never sent on. */
data class PhotoTarget(val accountId: String?, val workspaceId: String?, val record: String) {
    fun stillOpen(accountId: String?, workspaceId: String?): Boolean =
        this.accountId != null && this.workspaceId != null && accountId == this.accountId && workspaceId == this.workspaceId

    /** For what belongs to the account alone (the profile photo): the account must still be the open one. */
    fun stillOpenAccount(accountId: String?): Boolean = this.accountId != null && accountId == this.accountId
}

/**
 * A picked image on its way to the store it was chosen for. The target is checked where the picker's answer arrives and the store taken there (the launch is
 * undispatched, so on the caller's thread with nothing between the two); the target is checked again once the image is prepared. Another account or workspace
 * in between drops the image: it is never sent to whatever is open now.
 */
object PickedImage {
    fun <S : Any> deliver(
        scope: kotlinx.coroutines.CoroutineScope, target: PhotoTarget?, stillOpen: (PhotoTarget) -> Boolean, storeNow: () -> S?,
        prepare: suspend () -> ByteArray?, refused: suspend (S) -> Unit, send: suspend (S, ByteArray) -> Unit,
    ): kotlinx.coroutines.Job = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
        if (target == null || !stillOpen(target)) return@launch
        val store = storeNow() ?: return@launch
        val bytes = prepare()
        if (!stillOpen(target)) return@launch
        if (bytes == null) refused(store) else send(store, bytes)
    }
}
