package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.Company
import de.swovo.opendesk.core.model.Contact
import de.swovo.opendesk.core.model.DirectoryEntity
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Everything the contacts and companies screens hold for the open account and workspace: both lists, the label lists, the unsent edits and the
 * open records. It is bound to one `(account, workspace)` key: [ensure] with another key (a switch of workspace, which does not end the
 * account) forgets all of it first, so nothing of one workspace ever shows in another and every request carries the open workspace's id.
 */
class DirectoryHub(private val scope: CoroutineScope) {
    val contacts = contactsStore(scope)
    val companies = companiesStore(scope)
    val contactLabels = ContactLabelsStore()
    val companyLabels = ContactLabelsStore()
    val edits = DirectoryEdits()
    private val contactDetails = ConcurrentHashMap<String, ContactDetailStore>()
    private val companyDetails = ConcurrentHashMap<String, CompanyDetailStore>()
    @Volatile private var key: String? = null
    /** The workspace the hub is started for: a detail store made now is bound to it. */
    @Volatile private var workspaceId: String? = null

    /** Starts for [workspaceId] (once); a different workspace (or account) starts over, empty. */
    @Synchronized fun ensure(api: ApiClient, accountKey: String, workspaceId: String) {
        val next = "$accountKey|$workspaceId"
        if (next == key) return
        reset()
        key = next
        this.workspaceId = workspaceId
        contacts.start(api); companies.start(api)
        scope.launch { contactLabels.load(api, DirectoryEntity.Contact); companyLabels.load(api, DirectoryEntity.Company) }
    }

    /** Forgets everything (an account or a workspace ended). */
    @Synchronized fun reset() {
        key = null; workspaceId = null
        contacts.stop(); companies.stop(); contactLabels.clear(); companyLabels.clear(); edits.clearAll()
        contactDetails.clear(); companyDetails.clear()
    }

    fun contactDetail(api: ApiClient, id: String): ContactDetailStore = contactDetails.getOrPut(id) {
        ContactDetailStore(id, api, scope, onGone = { contacts.remove(it) }, onChanged = { contacts.replace(it) }, workspaceId = workspaceId)
    }

    fun companyDetail(api: ApiClient, id: String): CompanyDetailStore = companyDetails.getOrPut(id) {
        CompanyDetailStore(id, api, scope, onGone = { companies.remove(it) }, onChanged = { companies.replace(it) }, workspaceId = workspaceId)
    }

    fun close(id: String) { contactDetails.remove(id); companyDetails.remove(id) }

    fun handle(update: RealtimeUpdate) {
        contacts.handle(update); companies.handle(update)
        contactDetails.values.forEach { it.handle(update) }; companyDetails.values.forEach { it.handle(update) }
    }
}
