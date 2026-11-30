package com.example.torrentstream.sync

import org.json.JSONArray
import org.json.JSONObject

/** Simkl (simkl.com): free watch tracker. Signs in with a code entered at simkl.com/pin. */
internal object Simkl {
    private const val API = "https://api.simkl.com"
    private val s = Service.SIMKL

    val clientId get() = SyncStore.get("simkl.clientId").trim()

    private fun ua() = "TorrentStream/${SyncManager.appVersion}"
    private fun query() = "client_id=${Http.enc(clientId)}&app-name=torrentstream&app-version=${Http.enc(SyncManager.appVersion)}"

    // ---------- Sign-in (device / PIN flow) ----------

    fun startDeviceCode(): SyncManager.DeviceCode {
        val r = Http.request(
            "POST", "$API/oauth2/device",
            headers = mapOf("User-Agent" to ua()),
            body = Http.form("client_id" to clientId, "scope" to "media:read media:write"),
            contentType = "application/x-www-form-urlencoded",
        )
        if (!r.ok) throw Http.HttpError(r.code, r.body)
        val j = JSONObject(r.body)
        return SyncManager.DeviceCode(
            service = s,
            userCode = j.getString("user_code"),
            url = j.optString("verification_uri_complete").ifBlank { j.optString("verification_uri", "https://simkl.com/pin") },
            displayUrl = "simkl.com/pin",
            deviceCode = j.getString("device_code"),
            intervalSec = j.optInt("interval", 5),
            expiresAt = System.currentTimeMillis() + j.optInt("expires_in", 900) * 1000L,
        )
    }

    /** One poll: true when signed in, false while waiting; throws on a terminal error. */
    fun poll(code: SyncManager.DeviceCode): Boolean {
        val r = Http.request(
            "POST", "$API/oauth2/token",
            headers = mapOf("User-Agent" to ua()),
            body = Http.form(
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                "client_id" to clientId,
                "device_code" to code.deviceCode,
            ),
            contentType = "application/x-www-form-urlencoded",
        )
        if (r.ok) {
            saveTokens(JSONObject(r.body))
            return true
        }
        val err = runCatching { JSONObject(r.body).optString("error") }.getOrDefault("")
        when (err) {
            "authorization_pending" -> return false
            "slow_down" -> { code.intervalSec += 5; return false }
            "expired_token" -> throw IllegalStateException("The code expired. Try signing in again.")
            "invalid_client" -> throw IllegalStateException("Simkl doesn't recognise this client ID. Check it's a new (V2) app at simkl.com/settings/developer.")
            else -> throw Http.HttpError(r.code, r.body)
        }
    }

    private fun saveTokens(j: JSONObject) {
        SyncStore.put("simkl.token", j.getString("access_token"))
        j.optString("refresh_token").takeIf { it.isNotBlank() }?.let { SyncStore.put("simkl.refresh", it) }
        SyncStore.putLong("simkl.expires", System.currentTimeMillis() + j.optLong("expires_in", 7 * 86400L) * 1000)
        SyncStore.put("simkl.signedIn", "1")
    }

    private fun token(): String {
        val t = SyncStore.get("simkl.token")
        if (t.isBlank()) throw SignInNeeded("Signed out of Simkl")
        if (SyncStore.getLong("simkl.expires") - System.currentTimeMillis() < 86_400_000L) refresh()
        return SyncStore.get("simkl.token")
    }

    private fun refresh() {
        val rt = SyncStore.get("simkl.refresh").ifBlank { throw SignInNeeded("Sign in to Simkl again") }
        val r = Http.request(
            "POST", "$API/oauth2/token",
            headers = mapOf("User-Agent" to ua()),
            body = Http.form("grant_type" to "refresh_token", "client_id" to clientId, "refresh_token" to rt),
            contentType = "application/x-www-form-urlencoded",
        )
        if (r.code in 400..401) throw SignInNeeded("Sign in to Simkl again")
        if (!r.ok) throw Http.HttpError(r.code, r.body)
        saveTokens(JSONObject(r.body))
    }

    private fun call(method: String, path: String, extra: String = "", json: JSONObject? = null, retried: Boolean = false): String {
        val sep = if (extra.isBlank()) "" else "&$extra"
        val r = Http.request(
            method, "$API$path?${query()}$sep",
            headers = mapOf(
                "User-Agent" to ua(),
                "Authorization" to "Bearer ${token()}",
                "simkl-api-key" to clientId,
            ),
            body = json?.toString()?.toByteArray(),
            contentType = json?.let { "application/json" },
        )
        if (r.code == 401 && !retried) { refresh(); return call(method, path, extra, json, true) }
        if (r.code == 401) throw SignInNeeded("Sign in to Simkl again")
        if (!r.ok) throw Http.HttpError(r.code, r.body)
        return r.body
    }

