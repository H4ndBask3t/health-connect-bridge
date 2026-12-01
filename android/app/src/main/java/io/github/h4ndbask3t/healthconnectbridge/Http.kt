package io.github.h4ndbask3t.healthconnectbridge

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Non-2xx HTTP response. 401/403 = auth problem, no retry. The body excerpt never contains our tokens. */
class HttpError(val code: Int, msg: String) : IOException("HTTP $code: $msg") {
    val isAuth: Boolean get() = code == 401 || code == 403
}

class HttpResponse(val code: Int, val body: String, val headers: Map<String, String>) {
    fun header(name: String): String? = headers[name.lowercase()]
}

/** Tiny HTTP helper (HttpURLConnection, no extra deps). Call off the main thread. */
object Http {
    const val MAX_BODY = 1 shl 20   // payloads are small; refuse anything over 1 MB

    fun get(url: String, bearer: String?): String =
        request("GET", url, headers = bearer?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()).body

    /**
     * One request. Throws [HttpError] for non-2xx (except codes in [okCodes]). Redirects are followed only
     * within https (HttpURLConnection never follows https -> http). Response bodies are capped at 1 MB.
     */
    fun request(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        okCodes: Set<Int> = emptySet(),
        followRedirects: Boolean = true,
    ): HttpResponse {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.requestMethod = method
        c.instanceFollowRedirects = followRedirects
        if ("Accept" !in headers) c.setRequestProperty("Accept", "application/json")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        try {
            if (body != null) {
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            val hdrs = c.headerFields.filterKeys { it != null }.mapKeys { it.key.lowercase() }.mapValues { it.value.firstOrNull().orEmpty() }
            if (code !in 200..299 && code !in okCodes) {
                val err = c.errorStream?.let { readCapped(it) }.orEmpty().take(300)
                throw HttpError(code, err)
            }
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.let { readCapped(it) }.orEmpty()
            return HttpResponse(code, text, hdrs)
        } finally { c.disconnect() }
    }

    fun readCapped(input: InputStream, max: Int = MAX_BODY): String = input.use { s ->
        val buf = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val n = s.read(chunk); if (n < 0) break
            buf.write(chunk, 0, n)
            if (buf.size() > max) throw IOException("Response larger than ${max / 1024} KB")
        }
        buf.toString("UTF-8")
    }
}
