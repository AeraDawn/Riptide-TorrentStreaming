package io.github.aeradawn.riptide

import org.json.JSONArray
import org.json.JSONObject

/**
 * H2: every sitting with a video — when it started and ended, and from where to where in the
 * video — for the watch history viewer. Fed by [Library.saveProgress] (every 5 s while playing):
 * a save within [GAP_MS] of the last one for the same video extends that sitting, otherwise a new
 * one starts. Kept in `play-log.json`, newest last, trimmed by age and count. Separate from
 * [WatchHistory], which keeps only the latest state per episode.
 */
object PlayLog {

    data class Session(
        /** The title's IMDb id or detected name (as [WatchHistory] keys it). */
        val titleKey: String,
        val title: String,
        val season: Int?,
        val episode: Int?,
        /** Episode name, or the file name for a video that isn't an episode. */
        val label: String,
        val fromMs: Long,
        val toMs: Long,
        val durationMs: Long,
        val startedAt: Long,
        val endedAt: Long,
        /** The title's poster when it was watched, so the history shows it after the title is removed. */
        val posterUrl: String? = null,
    )

    private const val GAP_MS = 10 * 60_000L
    private const val MAX_AGE_MS = 2 * 365 * 24 * 3_600_000L
    private const val MAX_SESSIONS = 5000

    private val file get() = java.io.File(Platform.dataDir, "play-log.json")
    private val lock = Any()

    /** Bumped on every change, so the viewer can refresh. */
    val version = kotlinx.coroutines.flow.MutableStateFlow(0)

    private val sessions: MutableList<Session> by lazy {
        val list = mutableListOf<Session>()
        runCatching {
            val a = JSONArray(SafeFiles.readable(file)?.readText() ?: return@runCatching)
            for (i in 0 until a.length()) list += fromJson(a.getJSONObject(i))
        }
        list
    }

    /** Which video the open sitting is for ("hash:index"), so a save can extend it. */
    @Volatile private var openKey: String? = null

    /** Called with each progress save: [video] as the player opened it, the position now. */
    fun record(video: VideoEntity, media: MediaEntity?, positionMs: Long, durationMs: Long) {
        if (durationMs <= 0) return
        val now = System.currentTimeMillis()
        val key = "${video.infoHash}:${video.fileIndex}"
        synchronized(lock) {
            val last = sessions.lastOrNull()
            if (last != null && openKey == key && now - last.endedAt < GAP_MS) {
                sessions[sessions.lastIndex] = last.copy(toMs = positionMs, durationMs = durationMs, endedAt = now)
            } else {
                val title = media?.title ?: video.fileName
                val tk = media?.let { it.imdbId ?: ("name:" + NameParser.normalize(it.detectedTitle.ifBlank { it.title })) } ?: ("file:" + video.fileName)
                // Started where the player resumed (the row as it was when opened).
                val from = if (video.watched) 0L else video.positionMs.coerceAtMost(positionMs)
                sessions += Session(tk, title, video.season, video.episode, video.episodeTitle ?: video.fileName, from, positionMs, durationMs, now, now, media?.posterUrl)
                openKey = key
                trim(now)
                lastWrite = 0L // a new sitting is written at once
            }
        }
        save()
    }

    /** All sittings, newest first. */
    fun all(): List<Session> = synchronized(lock) { sessions.toList() }.asReversed()

    /** Forget one sitting (the history page's ✕). */
    fun remove(session: Session) {
        synchronized(lock) {
            val i = sessions.lastIndexOf(session)
            if (i < 0) return
            // The open sitting: the next save starts a new one instead of reviving it.
            if (i == sessions.lastIndex) openKey = null
            sessions.removeAt(i)
        }
        save(force = true)
        io.github.aeradawn.riptide.sync.ExtrasSync.changed()
    }

    /** Forget every sitting of one title. */
    fun removeTitle(titleKey: String) {
        synchronized(lock) {
            if (sessions.lastOrNull()?.titleKey == titleKey) openKey = null
            if (!sessions.removeAll { it.titleKey == titleKey }) return
        }
        save(force = true)
        io.github.aeradawn.riptide.sync.ExtrasSync.changed()
    }

    /** Forget the whole log. */
    fun clear() {
        synchronized(lock) { sessions.clear(); openKey = null }
        save(force = true)
        io.github.aeradawn.riptide.sync.ExtrasSync.changed()
    }

    private fun trim(now: Long) {
        sessions.removeAll { now - it.endedAt > MAX_AGE_MS }
        while (sessions.size > MAX_SESSIONS) sessions.removeAt(0)
    }

    // Written at most every 30 s while playing (a save comes every 5 s); a new sitting, or the
    // player closing ([flush]), writes at once.
    @Volatile private var lastWrite = 0L

    private fun save(force: Boolean = false) {
        version.value++
        val now = System.currentTimeMillis()
        if (!force && now - lastWrite < 30_000) return
        lastWrite = now
        runCatching {
            val a = JSONArray()
            for (s in synchronized(lock) { sessions.toList() }) a.put(toJson(s))
            SafeFiles.write(file, a.toString())
        }
    }

    internal fun toJson(s: Session): JSONObject =
        JSONObject().put("k", s.titleKey).put("n", s.title).put("s", s.season ?: -1).put("e", s.episode ?: -1)
            .put("l", s.label).put("f", s.fromMs).put("t", s.toMs).put("d", s.durationMs).put("a", s.startedAt).put("b", s.endedAt)
            .apply { s.posterUrl?.let { put("p", it) } }

    internal fun fromJson(o: JSONObject) = Session(
        o.getString("k"), o.optString("n"),
        o.optInt("s", -1).takeIf { it >= 0 }, o.optInt("e", -1).takeIf { it >= 0 },
        o.optString("l"), o.optLong("f"), o.optLong("t"), o.optLong("d"), o.optLong("a"), o.optLong("b"),
        o.optString("p").ifBlank { null },
    )

    /** H7: one sitting's key across devices (when it started, what it was). */
    internal fun syncKey(s: Session) = "${s.startedAt}|${s.titleKey}|${s.season ?: -1}|${s.episode ?: -1}"

    /** H7: sittings from other devices ([puts] new or longer, [removes] by [syncKey]), kept in start order. */
    internal fun syncApply(puts: Collection<Session>, removes: Set<String>) {
        if (puts.isEmpty() && removes.isEmpty()) return
        synchronized(lock) {
            val before = sessions.lastOrNull()
            val byKey = LinkedHashMap<String, Session>()
            for (x in sessions) byKey[syncKey(x)] = x
            removes.forEach { byKey.remove(it) }
            puts.forEach { byKey[syncKey(it)] = it }
            sessions.clear()
            sessions += byKey.values.sortedBy { it.startedAt }
            // The open sitting is no longer the last one: the next save starts a new sitting
            // instead of stretching another device's.
            if (sessions.lastOrNull() !== before) openKey = null
            trim(System.currentTimeMillis())
        }
        save(force = true)
    }

    /** Write what's pending: the player closed (its last progress save lands a moment later). */
    fun flush() {
        Thread({ Thread.sleep(2000); save(force = true) }, "play-log").apply { isDaemon = true }.start()
    }
}
