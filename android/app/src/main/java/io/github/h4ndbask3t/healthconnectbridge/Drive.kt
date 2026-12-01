package io.github.h4ndbask3t.healthconnectbridge

import org.json.JSONObject
import java.net.URLEncoder
import java.time.OffsetDateTime

/**
 * Minimal Google Drive REST v3 client (plain HTTPS + OAuth bearer token; no google-api-client).
 * Scope: drive.readonly. Call off the main thread.
 */
class Drive(private val token: String) {

    /** Resolves the configured folder to a Drive folder ID, or null if it doesn't exist (= empty inbox). */
    fun resolveFolder(setting: String): String? {
        folderIdFromSetting(setting)?.let { return it }
        var parent = "root"
        for (seg in SourceConfig.segments(setting)) {
            val q = "name = '${escape(seg)}' and mimeType = '$FOLDER' and '${escape(parent)}' in parents and trashed = false"
            val body = Http.get("$API/files?q=${enc(q)}&fields=${enc("files(id,name)")}&orderBy=createdTime&pageSize=10&spaces=drive", token)
            parent = parseFirstId(body) ?: return null
        }
        return parent
    }

    fun listFolder(folderId: String): List<InboxFile> {
        val q = "'${escape(folderId)}' in parents and trashed = false and mimeType != '$FOLDER'"
        val out = ArrayList<InboxFile>()
        var pageToken: String? = null
        do {
            val url = "$API/files?q=${enc(q)}&fields=${enc(FIELDS)}&pageSize=200&supportsAllDrives=true&includeItemsFromAllDrives=true" +
                (pageToken?.let { "&pageToken=${enc(it)}" } ?: "")
            val page = parseFileList(Http.get(url, token))
            out += page.first
            pageToken = page.second
        } while (pageToken != null)
        return out
    }

    fun download(f: InboxFile): String =
        Http.get("$API/files/${enc(requireNotNull(f.ref) { "Drive file id missing" })}?alt=media&supportsAllDrives=true", token)

    /** Email of the signed-in Google account (for the settings screen). */
    fun userEmail(): String? = runCatching {
        JSONObject(Http.get("$API/about?fields=user(emailAddress)", token)).getJSONObject("user").optString("emailAddress").ifEmpty { null }
    }.getOrNull()

    companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val FOLDER = "application/vnd.google-apps.folder"
        const val FIELDS = "nextPageToken,files(id,name,mimeType,md5Checksum,version,modifiedTime,size)"
        private val ID_IN_URL = Regex("""/folders/([A-Za-z0-9_-]{10,})""")
        private val BARE_ID = Regex("""^id:\s*([A-Za-z0-9_-]{10,})$""")

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        /** Drive query string literal escaping: backslash and single quote. */
        fun escape(s: String) = s.replace("\\", "\\\\").replace("'", "\\'")

        /** "id:<folderId>" or a https://drive.google.com/drive/folders/<id> link selects a folder directly. */
        fun folderIdFromSetting(setting: String): String? {
            val s = setting.trim()
            BARE_ID.matchEntire(s)?.let { return it.groupValues[1] }
            if (s.startsWith("http")) ID_IN_URL.find(s)?.let { return it.groupValues[1] }
            return null
        }

        fun parseFirstId(body: String): String? {
            val files = JSONObject(body).optJSONArray("files") ?: return null
            return if (files.length() == 0) null else files.getJSONObject(0).getString("id")
        }

        /**
         * Parses a files.list page. Skips folders and Google Docs types (not downloadable as JSON).
         * eTag = Drive "version" (bumps on every change) + md5, so any overwrite is re-read.
         */
        fun parseFileList(body: String): Pair<List<InboxFile>, String?> {
            val o = JSONObject(body)
            val arr = o.optJSONArray("files")
            val out = ArrayList<InboxFile>()
            if (arr != null) for (i in 0 until arr.length()) {
                val f = arr.getJSONObject(i)
                val mime = f.optString("mimeType")
                if (mime == FOLDER || mime.startsWith("application/vnd.google-apps.")) continue
                val modified = f.optString("modifiedTime")
                out += InboxFile(
                    name = f.getString("name"),
                    eTag = "${f.optString("version", "?")}:${f.optString("md5Checksum", modified)}",
                    lastModifiedEpochSec = if (modified.isEmpty()) 0L else OffsetDateTime.parse(modified).toEpochSecond(),
                    downloadUrl = null,
                    ref = f.getString("id"),
                )
            }
            return out to o.optString("nextPageToken").ifEmpty { null }
        }
    }
}
