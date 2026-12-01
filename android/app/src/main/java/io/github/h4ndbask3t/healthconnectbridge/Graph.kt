package io.github.h4ndbask3t.healthconnectbridge

import org.json.JSONObject
import java.net.URLEncoder
import java.time.OffsetDateTime

/** Minimal Microsoft Graph client for the OneDrive inbox. Call off the main thread. */
class Graph(private val token: String) {

    /** Lists the inbox folder ([path] relative to the drive root). A missing folder is treated as empty. */
    fun listInbox(path: String = Config.INBOX_PATH): List<InboxFile> {
        var url: String? = "${Config.GRAPH}/me/drive/root:/${encPath(path)}:/children?\$top=200"
        val out = ArrayList<InboxFile>()
        while (url != null) {
            val body = try { Http.get(url, token) } catch (e: HttpError) {
                if (e.code == 404) return emptyList() else throw e
            }
            val page = parseChildren(body)
            out += page.first
            url = page.second
        }
        return out
    }

    /** Downloads a small JSON file. Pre-authenticated downloadUrl must NOT get the bearer header. */
    fun download(f: InboxFile, path: String = Config.INBOX_PATH): String =
        f.downloadUrl?.let { Http.get(it, bearer = null) }
            ?: Http.get("${Config.GRAPH}/me/drive/root:/${encPath("$path/${f.name}")}:/content", token)

    companion object {
        fun encPath(path: String): String =
            path.split('/').filter { it.isNotEmpty() }
                .joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

        /** Parses one page of a driveItem children listing: files only (sub-folders skipped) + nextLink. */
        fun parseChildren(body: String): Pair<List<InboxFile>, String?> {
            val o = JSONObject(body)
            val arr = o.getJSONArray("value")
            val out = ArrayList<InboxFile>()
            for (i in 0 until arr.length()) {
                val it = arr.getJSONObject(i)
                if (!it.has("file")) continue
                out += InboxFile(
                    name = it.getString("name"),
                    eTag = it.optString("eTag", it.optString("lastModifiedDateTime")),
                    lastModifiedEpochSec = OffsetDateTime.parse(it.getString("lastModifiedDateTime")).toEpochSecond(),
                    downloadUrl = it.optString("@microsoft.graph.downloadUrl").ifEmpty { null },
                    ref = it.optString("id").ifEmpty { null },
                )
            }
            return out to o.optString("@odata.nextLink").ifEmpty { null }
        }
    }
}
