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

    fun isFavorite(m: MediaEntity, keys: Set<String> = _keys.value) = keyOf(m) in keys

    fun set(media: Collection<MediaEntity>, on: Boolean) {
        val k = media.map { keyOf(it) }
        val next = if (on) _keys.value + k else _keys.value - k.toSet()
        _keys.value = next
        prefs.edit().putStringSet("keys", next).apply()
    }

    fun toggle(m: MediaEntity) = set(listOf(m), !isFavorite(m))
}
