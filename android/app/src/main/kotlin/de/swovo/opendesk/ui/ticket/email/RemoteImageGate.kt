package de.swovo.opendesk.ui.ticket.email

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Which messages the reader asked to load remote images for: one message at a time, in memory only, forgotten when the ticket closes. */
class RemoteImageGate {
    private val mutable = MutableStateFlow<Set<String>>(emptySet())
    val allowed: StateFlow<Set<String>> = mutable.asStateFlow()

    fun mode(messageId: String): ImageMode = if (messageId in mutable.value) ImageMode.All else ImageMode.OwnOnly
    fun allow(messageId: String) { mutable.update { it + messageId } }
    fun clear() { mutable.value = emptySet() }
}
