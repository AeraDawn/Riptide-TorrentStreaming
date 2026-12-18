package io.github.aeradawn.riptide

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * Video settings for one show or film (P13), set from the player ("Keep for this show") or the
 * show's menu. Each value left null follows Settings (and the anime settings for anime).
 */
data class ShowPrefs(
    val speed: Float? = null,
    /** FIT / ZOOM / STRETCH. */
    val resize: String? = null,
    val audioLanguage: String? = null,
    val subtitleLanguage: String? = null,
    /** ON / OFF. */
    val subtitles: String? = null,
    /** OFF / BUTTON / AUTO. */
    val skipIntro: String? = null,
    /** R1 colour look (PictureLooks id), Android only. */
    val look: String? = null,
    /** Shader effect (PictureEffects id: CRT, sharpen…), Android only. */
    val effect: String? = null,
) {
    val isEmpty get() = this == ShowPrefs()

    /** [base] (from Settings) with this show's own choices on top. */
    fun languages(base: AppSettings.Languages) = AppSettings.Languages(
        audio = audioLanguage ?: base.audio,
        subtitle = subtitleLanguage ?: base.subtitle,
        subtitlesOn = when (subtitles) { "ON" -> true; "OFF" -> false; else -> base.subtitlesOn },
    )

    fun toJson(): JSONObject = JSONObject().apply {
        speed?.let { put("speed", it.toDouble()) }
        resize?.let { put("resize", it) }
        audioLanguage?.let { put("audio", it) }
        subtitleLanguage?.let { put("sub", it) }
        subtitles?.let { put("subs", it) }
        skipIntro?.let { put("intro", it) }
        look?.let { put("look", it) }
        effect?.let { put("fx", it) }
    }

    companion object {
        val RESIZES = setOf("FIT", "ZOOM", "STRETCH")
        val INTROS = setOf("OFF", "BUTTON", "AUTO")

        fun fromJson(o: JSONObject) = ShowPrefs(
            speed = o.optDouble("speed", Double.NaN).takeIf { !it.isNaN() }?.toFloat()?.coerceIn(0.25f, 4f),
            resize = o.optString("resize").takeIf { it in RESIZES },
            audioLanguage = if (o.has("audio")) o.optString("audio") else null,
            subtitleLanguage = if (o.has("sub")) o.optString("sub") else null,
            subtitles = o.optString("subs").takeIf { it == "ON" || it == "OFF" },
            skipIntro = o.optString("intro").takeIf { it in INTROS },
            look = o.optString("look").takeIf { it.isNotBlank() },
            effect = o.optString("fx").takeIf { it.isNotBlank() },
        )

        /** Stable across re-matches: IMDb id, else TMDB id, else the library's own id. */
        fun key(id: Long, imdbId: String?, tmdbId: Int?): String =
            imdbId?.takeIf { it.isNotBlank() } ?: tmdbId?.let { "tmdb:$it" } ?: "id:$id"
    }
}

/**
 * What one video plays with: the show's own choices (P13) over anime's (S7/P14) over Settings.
 * Shared by both players, so the rules live in one place. [subtitlesOff]: switched off outright.
 */
data class VideoChoices(val show: ShowPrefs, val languages: AppSettings.Languages, val introMode: String, val subtitlesOff: Boolean) {
    companion object {
        fun of(s: AppSettings, anime: Boolean, show: ShowPrefs) = VideoChoices(
            show = show,
            languages = show.languages(s.languagesFor(anime)),
            introMode = show.skipIntro ?: s.introModeFor(anime),
            subtitlesOff = (show.subtitles ?: if (anime) s.animeSubtitles else null) == "OFF",
        )

        /** For a library title; [key] from [ShowPrefs.key], null when the video isn't in the library. */
        fun forTitle(anime: Boolean, key: String?) = of(Settings.current, anime, key?.let { ShowPrefsStore.get(it) } ?: ShowPrefs())
    }
}

/** Every show's [ShowPrefs], in a small JSON file. */
object ShowPrefsStore {
    private val map = LinkedHashMap<String, ShowPrefs>()
    @Volatile private var loaded = false
    internal var file: () -> File = { File(Platform.dataDir, "show-prefs.json") }
    private val _changes = MutableStateFlow(0)
    /** Bumps on every change, so open screens can re-read. */
    val changes = _changes.asStateFlow()

    private fun ensure() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                val f = SafeFiles.readable(file()) ?: return@runCatching
                val o = JSONObject(f.readText())
                for (k in o.keys()) map[k] = ShowPrefs.fromJson(o.getJSONObject(k))
            }
            loaded = true
        }
    }

    fun get(key: String): ShowPrefs { ensure(); return synchronized(this) { map[key] } ?: ShowPrefs() }

    fun set(key: String, prefs: ShowPrefs) {
        ensure()
        val o = JSONObject()
        synchronized(this) {
            if (prefs.isEmpty) map.remove(key) else map[key] = prefs
            map.forEach { (k, p) -> o.put(k, p.toJson()) }
        }
        runCatching { SafeFiles.write(file(), o.toString()) }
        _changes.value++
        io.github.aeradawn.riptide.sync.ExtrasSync.changed()
    }

    /** H7: Drive sync: every show's choices except those kept by this device's library id. */
    internal fun syncAll(): Map<String, JSONObject> { ensure(); return synchronized(this) { map.filterKeys { !it.startsWith("id:") }.mapValues { it.value.toJson() } } }
}
