package io.github.aeradawn.riptide.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Threads for site requests, apart from the IO pool the library and database use: a search
 * given up on keeps its request running until the socket times out, and many slow sites could
 * otherwise tie up that pool.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal val siteIo = Dispatchers.IO.limitedParallelism(24)

/**
 * The connections a [waitAtMost] block has open, so they can be closed when the wait is given
 * up: a blocked read only ends when its socket closes, and until then it holds a [siteIo]
 * thread (requests given up on used to keep theirs until the 20 s read timeout).
 */
internal class OpenRequests {
    private val open = CopyOnWriteArrayList<HttpURLConnection>()
    @Volatile var closed = false
        private set
    fun add(c: HttpURLConnection) { open += c; if (closed) runCatching { c.disconnect() } }
    fun remove(c: HttpURLConnection) { open -= c }
    fun closeAll() { closed = true; open.forEach { runCatching { it.disconnect() } }; open.clear() }

    companion object {
        val current = ThreadLocal<OpenRequests?>()
    }
}

private val background = CoroutineScope(SupervisorJob() + siteIo)

/**
 * Runs blocking work (HttpURLConnection, Thread.sleep) on a background thread and waits for it
 * at most [ms]. withTimeoutOrNull alone can't stop blocking code (it only acts at suspension
 * points), so a slow site held a search for minutes; here the wait ends on time and the
 * abandoned request finishes (and is ignored) in the background.
 */
internal suspend fun <T> waitAtMost(ms: Long, block: suspend () -> T): T? {
    val requests = OpenRequests()
    val work = background.async(OpenRequests.current.asContextElement(requests)) { block() }
    try {
        return withTimeoutOrNull(ms) { work.await() }
    } finally {
        // Timed out, or the search was cancelled: stop what can be stopped, and close its
        // connections so the threads they block are freed now.
        if (!work.isCompleted) { work.cancel(); requests.closeAll() }
    }
}
