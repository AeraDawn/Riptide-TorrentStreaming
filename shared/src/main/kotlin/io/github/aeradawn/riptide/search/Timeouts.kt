package io.github.aeradawn.riptide.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Threads for site requests, apart from the IO pool the library and database use: a search
 * given up on keeps its request running until the socket times out, and many slow sites could
 * otherwise tie up that pool.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal val siteIo = Dispatchers.IO.limitedParallelism(16)

private val background = CoroutineScope(SupervisorJob() + siteIo)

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
