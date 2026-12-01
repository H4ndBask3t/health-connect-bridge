package io.github.h4ndbask3t.healthconnectbridge

/**
 * Pure intent parsing for imports (unit-tested; no android.* types). Every input is treated as
 * untrusted: size-capped, content:// only for URIs, then fully validated by [Payload].
 *
 * Public intent API (see docs/intent-api.md):
 *   action  <applicationId>.action.IMPORT
 *   extras  "json" (String: a day, a bundle, a link, or base64url)  or  android.intent.extra.TEXT
 *   or data / android.intent.extra.STREAM = a content:// URI the caller granted read access to
 *   result  (startActivityForResult) RESULT_OK/RESULT_CANCELED + extras "status", "message", "written"
 */
object ImportRequest {
    const val ACTION_SUFFIX = ".action.IMPORT"
    const val EXTRA_JSON = "json"
    const val EXTRA_TEXT = "android.intent.extra.TEXT"
    const val ACTION_VIEW = "android.intent.action.VIEW"
    const val ACTION_SEND = "android.intent.action.SEND"
    const val RESULT_STATUS = "status"
    const val RESULT_MESSAGE = "message"
    const val RESULT_WRITTEN = "written"

    /** Where an import came from. API imports are programmatic (another app) and follow [ImportPolicy]. */
    enum class Origin { LINK, SHARE, API }

    data class Parsed(val origin: Origin, val text: String)

    fun importAction(packageName: String) = packageName + ACTION_SUFFIX

    /**
     * @param streamUri android.intent.extra.STREAM as a string (if any)
     * @param readUri reads a content:// URI (capped at 1 MB by the caller); only called for content URIs
     */
    fun extract(
        packageName: String,
        action: String?,
        dataString: String?,
        extras: Map<String, String?>,
        streamUri: String?,
        readUri: (String) -> String,
    ): Parsed {
        fun content(uri: String): String {
            if (!uri.startsWith("content://")) throw ValidationException(listOf("only content:// URIs are accepted (got ${uri.substringBefore(':')}://)"))
            return readUri(uri)
        }
        val parsed = when (action) {
            ACTION_VIEW -> Parsed(Origin.LINK, dataString ?: throw ValidationException(listOf("link has no data")))
            ACTION_SEND -> Parsed(Origin.SHARE, extras[EXTRA_TEXT]?.takeIf { it.isNotBlank() }
                ?: streamUri?.let { content(it) } ?: throw ValidationException(listOf("nothing was shared")))
            importAction(packageName) -> Parsed(Origin.API, extras[EXTRA_JSON]?.takeIf { it.isNotBlank() }
                ?: extras[EXTRA_TEXT]?.takeIf { it.isNotBlank() }
                ?: dataString?.let { content(it) }
                ?: streamUri?.let { content(it) }
                ?: throw ValidationException(listOf("IMPORT needs a \"json\" extra, android.intent.extra.TEXT, or a content:// URI")))
            else -> throw ValidationException(listOf("unsupported action: $action"))
        }
        if (parsed.text.length > Http.MAX_BODY) throw ValidationException(listOf("import is larger than 1 MB"))
        return parsed
    }

    /** "2026-11-30: 5 meals · 1942 kcal" per day, for the confirm dialog and result messages. */
    fun summary(days: List<Day>): String = days.joinToString("\n") { d ->
        "${d.date}: ${d.meals.size} meal${if (d.meals.size == 1) "" else "s"} · ${d.meals.sumOf { it.kcal }.toLong()} kcal"
    }

    /** Days that are newer than what was written already (by version); the rest are reported as up to date. */
    fun newer(days: List<Day>, written: (String) -> Long): Pair<List<Day>, List<Day>> =
        days.partition { it.version > written(it.date.toString()) }
}
