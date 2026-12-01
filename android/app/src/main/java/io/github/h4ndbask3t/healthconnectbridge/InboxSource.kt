package io.github.h4ndbask3t.healthconnectbridge

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException

/** Source isn't usable right now (not signed in, no folder chosen…). Reported in status; no retry. */
class SourceNotReady(msg: String) : Exception(msg)

/**
 * Where YYYY-MM-DD.json day files come from. Every source uses the same file naming and payload
 * format; the worker plans, parses, dedupes (highest "v" per date) and writes them the same way.
 * Implementations are blocking-safe suspend functions; call from a background coroutine.
 */
interface InboxSource {
    val id: SourceId
    /** All files directly in the inbox folder (no sub-folders). Missing folder = empty list. */
    suspend fun list(): List<InboxFile>
    /** UTF-8 content of one listed file. */
    suspend fun read(f: InboxFile): String
}

object Sources {
    fun create(ctx: Context, id: SourceId): InboxSource = when (id) {
        SourceId.ONEDRIVE -> OneDriveSource(ctx.applicationContext)
        SourceId.GDRIVE -> GoogleDriveSource(ctx.applicationContext)
        SourceId.LOCAL -> LocalFolderSource(ctx.applicationContext)
        SourceId.DROPBOX -> DropboxSource(ctx.applicationContext)
        SourceId.URL -> WebUrlSource(ctx.applicationContext)
    }
}

/** Personal OneDrive via MSAL (consumers) + Microsoft Graph, Files.Read. */
class OneDriveSource(private val ctx: Context) : InboxSource {
    override val id = SourceId.ONEDRIVE
    private var graph: Graph? = null
    private val path get() = Prefs.oneDrivePath(ctx)

    private suspend fun g(): Graph = graph ?: run {
        if (!Auth.hasClientId(ctx)) throw SourceNotReady("enter the Entra client ID in the app")
        val token = try { Auth.silentToken(ctx) } catch (e: Exception) {
            throw IOException("sign-in error: ${e.message}", e)    // transient (network / MSAL), retry
        } ?: throw SourceNotReady("Microsoft sign-in needed. Open the app.")
        Graph(token).also { graph = it }
    }

    override suspend fun list() = g().listInbox(path)
    override suspend fun read(f: InboxFile) = g().download(f, path)
}

/** Google Drive (My Drive path, or a folder ID / link) via AuthorizationClient + Drive REST v3. */
class GoogleDriveSource(private val ctx: Context) : InboxSource {
    override val id = SourceId.GDRIVE
    private var token: String? = null

    private suspend fun tok(): String = token ?: run {
        if (Prefs.googleAccount(ctx) == null) throw SourceNotReady("connect Google Drive in the app")
        val t = try { GoogleAuth.silentToken(ctx) } catch (e: Exception) {
            throw IOException("Google authorization error: ${e.message}", e)
        } ?: throw SourceNotReady("Google sign-in needed. Open the app.")
        t.also { token = it }
    }

    /** One retry with a fresh token if Drive says 401 (expired token still cached by Play services). */
    private suspend fun <T> call(block: (Drive) -> T): T {
        val t = tok()
        return try { block(Drive(t)) } catch (e: HttpError) {
            if (e.code != 401) throw e
            GoogleAuth.clearToken(ctx, t); token = null
            block(Drive(tok()))
        }
    }

    override suspend fun list(): List<InboxFile> = call { d ->
        val folder = d.resolveFolder(Prefs.driveFolder(ctx)) ?: return@call emptyList()
        d.listFolder(folder)
    }
    override suspend fun read(f: InboxFile) = call { it.download(f) }
}

/**
 * Any folder the user picked with the system folder picker (Storage Access Framework, persisted
 * read permission): phone storage, Download/…, an SD card, or a folder kept in sync by
 * Syncthing / FolderSync / Autosync / a cloud app's "offline folder" feature. No network needed.
 */
class LocalFolderSource(private val ctx: Context) : InboxSource {
    override val id = SourceId.LOCAL

    private fun tree(): Uri {
        val s = Prefs.localTree(ctx) ?: throw SourceNotReady("choose a folder in the app")
        val uri = Uri.parse(s)
        val ok = ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        if (!ok) throw SourceNotReady("folder access was lost; choose the folder again")
        return uri
    }

