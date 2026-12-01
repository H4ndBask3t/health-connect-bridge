package io.github.h4ndbask3t.healthconnectbridge

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** How programmatic imports (the IMPORT intent from other apps) are handled. Share sheet / links are user-driven. */
enum class ImportPolicy(val key: String) { ASK("ask"), ALLOW("allow"), BLOCK("block");
    companion object { fun of(k: String?) = entries.firstOrNull { it.key == k } ?: ASK }
}

object Prefs {
    private const val FILE = "hcbridge"
    const val URL_BEARER = "url_bearer"      // SecureStore key, never stored in plain prefs
    @Volatile private var migrated = false

    /**
     * Settings file. If this build is configured with bridge.legacy.prefsName (an older build of a fork
     * used a different file), everything is copied over once so an upgrade keeps all settings.
     */
    private fun p(c: Context): SharedPreferences {
        val prefs = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!migrated) synchronized(this) {
            if (!migrated) { migrateLegacy(c, prefs); migrated = true }
        }
        return prefs
    }

    private fun migrateLegacy(c: Context, prefs: SharedPreferences) {
        val legacy = BuildConfig.LEGACY_PREFS_NAME
        if (legacy.isEmpty() || legacy == FILE || prefs.getBoolean("_migrated", false)) return
        val old = c.applicationContext.getSharedPreferences(legacy, Context.MODE_PRIVATE)
        val e = prefs.edit()
        for ((k, v) in old.all) when (v) {
            is Boolean -> e.putBoolean(k, v); is Long -> e.putLong(k, v); is Int -> e.putInt(k, v)
            is Float -> e.putFloat(k, v); is String -> e.putString(k, v)
            is Set<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
        }
        e.putBoolean("_migrated", true).commit()
    }

    /** Share sheet / links: default OFF = one tap writes immediately. ON = confirm dialog first. */
    fun reviewFirst(c: Context): Boolean = p(c).getBoolean("review_first", false)
    fun setReviewFirst(c: Context, v: Boolean) = p(c).edit().putBoolean("review_first", v).apply()

    fun importPolicy(c: Context): ImportPolicy = ImportPolicy.of(p(c).getString("import_policy", null))
    fun setImportPolicy(c: Context, v: ImportPolicy) = p(c).edit().putString("import_policy", v.key).apply()

    fun intervalHours(c: Context): Long = p(c).getLong("interval_h", Config.DEFAULT_INTERVAL_HOURS)
    fun setIntervalHours(c: Context, h: Long) = p(c).edit().putLong("interval_h", h).apply()

    // ---- Inbox sources ----
    fun activeSources(c: Context): Set<SourceId> = SourceConfig.parseActive(p(c).getString("sources", null))
    fun setActiveSources(c: Context, s: Set<SourceId>) = p(c).edit().putString("sources", SourceConfig.encodeActive(s)).apply()
    fun multipleSources(c: Context): Boolean = p(c).getBoolean("multi_sources", false)
    fun setMultipleSources(c: Context, v: Boolean) = p(c).edit().putBoolean("multi_sources", v).apply()

    fun oneDrivePath(c: Context): String = SourceConfig.normalizePath(p(c).getString("od_path", null), Config.INBOX_PATH)
    fun setOneDrivePath(c: Context, v: String?) = p(c).edit().putString("od_path", SourceConfig.normalizePath(v, Config.INBOX_PATH)).apply()
    fun driveFolder(c: Context): String = p(c).getString("gd_path", null)?.trim()?.ifEmpty { null } ?: Config.GDRIVE_INBOX_PATH
    fun setDriveFolder(c: Context, v: String?) {
        val t = v?.trim().orEmpty()
        val s = if (t.startsWith("id:") || t.startsWith("http")) t else SourceConfig.normalizePath(t, Config.GDRIVE_INBOX_PATH)
        p(c).edit().putString("gd_path", s).apply()
    }
    fun googleAccount(c: Context): String? = p(c).getString("gd_account", null)
    fun setGoogleAccount(c: Context, v: String?) = p(c).edit().putString("gd_account", v).apply()
    fun localTree(c: Context): String? = p(c).getString("local_tree", null)
    fun setLocalTree(c: Context, v: String?) = p(c).edit().putString("local_tree", v).apply()

    fun dropboxPath(c: Context): String = SourceConfig.normalizeDropboxPath(p(c).getString("db_path", null), Config.DROPBOX_INBOX_PATH)
    fun setDropboxPath(c: Context, v: String?) = p(c).edit().putString("db_path", SourceConfig.normalizeDropboxPath(v, Config.DROPBOX_INBOX_PATH)).apply()
    /** PKCE verifier + state of an in-progress Dropbox sign-in (single use, cleared on return). */
    fun dropboxPending(c: Context): Pair<String?, String?> = p(c).getString("db_verifier", null) to p(c).getString("db_state", null)
    fun setDropboxPending(c: Context, verifier: String?, state: String?) =
        p(c).edit().putString("db_verifier", verifier).putString("db_state", state).commit()

    fun webUrl(c: Context): String? = p(c).getString("web_url", null)
    fun setWebUrl(c: Context, v: String?) = p(c).edit().putString("web_url", v?.trim()?.ifEmpty { null }).apply()

    /** "<source>/<file name>" -> eTag already processed (so unchanged files aren't downloaded again). */
    fun seenETags(c: Context): Map<String, String> = readMap(c, "seen_etags2")
    fun markSeen(c: Context, entries: Map<String, String>, today: java.time.LocalDate) =
        writeMap(c, "seen_etags2", Inbox.pruneSeen(seenETags(c) + entries, today))

    /** date -> highest version written (guards against an older file overwriting a newer write from any source or import). */
    fun writtenVersion(c: Context, date: String): Long = p(c).getLong("ver_$date", Long.MIN_VALUE)
    fun setWrittenVersion(c: Context, date: String, v: Long) = p(c).edit().putLong("ver_$date", v).apply()

    fun clientId(c: Context): String? = p(c).getString("client_id", null)
    fun setClientId(c: Context, id: String?) = p(c).edit().putString("client_id", id).apply()

    fun lastStatus(c: Context): String = p(c).getString("last_status", "Never synced") ?: "Never synced"
    fun setLastStatus(c: Context, s: String) = p(c).edit().putString("last_status", s).apply()

    /** Last import/validation problems (shown on the setup screen until the next clean sync/import). */
    fun lastProblems(c: Context): String? = p(c).getString("last_problems", null)
    fun setLastProblems(c: Context, s: String?) = p(c).edit().putString("last_problems", s).apply()

    private fun readMap(c: Context, key: String): Map<String, String> {
        val o = JSONObject(p(c).getString(key, "{}") ?: "{}")
        return o.keys().asSequence().associateWith { o.getString(it) }
    }
    private fun writeMap(c: Context, key: String, m: Map<String, String>) =
        p(c).edit().putString(key, JSONObject(m).toString()).apply()
}