    // ---------- Sync ----------

    class RemoteImpl : Remote {
        private var activity: String? = null
        override val marker: String? get() = activity

        override suspend fun fetchWatched(universe: Set<String>, allowCached: Boolean): Set<String>? {
            activity = runCatching { JSONObject(call("GET", "/sync/activities")).optString("all") }.getOrNull()
            if (allowCached && activity != null && activity == SyncStore.get("simkl.marker")) return null

            val out = HashSet<String>()
            for (type in listOf("shows", "anime")) {
                val body = call("GET", "/sync/all-items/$type", "extended=full&episode_watched_at=yes&include_all_episodes=yes")
                val items = itemsOf(body, type)
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val show = item.optJSONObject("show") ?: item.optJSONObject("anime") ?: item
                    val imdb = show.optJSONObject("ids")?.optString("imdb")?.takeIf { it.startsWith("tt") } ?: continue
                    val completed = item.optString("status") == "completed"
                    val seasons = item.optJSONArray("seasons") ?: continue
                    for (si in 0 until seasons.length()) {
                        val season = seasons.optJSONObject(si) ?: continue
                        val sn = season.optInt("number", -1).takeIf { it >= 0 } ?: continue
                        val eps = season.optJSONArray("episodes") ?: continue
                        for (ei in 0 until eps.length()) {
                            val e = eps.optJSONObject(ei) ?: continue
                            val en = e.optInt("number", -1).takeIf { it >= 0 } ?: continue
                            val watched = when {
                                e.has("watched") -> e.optBoolean("watched")
                                e.has("watched_at") -> !e.isNull("watched_at") && e.optString("watched_at").isNotBlank()
                                else -> completed
                            }
                            val key = SyncKey.episode(imdb, sn, en)
                            if (watched && key in universe) out += key
                        }
                    }
                }
            }
            val movies = itemsOf(call("GET", "/sync/all-items/movies"), "movies")
            for (i in 0 until movies.length()) {
                val item = movies.optJSONObject(i) ?: continue
                if (item.optString("status") != "completed") continue
                val imdb = item.optJSONObject("movie")?.optJSONObject("ids")?.optString("imdb")?.takeIf { it.startsWith("tt") } ?: continue
                if (imdb in universe) out += imdb
            }
            return out
        }

        override suspend fun push(add: Set<String>, remove: Set<String>) {
            if (add.isNotEmpty()) call("POST", "/sync/history", json = historyBody(add))
            if (remove.isNotEmpty()) call("POST", "/sync/history/remove", json = historyBody(remove))
            if (add.isNotEmpty() || remove.isNotEmpty()) {
                // Our own change bumps the activity time; record the new one so it isn't re-read.
                activity = runCatching { JSONObject(call("GET", "/sync/activities")).optString("all") }.getOrNull() ?: activity
            }
        }

        private fun itemsOf(body: String, type: String): JSONArray {
            val t = body.trim()
            if (t.isEmpty() || t == "null") return JSONArray()
            return if (t.startsWith("[")) JSONArray(t) else JSONObject(t).optJSONArray(type) ?: JSONArray()
        }
    }

    /** {"movies":[{"ids":{"imdb":…}}], "shows":[{"ids":{"imdb":…},"seasons":[{"number":1,"episodes":[{"number":2}]}]}]} */
    fun historyBody(keys: Set<String>): JSONObject {
        val movies = JSONArray()
        val shows = LinkedHashMap<String, MutableMap<Int, MutableList<Int>>>()
        for (k in keys) {
            val (imdb, s, e) = SyncKey.parse(k)
            if (s == null || e == null) movies.put(JSONObject().put("ids", JSONObject().put("imdb", imdb)))
            else shows.getOrPut(imdb) { sortedMapOf() }.getOrPut(s) { mutableListOf() } += e
        }
        val showArr = JSONArray()
        shows.forEach { (imdb, seasons) ->
            val sa = JSONArray()
            seasons.forEach { (n, eps) ->
                sa.put(JSONObject().put("number", n).put("episodes", JSONArray().apply { eps.sorted().forEach { put(JSONObject().put("number", it)) } }))
            }
            showArr.put(JSONObject().put("ids", JSONObject().put("imdb", imdb)).put("seasons", sa))
        }
        return JSONObject().apply {
            if (movies.length() > 0) put("movies", movies)
            if (showArr.length() > 0) put("shows", showArr)
        }
    }
}
