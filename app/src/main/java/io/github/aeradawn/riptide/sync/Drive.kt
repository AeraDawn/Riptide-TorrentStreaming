package io.github.aeradawn.riptide.sync

import android.app.PendingIntent
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google Drive's hidden app folder: a small "watched.json" only this app can see, shared by
 * every device signed into the same Google account. Also carries resume positions.
 */
internal object Drive {
    private const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    private const val FILE = "watched.json"

    private fun request() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    /** Starts sign-in. Returns a consent screen to show, or null if access is already granted. */
    suspend fun authorize(context: Context): PendingIntent? {
        val r = Identity.getAuthorizationClient(context).authorize(request()).await()
        if (r.hasResolution()) return r.pendingIntent
        SyncStore.put("drive.signedIn", "1")
        return null
    }

    fun handleConsent(context: Context, data: android.content.Intent?): Boolean {
        val r: AuthorizationResult = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
        val ok = r.accessToken != null
        if (ok) SyncStore.put("drive.signedIn", "1")
        return ok
    }

    internal suspend fun token(): String = token(io.github.aeradawn.riptide.Platform.context)

    internal suspend fun token(context: Context): String {
        val r = Identity.getAuthorizationClient(context).authorize(request()).await()
        if (r.hasResolution()) throw SignInNeeded("Sign in to Google Drive again")
        return r.accessToken ?: throw SignInNeeded("Sign in to Google Drive again")
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { c.resume(it) }
        addOnFailureListener { c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }

    class RemoteImpl(private val context: Context = io.github.aeradawn.riptide.Platform.context) : Remote {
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
            auth = token(context)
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

/** Public entry points for the sign-in screen. */
object DriveAccess {
    suspend fun authorize(context: Context): PendingIntent? = Drive.authorize(context)
    fun handleConsent(context: Context, data: android.content.Intent?): Boolean = Drive.handleConsent(context, data)
}
