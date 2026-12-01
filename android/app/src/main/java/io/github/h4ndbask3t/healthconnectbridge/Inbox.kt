package io.github.h4ndbask3t.healthconnectbridge

import java.time.LocalDate

/** One file from an inbox listing (any source). Pure JVM, no Android or provider types. */
data class InboxFile(
    val name: String,
    /** Changes whenever the file content changes (OneDrive eTag, Drive version+md5, Dropbox rev, local mtime+size, URL hash). */
    val eTag: String,
    val lastModifiedEpochSec: Long,
    /** OneDrive pre-authenticated download URL (never sent a bearer token). */
    val downloadUrl: String?,
    /** Source-specific handle: OneDrive item id, Drive file id, Dropbox id, SAF document id, URL cache key. */
    val ref: String? = null,
)

/** A parsed day file and where it came from. */
data class Candidate(val source: SourceId, val file: InboxFile, val day: Day)

object Inbox {
    private val NAME = Regex("""^(\d{4}-\d{2}-\d{2})\.json$""")

    fun dateOf(name: String): LocalDate? =
        NAME.matchEntire(name)?.groupValues?.get(1)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /**
     * Files worth downloading: valid YYYY-MM-DD.json name, not older than [maxAgeDays], not in the
     * future by more than a day, and with an eTag we haven't processed. Oldest first.
     */
    fun plan(
        files: List<InboxFile>,
        seenETags: Map<String, String>,
        today: LocalDate,
        maxAgeDays: Long = Config.MAX_AGE_DAYS,
    ): List<InboxFile> = files
        .mapNotNull { f -> dateOf(f.name)?.let { it to f } }
        .filter { (d, f) ->
            !d.isBefore(today.minusDays(maxAgeDays)) && !d.isAfter(today.plusDays(1)) &&
                seenETags[f.name] != f.eTag
        }
        .sortedBy { it.first }
        .map { it.second }

    /**
     * Parses an inbox file. The JSON "date" must match the file name. If "v" is missing,
     * the file's lastModified time is used, so the same file never re-writes with a new version.
     */
    fun parse(file: InboxFile, json: String): Day {
        val nameDate = dateOf(file.name) ?: throw ValidationException(listOf("file name ${file.name} must be YYYY-MM-DD.json"))
        val day = Payload.parse(json, nowEpochSec = file.lastModifiedEpochSec)
        if (day.date != nameDate) throw ValidationException(listOf("$.date: ${day.date} does not match the file name ${file.name}"))
        return day
    }

    /** Seen-eTag keys are "<source>/<file name>" so the same date in two sources is tracked separately. */
    fun seenKey(source: SourceId, name: String) = "${source.key}/$name"

    fun seenFor(all: Map<String, String>, source: SourceId): Map<String, String> {
        val prefix = "${source.key}/"
        return all.filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }
    }

    /** Drops seen entries for dates well outside the scan window so the map doesn't grow forever. */
    fun pruneSeen(all: Map<String, String>, today: LocalDate, keepDays: Long = Config.MAX_AGE_DAYS + 15): Map<String, String> =
        all.filterKeys { k -> dateOf(k.substringAfterLast('/'))?.let { !it.isBefore(today.minusDays(keepDays)) } ?: false }

    /**
     * Multi-source dedupe: one winner per date, highest "v" wins. On a tie the source declared first
     * in [SourceId] wins (OneDrive, Google Drive, Local, Dropbox, Web URL) so the result is deterministic.
     * Returned oldest date first.
     */
    fun pickLatest(candidates: List<Candidate>): List<Candidate> = candidates
        .groupBy { it.day.date }
        .map { (_, cs) -> cs.sortedWith(compareByDescending<Candidate> { it.day.version }.thenBy { it.source.ordinal }).first() }
        .sortedBy { it.day.date }
}
