package io.github.h4ndbask3t.healthconnectbridge

/**
 * Where day files can come from. Declaration order = tie-break priority in [Inbox.pickLatest]
 * (new sources are appended so existing installs keep their tie-break order).
 */
enum class SourceId(val key: String, val label: String, val needsNetwork: Boolean) {
    ONEDRIVE("onedrive", "OneDrive", true),
    GDRIVE("gdrive", "Google Drive", true),
    LOCAL("local", "Local folder", false),
    DROPBOX("dropbox", "Dropbox", true),
    URL("url", "Web URL", true);

    companion object { fun of(key: String): SourceId? = entries.firstOrNull { it.key == key.trim() } }
}

/** Pure source-selection and path rules (unit tested; Prefs just stores the strings). */
object SourceConfig {
    /** Never-configured installs start with OneDrive selected (it still needs sign-in before it does anything). */
    val DEFAULT_ACTIVE: Set<SourceId> = setOf(SourceId.ONEDRIVE)

    /** null (never saved) -> default; "" -> nothing active; unknown keys ignored. */
    fun parseActive(stored: String?): Set<SourceId> =
        if (stored == null) DEFAULT_ACTIVE
        else stored.split(',').mapNotNull { SourceId.of(it) }.toSortedSet(compareBy { it.ordinal })

    fun encodeActive(active: Set<SourceId>): String = active.sortedBy { it.ordinal }.joinToString(",") { it.key }

    /** Single mode (default): turning one on turns the others off. Multiple mode: independent toggles. */
    fun toggle(active: Set<SourceId>, id: SourceId, on: Boolean, multiple: Boolean): Set<SourceId> = when {
        !on -> active - id
        multiple -> active + id
        else -> setOf(id)
    }

    /** Leaving multiple mode keeps only the highest-priority active source. */
    fun applyMultiple(active: Set<SourceId>, multiple: Boolean): Set<SourceId> =
        if (multiple || active.size <= 1) active else setOf(active.minBy { it.ordinal })

    fun needsNetwork(active: Set<SourceId>) = active.any { it.needsNetwork }

    /** "/Apps//HealthBridge\\inbox/ " -> "Apps/HealthBridge/inbox"; blank -> [default]. */
    fun normalizePath(raw: String?, default: String): String {
        val s = raw.orEmpty().replace('\\', '/').split('/').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/")
        return s.ifEmpty { default }
    }

    /** Dropbox paths are absolute and lower-case-insensitive: "HealthBridge/inbox" -> "/HealthBridge/inbox"; root = "". */
    fun normalizeDropboxPath(raw: String?, default: String): String {
        val s = normalizePath(raw, default.trim('/'))
        return if (s.isEmpty()) "" else "/$s"
    }

    fun segments(path: String): List<String> = normalizePath(path, "").split('/').filter { it.isNotEmpty() }
}
