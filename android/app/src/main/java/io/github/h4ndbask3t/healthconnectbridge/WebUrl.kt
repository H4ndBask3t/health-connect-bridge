package io.github.h4ndbask3t.healthconnectbridge

import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Pure rules for the web-URL source (unit-tested). The user enters one HTTPS URL that returns either
 * a day document or a bundle ({"days":[...]}). A URL containing {date} is a template, fetched for
 * today and the previous days (YYYY-MM-DD substituted); a 404 for a date just means "nothing yet".
 */
object WebUrl {
    const val PLACEHOLDER = "{date}"

    /** null = OK, otherwise the reason the URL is refused. HTTPS only; no user:password@ in the URL. */
    fun problem(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return "enter a URL"
        val uri = runCatching { URI(s.replace(PLACEHOLDER, "2000-01-01")) }.getOrNull() ?: return "not a valid URL"
        if (!uri.scheme.equals("https", ignoreCase = true)) return "only https:// URLs are allowed"
        if (uri.host.isNullOrEmpty()) return "the URL has no host"
        if (uri.rawUserInfo != null) return "don't put a user name or password in the URL; use the bearer token field"
        return null
    }

    fun isTemplate(url: String) = url.contains(PLACEHOLDER)

    /** (date or null, concrete URL) pairs to fetch, newest first. */
    fun targets(url: String, today: LocalDate, days: Int = Config.URL_TEMPLATE_DAYS): List<Pair<LocalDate?, String>> =
        if (!isTemplate(url)) listOf(null to url.trim())
        else (0 until days).map { today.minusDays(it.toLong()) }.map { it to url.trim().replace(PLACEHOLDER, it.toString()) }

    fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** HTTP Last-Modified (RFC 1123) -> epoch seconds, or null. */
    fun lastModified(header: String?): Long? =
        header?.let { runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() }.getOrNull() }

    /**
     * Splits a fetched body into per-day inbox entries: (InboxFile named YYYY-MM-DD.json, that day's JSON).
     * Validates the whole body first (clear errors); for a template URL every day must be [expected].
     */
    fun split(body: String, expected: LocalDate?, lastModifiedEpochSec: Long): List<Pair<InboxFile, String>> {
        Payload.parseAny(body, lastModifiedEpochSec)            // throws ValidationException with all issues
        val root = JSONObject(body)
        val days = root.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: listOf(root)
        return days.map { d ->
            val date = d.getString("date")
            if (expected != null && date != expected.toString())
                throw ValidationException(listOf("$.date: $date, but the URL was for $expected"))
            val json = d.toString()
            InboxFile(name = "$date.json", eTag = sha256(json), lastModifiedEpochSec = lastModifiedEpochSec, downloadUrl = null, ref = date) to json
        }
    }
}
