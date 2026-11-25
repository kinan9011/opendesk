package de.swovo.opendesk.core.support

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What runs when an account or a workspace is left: the unsent text of every open store is saved first. All stores flush together and the whole
 * thing waits at most [run]'s timeout once (never one wait per store), on the IO dispatcher; a store that fails or is slow does not hold the others.
 */
object LeaveFlush {
    fun run(timeoutMs: Long, jobs: List<suspend () -> Unit>) {
        if (jobs.isEmpty()) return
        runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(timeoutMs) { coroutineScope { jobs.map { job -> async { runCatching { job() } } }.forEach { it.await() } } }
        }
    }
}
