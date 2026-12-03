package io.github.aeradawn.riptide.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Runs blocking work (HttpURLConnection, Thread.sleep) on a background thread and waits for it
 * at most [ms]. withTimeoutOrNull alone can't stop blocking code (it only acts at suspension
 * points), so a slow site held a search for minutes; here the wait ends on time and the
 * abandoned request finishes (and is ignored) in the background.
 */
internal suspend fun <T> waitAtMost(ms: Long, block: suspend () -> T): T? {
    val work = background.async { block() }
    try {
        return withTimeoutOrNull(ms) { work.await() }
    } finally {
        // Timed out, or the search was cancelled: stop what can be stopped.
        if (!work.isCompleted) work.cancel()
    }
}
