package com.example.torrentstream.sync

import org.json.JSONArray
import org.json.JSONObject

/** Trakt (trakt.tv). Signs in with a code entered at trakt.tv/activate. */
internal object Trakt {
    private const val API = "https://api.trakt.tv"
    private val s = Service.TRAKT

    val clientId get() = SyncStore.get("trakt.clientId").trim()
    val clientSecret get() = SyncStore.get("trakt.clientSecret").trim()

    private fun baseHeaders() = mapOf(
        "trakt-api-version" to "2",
        "trakt-api-key" to clientId,
        "User-Agent" to "TorrentStream/${SyncManager.appVersion}",
    )

    // ---------- Sign-in (device flow) ----------

    fun startDeviceCode(): SyncManager.DeviceCode {
        val r = Http.request("POST", "$API/oauth/device/code", baseHeaders(),
            JSONObject().put("client_id", clientId).toString().toByteArray(), "application/json")
        if (!r.ok) throw Http.HttpError(r.code, r.body)
        val j = JSONObject(r.body)
        return SyncManager.DeviceCode(
            service = s,
            userCode = j.getString("user_code"),
            url = j.optString("verification_url", "https://trakt.tv/activate"),
            displayUrl = "trakt.tv/activate",
            deviceCode = j.getString("device_code"),
            intervalSec = j.optInt("interval", 5),
            expiresAt = System.currentTimeMillis() + j.optInt("expires_in", 600) * 1000L,
        )
    }

    fun poll(code: SyncManager.DeviceCode): Boolean {
        val body = JSONObject().put("code", code.deviceCode).put("client_id", clientId).put("client_secret", clientSecret)
        val r = Http.request("POST", "$API/oauth/device/token", baseHeaders(), body.toString().toByteArray(), "application/json")
        when (r.code) {
            200 -> { saveTokens(JSONObject(r.body)); return true }
            400 -> return false // pending
            429 -> { code.intervalSec += 5; return false }
            404 -> throw IllegalStateException("Trakt didn't accept the code. Check the client ID and secret.")
            409 -> throw IllegalStateException("That code was already used. Try signing in again.")
            410 -> throw IllegalStateException("The code expired. Try signing in again.")
            418 -> throw IllegalStateException("Sign-in was declined on Trakt.")
            401, 403 -> throw IllegalStateException("Trakt rejected the client ID or secret.")
            else -> throw Http.HttpError(r.code, r.body)
        }
    }

    private fun saveTokens(j: JSONObject) {
        SyncStore.put("trakt.token", j.getString("access_token"))
        SyncStore.put("trakt.refresh", j.optString("refresh_token"))
        val created = j.optLong("created_at", System.currentTimeMillis() / 1000)
        SyncStore.putLong("trakt.expires", (created + j.optLong("expires_in", 86_400)) * 1000)
        SyncStore.put("trakt.signedIn", "1")
    }

    private fun token(): String {
        if (SyncStore.get("trakt.token").isBlank()) throw SignInNeeded("Signed out of Trakt")
        // Access tokens last about a day: refresh an hour early.
        if (SyncStore.getLong("trakt.expires") - System.currentTimeMillis() < 3_600_000L) refresh()
        return SyncStore.get("trakt.token")
    }

    private fun refresh() {
        val rt = SyncStore.get("trakt.refresh").ifBlank { throw SignInNeeded("Sign in to Trakt again") }
        val body = JSONObject()
            .put("refresh_token", rt).put("client_id", clientId).put("client_secret", clientSecret)
            .put("redirect_uri", "urn:ietf:wg:oauth:2.0:oob").put("grant_type", "refresh_token")
        val r = Http.request("POST", "$API/oauth/token", baseHeaders(), body.toString().toByteArray(), "application/json")
        if (r.code in 400..401) throw SignInNeeded("Sign in to Trakt again")
        if (!r.ok) throw Http.HttpError(r.code, r.body)
        saveTokens(JSONObject(r.body))
    }

