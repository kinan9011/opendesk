package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.files.AttachmentFiles
import de.swovo.opendesk.core.session.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What leaves the phone with an account: its unsent drafts and the attachments saved for sharing. */
object AccountWipes {
    /**
     * Runs on every way an account ends (sign-out, sign-out of all, removal, a session the server ended, a deleted account),
     * through the session's one hook, after whatever was already there.
     */
    fun install(session: SessionStore, drafts: DraftStore, attachments: AttachmentFiles?, scope: CoroutineScope) {
        val previous = session.onAccountEnded
        session.onAccountEnded = { account, remaining ->
            previous?.invoke(account, remaining)
            scope.launch {
                drafts.wipe(account)
                attachments?.wipe()
            }
        }
    }
}
