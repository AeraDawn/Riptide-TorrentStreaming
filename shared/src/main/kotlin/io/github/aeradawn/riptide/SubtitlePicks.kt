package io.github.aeradawn.riptide

import org.json.JSONObject
import java.io.File

/**
 * The subtitle track you picked for each video ("hash:fileIndex"), so it comes back after the
 * player reloads the video (index fetch, bad-read reload, added subtitles), after switching apps,
 * and when the video is opened again. Players forget a pick whenever the tracks are rebuilt.
 */
object SubtitlePicks {
    /** [off]: subtitles switched off. Otherwise the track's language and label, and its place among the text tracks. */
    data class Pick(val off: Boolean, val language: String?, val label: String?, val ordinal: Int)

    /** A text track as the player lists it. */
    data class Track(val language: String?, val label: String?)

    private const val MAX = 500
    private val picks = LinkedHashMap<String, Pick>()
    @Volatile private var loaded = false
    internal var file: () -> File = { File(Platform.dataDir, "subtitle-picks.json") }

    private fun ensure() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                val f = SafeFiles.readable(file()) ?: return@runCatching
                val o = JSONObject(f.readText())
                for (k in o.keys()) {
                    val p = o.getJSONObject(k)
                    picks[k] = Pick(p.optBoolean("off"), p.optString("lang").ifEmpty { null }, p.optString("label").ifEmpty { null }, p.optInt("ordinal", -1))
                }
            }
            loaded = true
        }
    }

    private fun save() {
        val o = JSONObject()
        synchronized(this) {
            picks.forEach { (k, p) ->
                o.put(k, JSONObject().put("off", p.off).put("lang", p.language ?: "").put("label", p.label ?: "").put("ordinal", p.ordinal))
            }
        }
        runCatching { SafeFiles.write(file(), o.toString()) }
    }

    fun get(hash: String, index: Int): Pick? { ensure(); return synchronized(this) { picks["$hash:$index"] } }

    fun set(hash: String, index: Int, pick: Pick) {
        if (hash.isEmpty()) return
        ensure()
        synchronized(this) {
            val k = "$hash:$index"
            if (picks[k] == pick) return
            picks.remove(k)
            picks[k] = pick // newest last, so the oldest go first
            while (picks.size > MAX) picks.remove(picks.keys.first())
        }
        save()
        io.github.aeradawn.riptide.sync.ExtrasSync.changed()
    }

    /** H7: Drive sync ("hash:index" → pick as JSON). */
    internal fun syncAll(): Map<String, JSONObject> {
        ensure()
        return synchronized(this) {
            picks.mapValues { (_, p) -> JSONObject().put("off", p.off).put("lang", p.language ?: "").put("label", p.label ?: "").put("ordinal", p.ordinal) }
        }
    }

    /** H7: picks from another device ([puts]) and ones forgotten there ([removes]). */
    internal fun syncApply(puts: Map<String, JSONObject>, removes: Set<String>) {
        if (puts.isEmpty() && removes.isEmpty()) return
        ensure()
        synchronized(this) {
            removes.forEach { picks.remove(it) }
            for ((k, p) in puts) picks[k] = Pick(p.optBoolean("off"), p.optString("lang").ifEmpty { null }, p.optString("label").ifEmpty { null }, p.optInt("ordinal", -1))
            while (picks.size > MAX) picks.remove(picks.keys.first())
        }
        save()
    }

    /** Which of [tracks] the pick means: same label and language, then same label, then same place and language. */
    fun match(pick: Pick, tracks: List<Track>): Int? {
        if (pick.off) return null
        fun same(a: String?, b: String?) = a.orEmpty().equals(b.orEmpty(), ignoreCase = true)
        // Its own place first when that track still fits: a file can carry two tracks of the same
        // name and language (Arcane: two "English"). Matching by name, picking the second one came
        // back as the first, and the player put the first back every 0.2 s (owner log 12-17 09:17).
        if (pick.ordinal in tracks.indices && same(tracks[pick.ordinal].label, pick.label) && same(tracks[pick.ordinal].language, pick.language)) return pick.ordinal
        tracks.indexOfFirst { pick.label != null && same(it.label, pick.label) && same(it.language, pick.language) }.takeIf { it >= 0 }?.let { return it }
        tracks.indexOfFirst { pick.label != null && same(it.label, pick.label) }.takeIf { it >= 0 }?.let { return it }
        if (pick.ordinal in tracks.indices && same(tracks[pick.ordinal].language, pick.language)) return pick.ordinal
        return tracks.indexOfFirst { pick.language != null && same(it.language, pick.language) }.takeIf { it >= 0 }
    }
}
