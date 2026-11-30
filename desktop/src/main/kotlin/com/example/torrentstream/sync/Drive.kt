package com.example.torrentstream.sync

import com.example.torrentstream.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Google Drive's hidden app folder: a small "watched.json" only this app can see, shared by
 * every device signed into the same Google account. Also carries resume positions.
 *
 * On Windows, sign-in uses Google's desktop flow: the browser opens Google's consent page and
 * hands the result back to this app on a local port. It needs a "Desktop app" OAuth client.
 */
internal object Drive {
    private const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    private const val FILE = "watched.json"

    val clientId get() = SyncStore.get("drive.clientId").trim()
    val clientSecret get() = SyncStore.get("drive.clientSecret").trim()

    /** Opens the browser for consent and waits (up to 5 minutes) for Google to send us back. */
    suspend fun signIn() = withContext(Dispatchers.IO) {
        val verifier = ByteArray(48).also { SecureRandom().nextBytes(it) }.let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val state = ByteArray(12).also { SecureRandom().nextBytes(it) }.let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 300_000
            val redirect = "http://127.0.0.1:${server.localPort}"
            val url = "https://accounts.google.com/o/oauth2/v2/auth?" + listOf(
                "client_id" to clientId, "redirect_uri" to redirect, "response_type" to "code", "scope" to SCOPE,
                "code_challenge" to challenge, "code_challenge_method" to "S256", "access_type" to "offline",
                "prompt" to "consent", "state" to state,
            ).joinToString("&") { (k, v) -> "$k=${Http.enc(v)}" }
            Platform.openUrl(url)
            val code = server.accept().use { sock ->
                val line = sock.getInputStream().bufferedReader().readLine().orEmpty()
                val query = line.split(' ').getOrNull(1)?.substringAfter('?', "").orEmpty()
                val params = query.split('&').filter { '=' in it }.associate {
                    it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
                }
                val ok = params["state"] == state && params["code"] != null
                val page = if (ok) "<h2>Signed in to Google Drive.</h2><p>You can close this tab and go back to TorrentStream.</p>"
                else "<h2>Sign-in didn't complete.</h2><p>${params["error"] ?: "Please try again."}</p>"
                val body = "<html><body style='font-family:Segoe UI,sans-serif;background:#09090F;color:#fff;padding:48px'>$page</body></html>".toByteArray()
                sock.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    write(body); flush()
                }
                if (!ok) throw IllegalStateException(params["error"]?.let { "Google sign-in failed: $it" } ?: "Google sign-in didn't complete.")
                params.getValue("code")
            }
            val r = Http.request("POST", "https://oauth2.googleapis.com/token", body = Http.form(
                "code" to code, "client_id" to clientId, "client_secret" to clientSecret,
                "redirect_uri" to redirect, "grant_type" to "authorization_code", "code_verifier" to verifier,
            ), contentType = "application/x-www-form-urlencoded")
            if (!r.ok) throw IllegalStateException("Google didn't accept the sign-in: " + (runCatching { JSONObject(r.body).optString("error_description") }.getOrNull() ?: r.code))
            saveTokens(JSONObject(r.body))
            SyncStore.put("drive.signedIn", "1")
        }
    }

    private fun saveTokens(j: JSONObject) {
        SyncStore.put("drive.token", j.getString("access_token"))
        j.optString("refresh_token").takeIf { it.isNotBlank() }?.let { SyncStore.put("drive.refresh", it) }
        SyncStore.putLong("drive.expires", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000)
    }

    internal fun token(): String {
        if (SyncStore.get("drive.token").isBlank()) throw SignInNeeded("Sign in to Google Drive again")
        if (SyncStore.getLong("drive.expires") - System.currentTimeMillis() < 120_000) {
            val rt = SyncStore.get("drive.refresh").ifBlank { throw SignInNeeded("Sign in to Google Drive again") }
            val r = Http.request("POST", "https://oauth2.googleapis.com/token", body = Http.form(
                "client_id" to clientId, "client_secret" to clientSecret, "refresh_token" to rt, "grant_type" to "refresh_token",
            ), contentType = "application/x-www-form-urlencoded")
            if (r.code in 400..401) throw SignInNeeded("Sign in to Google Drive again")
            if (!r.ok) throw Http.HttpError(r.code, r.body)
            saveTokens(JSONObject(r.body))
        }
        return SyncStore.get("drive.token")
    }

    class RemoteImpl : Remote {
        private var auth = ""
        private var fileId: String? = null
        private var doc = JSONObject()
        private var dirty = false

        private fun items(): JSONObject = doc.optJSONObject("items") ?: JSONObject().also { doc.put("items", it) }
        private fun headers() = mapOf("Authorization" to "Bearer $auth")

        private fun check(r: Http.Response): Http.Response {
            if (r.code == 401) throw SignInNeeded("Sign in to Google Drive again")
            if (r.code == 403 && ("accessNotConfigured" in r.body || "SERVICE_DISABLED" in r.body))
                throw IllegalStateException("Turn on the Google Drive API for your Google Cloud project, then try again.")
            if (!r.ok) throw Http.HttpError(r.code, r.body)
            return r
        }

        override suspend fun fetchWatched(universe: Set<String>, allowCached: Boolean): Set<String> {
            auth = token()
            val q = Http.enc("name = '$FILE'")
            val listUrl = "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&q=$q&fields=" + Http.enc("files(id,modifiedTime)")
            val list = JSONObject(check(Http.request("GET", listUrl, headers())).body)
            fileId = list.optJSONArray("files")?.optJSONObject(0)?.optString("id")
            doc = fileId?.let { id ->
                runCatching { JSONObject(check(Http.request("GET", "https://www.googleapis.com/drive/v3/files/$id?alt=media", headers())).body) }
                    .getOrDefault(JSONObject())
            } ?: JSONObject().also { dirty = true }
            val it = items()
            return universe.filter { k -> it.optJSONObject(k)?.optBoolean("w") == true }.toSet()
        }

        override suspend fun push(add: Set<String>, remove: Set<String>) {
            val now = System.currentTimeMillis()
            val it = items()
            for (k in add) it.put(k, (it.optJSONObject(k) ?: JSONObject()).put("w", true).put("p", 0).put("t", now))
            for (k in remove) it.put(k, (it.optJSONObject(k) ?: JSONObject()).put("w", false).put("t", now))
            if (add.isNotEmpty() || remove.isNotEmpty()) dirty = true
        }

        override suspend fun syncProgress(local: Map<String, Progress>): Map<String, Progress> {
            val it = items()
            val newer = HashMap<String, Progress>()
            val keys = it.keys().asSequence().toList()
            for ((k, p) in local) {
                val r = it.optJSONObject(k)
                val rt = r?.optLong("pt") ?: 0
                if (p.at > rt) {
                    it.put(k, (r ?: JSONObject()).put("p", p.positionMs).put("d", p.durationMs).put("pt", p.at))
                    dirty = true
                }
            }
            for (k in keys) {
                val r = it.optJSONObject(k) ?: continue
                val rt = r.optLong("pt")
                if (rt > (local[k]?.at ?: 0) && r.optLong("p") > 0) newer[k] = Progress(r.optLong("p"), r.optLong("d"), rt)
            }
            return newer
        }

        override suspend fun finish() {
            if (!dirty) return
            doc.put("version", 1).put("updated", System.currentTimeMillis())
            val bytes = doc.toString().toByteArray()
            val id = fileId
            if (id == null) {
                val boundary = "ts" + System.nanoTime()
                val meta = JSONObject().put("name", FILE).put("parents", org.json.JSONArray().put("appDataFolder"))
                val body = ("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n" +
                    "--$boundary\r\nContent-Type: application/json\r\n\r\n").toByteArray() + bytes + "\r\n--$boundary--\r\n".toByteArray()
                check(Http.request("POST", "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart",
                    headers(), body, "multipart/related; boundary=$boundary"))
            } else {
                check(Http.request("PATCH", "https://www.googleapis.com/upload/drive/v3/files/$id?uploadType=media",
                    headers(), bytes, "application/json"))
            }
            dirty = false
        }
    }
}
}
