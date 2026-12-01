package io.github.h4ndbask3t.healthconnectbridge

/**
 * Build-time configuration comes from BuildConfig (see android/bridge.example.properties); nothing
 * personal is hard-coded in the source.
 */
object Config {
    /** Default OneDrive folder (personal OneDrive, path relative to the drive root). */
    val INBOX_PATH: String = BuildConfig.DEFAULT_ONEDRIVE_PATH
    /** Default Google Drive folder (path from "My Drive"), or "id:<folderId>" / a folder link. */
    val GDRIVE_INBOX_PATH: String = BuildConfig.DEFAULT_GDRIVE_FOLDER
    /** Default Dropbox folder (Full Dropbox access app, path from the Dropbox root). */
    val DROPBOX_INBOX_PATH: String = BuildConfig.DEFAULT_DROPBOX_PATH
    /** Read-only. The phone never writes or moves files in any source; processed state is kept locally. */
    val GRAPH_SCOPES = listOf("Files.Read")
    const val GRAPH = "https://graph.microsoft.com/v1.0"
    /** Read-only Drive scope; drive.file can't see files another client (the AI agent) created. */
    const val GDRIVE_SCOPE = "https://www.googleapis.com/auth/drive.readonly"
    const val DROPBOX_SCOPES = "files.metadata.read files.content.read"
    const val WORK_NAME = "hcbridge-sync"
    val INTERVAL_CHOICES_HOURS = listOf(1L, 2L, 6L)
    const val DEFAULT_INTERVAL_HOURS = 2L
    /** Ignore inbox files for dates older than this (keeps re-scans cheap and avoids rewriting history). */
    const val MAX_AGE_DAYS = 45L
    /** Web URL source: how many recent days a {date} URL template is fetched for (today, yesterday, ...). */
    const val URL_TEMPLATE_DAYS = 3

    val RECORD_ID_PREFIX: String = BuildConfig.RECORD_ID_PREFIX
    val LINK_SCHEME: String = BuildConfig.LINK_SCHEME

    private val GUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    /** Entra Application (client) IDs are GUIDs. */
    fun isValidClientId(id: String?): Boolean = id != null && GUID.matches(id.trim())
}
