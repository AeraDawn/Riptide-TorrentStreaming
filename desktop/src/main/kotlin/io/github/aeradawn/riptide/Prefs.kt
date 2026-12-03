package io.github.aeradawn.riptide

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A small key/value store saved as JSON in the app's data folder; the same shape as
 * Android's SharedPreferences so the shared code reads the same on both platforms.
 */
class Prefs(name: String) {
    // One store per file, shared by every Prefs made with that name: separate copies each
    // rewriting the whole file lost each other's changes (the Library's three pages).
    private class Store(val file: File) { val map: MutableMap<String, Any?> = load(file) }
    private val store = synchronized(stores) { stores.getOrPut(name) { Store(File(Platform.dataDir, "$name.json")) } }
    private val file get() = store.file
    private val map get() = store.map

    companion object {
        private val stores = HashMap<String, Store>()

        // apply() writes in the background, like Android's: it was a full rewrite of the file,
        // fsync included, on whatever thread called it (often the UI thread). Several applies
        // close together are written once.
        private val pending = java.util.concurrent.ConcurrentHashMap.newKeySet<Store>()
        private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "prefs-writer").apply { isDaemon = true } }

        private fun later(s: Store) {
            if (pending.add(s)) writer.execute { if (pending.remove(s)) runCatching { saveStore(s) } }
        }

        /** Write whatever apply() left waiting (before the app exits). */
        fun flushAll() {
            for (s in pending.toList()) if (pending.remove(s)) runCatching { saveStore(s) }
        }

        private fun saveStore(s: Store) = synchronized(s) {
            val o = JSONObject()
            s.map.forEach { (k, v) -> o.put(k, if (v is Set<*>) JSONArray(v.toList()) else v) }
            SafeFiles.write(s.file, o.toString())
        }

        fun load(file: File): MutableMap<String, Any?> = runCatching {
        val o = JSONObject((SafeFiles.readable(file) ?: file).readText())
        o.keySet().associateWith { k ->
            when (val v = o.get(k)) {
                is JSONArray -> (0 until v.length()).map { v.getString(it) }.toSet()
                JSONObject.NULL -> null
                else -> v
            }
        }.toMutableMap()
        }.getOrDefault(mutableMapOf())
    }


    fun getString(key: String, def: String?): String? = synchronized(store) { (map[key] as? String) ?: def }
    fun getBoolean(key: String, def: Boolean): Boolean = synchronized(store) { map[key] as? Boolean ?: def }
    fun getInt(key: String, def: Int): Int = synchronized(store) { (map[key] as? Number)?.toInt() ?: def }
    fun getLong(key: String, def: Long): Long = synchronized(store) { (map[key] as? Number)?.toLong() ?: def }
    fun getFloat(key: String, def: Float): Float = synchronized(store) { (map[key] as? Number)?.toFloat() ?: def }
    @Suppress("UNCHECKED_CAST")
    fun getStringSet(key: String, def: Set<String>?): Set<String>? = synchronized(store) { (map[key] as? Set<String>) ?: def }
    fun contains(key: String) = synchronized(store) { map.containsKey(key) }

    fun edit() = Editor()

    inner class Editor {
        private val changes = LinkedHashMap<String, Any?>()
        private val removed = HashSet<String>()
        private var clearAll = false
        fun putString(k: String, v: String?): Editor { changes[k] = v; return this }
        fun putBoolean(k: String, v: Boolean): Editor { changes[k] = v; return this }
        fun putInt(k: String, v: Int): Editor { changes[k] = v; return this }
        fun putLong(k: String, v: Long): Editor { changes[k] = v; return this }
        fun putFloat(k: String, v: Float): Editor { changes[k] = v; return this }
        fun putStringSet(k: String, v: Set<String>?): Editor { changes[k] = v?.toSet(); return this }
        fun remove(k: String): Editor { removed += k; changes.remove(k); return this }
        fun clear(): Editor { clearAll = true; return this }
        fun apply() { change(); later(store) }
        fun commit(): Boolean {
            synchronized(store) { change(); pending.remove(store); saveStore(store) }
            return true
        }
        private fun change() = synchronized(store) {
            if (clearAll) map.clear()
            removed.forEach { map.remove(it) }
            map.putAll(changes)
        }
    }
}