    override suspend fun list(): List<InboxFile> {
        val t = tree()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(t, DocumentsContract.getTreeDocumentId(t))
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val out = ArrayList<InboxFile>()
        val cursor = try { ctx.contentResolver.query(children, cols, null, null, null) } catch (e: SecurityException) {
            throw SourceNotReady("folder access was lost; choose the folder again")
        } ?: throw IOException("Folder provider returned nothing")
        cursor.use { c ->
            while (c.moveToNext()) {
                val mime = c.getString(2).orEmpty()
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val lm = if (c.isNull(3)) 0L else c.getLong(3)
                val size = if (c.isNull(4)) -1L else c.getLong(4)
                out += InboxFile(
                    name = c.getString(1) ?: continue, eTag = "$lm:$size",
                    lastModifiedEpochSec = lm / 1000, downloadUrl = null, ref = c.getString(0),
                )
            }
        }
        return out
    }

    override suspend fun read(f: InboxFile): String {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree(), requireNotNull(f.ref))
        val stream = ctx.contentResolver.openInputStream(doc) ?: throw IOException("Can't open ${f.name}")
        return try { Http.readCapped(stream) } catch (e: IOException) {
            throw ValidationException(listOf("${f.name} is larger than 1 MB"))
        }
    }
}

/** Dropbox (Full Dropbox app, read-only scopes) via OAuth PKCE + Dropbox API v2. */
class DropboxSource(private val ctx: Context) : InboxSource {
    override val id = SourceId.DROPBOX
    private var client: Dropbox? = null

    private suspend fun d(): Dropbox = client ?: run {
        if (!DropboxAuth.isConfigured()) throw SourceNotReady("Dropbox isn't configured in this build")
        if (!DropboxAuth.isConnected(ctx)) throw SourceNotReady("connect Dropbox in the app")
        val t = try { DropboxAuth.accessToken(ctx) } catch (e: Exception) {
            throw IOException("Dropbox token error: ${e.message}", e)
        } ?: throw SourceNotReady("Dropbox access was revoked. Connect again in the app.")
        Dropbox(t).also { client = it }
    }

    private suspend fun <T> call(block: (Dropbox) -> T): T = try { block(d()) } catch (e: HttpError) {
        if (e.code != 401) throw e
        DropboxAuth.invalidate(); client = null      // expired access token: refresh once
        block(d())
    }

    override suspend fun list() = call { it.listFolder(Prefs.dropboxPath(ctx)) }
    override suspend fun read(f: InboxFile) = call { it.download(f) }
}

/**
 * Any HTTPS URL (your own server, a serverless function, a raw file in a private Git repo, an
 * automation webhook...). Optional bearer token from [SecureStore]; it is never sent across a redirect.
 */
class WebUrlSource(private val ctx: Context) : InboxSource {
    override val id = SourceId.URL
    private val cache = HashMap<String, String>()

    override suspend fun list(): List<InboxFile> {
        val url = Prefs.webUrl(ctx) ?: throw SourceNotReady("enter a URL in the app")
        WebUrl.problem(url)?.let { throw SourceNotReady("URL refused: $it") }
        val bearer = SecureStore.get(ctx, Prefs.URL_BEARER)
        val headers = buildMap {
            put("Accept", "application/json")
            bearer?.let { put("Authorization", "Bearer $it") }
        }
        val out = ArrayList<InboxFile>()
        cache.clear()
        for ((date, target) in WebUrl.targets(url, java.time.LocalDate.now())) {
            val r = Http.request("GET", target, headers, okCodes = setOf(404), followRedirects = bearer == null)
            if (r.code == 404) { if (date != null) continue else throw HttpError(404, "URL not found") }
            if (r.code in 300..399) throw HttpError(r.code, "redirects are not followed when a bearer token is set")
            val lm = WebUrl.lastModified(r.header("Last-Modified")) ?: (System.currentTimeMillis() / 1000)
            for ((f, json) in WebUrl.split(r.body, date, lm)) { cache[f.name] = json; out += f }
        }
        return out
    }

    override suspend fun read(f: InboxFile): String = cache[f.name] ?: throw IOException("${f.name} not in the last response")
}
