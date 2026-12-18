package io.github.aeradawn.riptide

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Favourite shows, films and anime: shown in their own row at the top of the Shows, Movies and
 * Anime pages. Kept by IMDb id when the title is matched (so a rematch or reinstall of the
 * same title keeps it), otherwise by library id. Kept on this device.
 */
object Favorites {
    private val prefs by lazy { Prefs("favorites") }
    private val _keys by lazy { MutableStateFlow(prefs.getStringSet("keys", emptySet()).orEmpty()) }
    val keys: StateFlow<Set<String>> get() = _keys

    fun keyOf(m: MediaEntity): String = m.imdbId?.let { "imdb:$it" } ?: "id:${m.id}"

    // A favourite made before the title was matched is kept by library id; it still counts
    // (and is moved to the IMDb id the next time it's changed).
    fun isFavorite(m: MediaEntity, keys: Set<String> = _keys.value) = keyOf(m) in keys || "id:${m.id}" in keys

    fun set(media: Collection<MediaEntity>, on: Boolean) {
        val k = media.map { keyOf(it) }
        val old = media.map { "id:${it.id}" }.toSet()
        val next = if (on) _keys.value - old + k else _keys.value - k.toSet() - old
        _keys.value = next
        prefs.edit().putStringSet("keys", next).apply()
        io.github.aeradawn.riptide.sync.ExtrasSync.changed()
    }

    /** H7: Drive sync: only favourites kept by IMDb id travel (library ids are this device's). */
    internal fun syncKeys(): Set<String> = _keys.value.filter { it.startsWith("imdb:") }.toSet()

    internal fun syncApply(add: Set<String>, remove: Set<String>) {
        val next = _keys.value - remove + add
        if (next == _keys.value) return
        _keys.value = next
        prefs.edit().putStringSet("keys", next).apply()
    }

    fun toggle(m: MediaEntity) = set(listOf(m), !isFavorite(m))
}
