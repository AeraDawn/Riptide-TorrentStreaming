package io.github.aeradawn.riptide

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A small key/value store saved as JSON in the app's data folder; the same shape as
 * Android's SharedPreferences so the shared code reads the same on both platforms.
 */
class Prefs(name: String) {
    private val file = File(Platform.dataDir, "$name.json")
    private val map: MutableMap<String, Any?> = load()

    private fun load(): MutableMap<String, Any?> = runCatching {
        val o = JSONObject(file.readText())
        o.keySet().associateWith { k ->
            when (val v = o.get(k)) {
                is JSONArray -> (0 until v.length()).map { v.getString(it) }.toSet()
                JSONObject.NULL -> null
                else -> v
            }
        }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    @Synchronized private fun save() {
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, if (v is Set<*>) JSONArray(v.toList()) else v) }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    @Synchronized fun getString(key: String, def: String?): String? = (map[key] as? String) ?: def
    @Synchronized fun getBoolean(key: String, def: Boolean): Boolean = map[key] as? Boolean ?: def
    @Synchronized fun getInt(key: String, def: Int): Int = (map[key] as? Number)?.toInt() ?: def
    @Synchronized fun getLong(key: String, def: Long): Long = (map[key] as? Number)?.toLong() ?: def
    @Synchronized fun getFloat(key: String, def: Float): Float = (map[key] as? Number)?.toFloat() ?: def
    @Suppress("UNCHECKED_CAST")
    @Synchronized fun getStringSet(key: String, def: Set<String>?): Set<String>? = (map[key] as? Set<String>) ?: def
    @Synchronized fun contains(key: String) = map.containsKey(key)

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
        fun apply() { commit() }
        fun commit(): Boolean {
            synchronized(this@Prefs) {
                if (clearAll) map.clear()
                removed.forEach { map.remove(it) }
                map.putAll(changes)
                save()
            }
            return true
        }
    }
}
