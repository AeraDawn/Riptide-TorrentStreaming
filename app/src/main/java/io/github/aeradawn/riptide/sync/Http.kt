package io.github.aeradawn.riptide.sync

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A tiny HTTP helper for the sync services (JSON in, JSON/text out). */
internal object Http {
    class Response(val code: Int, val raw: ByteArray, val headers: Map<String, String>) {
        val body: String by lazy { raw.decodeToString() }
        val ok get() = code in 200..299
    }

    class HttpError(val code: Int, val body: String) : IOException("HTTP $code${body.take(160).let { if (it.isBlank()) "" else ": $it" }}")

    fun request(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        contentType: String? = null,
    ): Response {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = if (method == "PATCH") "POST" else method
            if (method == "PATCH") c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.doOutput = true
                contentType?.let { c.setRequestProperty("Content-Type", it) }
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            val data = (if (code in 200..399) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
            val h = c.headerFields.filterKeys { it != null }.mapKeys { it.key.lowercase() }.mapValues { it.value.firstOrNull().orEmpty() }
            return Response(code, data, h)
        } finally {
            c.disconnect()
        }
    }

    fun form(vararg pairs: Pair<String, String>): ByteArray =
        pairs.joinToString("&") { (k, v) -> URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8") }.toByteArray()

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