    private fun call(method: String, path: String, json: JSONObject? = null, retried: Boolean = false): Http.Response {
        val r = Http.request(method, "$API$path", baseHeaders() + ("Authorization" to "Bearer ${token()}"),
            json?.toString()?.toByteArray(), "application/json")
        if (r.code == 401 && !retried) { refresh(); return call(method, path, json, true) }
        if (r.code == 401) throw SignInNeeded("Sign in to Trakt again")
        if (r.code == 420) throw IllegalStateException("Your Trakt account is at its free-plan limit.")
        if (r.code == 429) { Thread.sleep(((r.headers["retry-after"]?.toLongOrNull() ?: 2) * 1000).coerceAtMost(20_000)); return call(method, path, json, retried) }
        return r
    }

    private fun get(path: String): Http.Response = call("GET", path).also { if (!it.ok && it.code != 404) throw Http.HttpError(it.code, it.body) }

    // ---------- Sync ----------

    class RemoteImpl : Remote {
        private var activity: String? = null
        override val marker: String? get() = activity

        override suspend fun fetchWatched(universe: Set<String>, allowCached: Boolean): Set<String>? {
            activity = runCatching { JSONObject(get("/sync/last_activities").body).optString("all") }.getOrNull()
            if (allowCached && activity != null && activity == SyncStore.get("trakt.marker")) return null
            val out = HashSet<String>()

            // Movies: the user's whole watched list, a page at a time.
            val movieIds = universe.filter { '/' !in it }.toSet()
            if (movieIds.isNotEmpty()) {
                var page = 1
                while (page <= 200) {
                    val r = get("/sync/watched/movies?page=$page&limit=250")
                    val arr = runCatching { JSONArray(r.body) }.getOrDefault(JSONArray())
                    for (i in 0 until arr.length()) {
                        val imdb = arr.optJSONObject(i)?.optJSONObject("movie")?.optJSONObject("ids")?.optString("imdb") ?: continue
                        if (imdb in movieIds) out += imdb
                    }
                    val pages = r.headers["x-pagination-page-count"]?.toIntOrNull() ?: 1
                    if (arr.length() == 0 || page >= pages) break
                    page++
                }
            }

            // Shows: just the ones in the library, with per-episode progress.
            val showIds = universe.filter { '/' in it }.map { SyncKey.parse(it).first }.toSet()
            for (imdb in showIds) {
                val r = get("/shows/$imdb/progress/watched?hidden=false&specials=true&count_specials=false")
                if (r.code == 404) continue
                val seasons = runCatching { JSONObject(r.body).optJSONArray("seasons") }.getOrNull() ?: continue
                for (si in 0 until seasons.length()) {
                    val season = seasons.optJSONObject(si) ?: continue
                    val sn = season.optInt("number", -1)
                    val eps = season.optJSONArray("episodes") ?: continue
                    for (ei in 0 until eps.length()) {
                        val e = eps.optJSONObject(ei) ?: continue
                        if (!e.optBoolean("completed")) continue
                        val key = SyncKey.episode(imdb, sn, e.optInt("number"))
                        if (key in universe) out += key
                    }
                }
            }
            return out
        }

        override suspend fun push(add: Set<String>, remove: Set<String>) {
            if (add.isNotEmpty()) call("POST", "/sync/history", Simkl.historyBody(add)).also { if (!it.ok) throw Http.HttpError(it.code, it.body) }
            if (add.isNotEmpty() && remove.isNotEmpty()) Thread.sleep(1100) // one write per second
            if (remove.isNotEmpty()) call("POST", "/sync/history/remove", Simkl.historyBody(remove)).also { if (!it.ok) throw Http.HttpError(it.code, it.body) }
            if (add.isNotEmpty() || remove.isNotEmpty()) {
                activity = runCatching { JSONObject(get("/sync/last_activities").body).optString("all") }.getOrNull() ?: activity
            }
        }
    }
}
