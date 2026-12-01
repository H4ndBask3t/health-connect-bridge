package io.github.h4ndbask3t.healthconnectbridge

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLDecoder
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException
import java.util.Base64

/** One meal. Only [type] and [kcal] are guaranteed; null nutrients are NOT written. */
data class Meal(
    val type: String,
    val kcal: Double,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fiberG: Double? = null,
    val sodiumMg: Double? = null,
    val sugarG: Double? = null,
    /** Optional label (Health Connect NutritionRecord.name). */
    val name: String? = null,
    /** Optional explicit local start time; null = default slot time. */
    val time: LocalTime? = null,
    /** 1-based occurrence of this type within the day (snack, snack-2, ...). */
    val idx: Int = 1,
)

data class Day(val date: LocalDate, val version: Long, val meals: List<Meal>)

/** Input failed the spec (spec/SPEC.md). [issues] are "json.path: problem" strings, all of them, not just the first. */
class ValidationException(val issues: List<String>) :
    IllegalArgumentException(issues.take(4).joinToString("; ") + if (issues.size > 4) " (+${issues.size - 4} more)" else "")

/**
 * Pure-JVM parser + validator for spec v1 (no android.* imports, unit-tested against spec/examples).
 * Mirrors spec/schema/v1/health-connect-bridge.schema.json and the extra rules in SPEC.md.
 * Lenient reader, strict writer: meal types are accepted case-insensitively and surrounding spaces are
 * trimmed (older files did that); everything else is strict.
 */
object Payload {
    const val SPEC_VERSION = 1
    val MEAL_TYPES = listOf("breakfast", "lunch", "dinner", "snack")
    const val MAX_PER_TYPE = 6
    const val MAX_MEALS = 24
    const val MAX_DAYS = 62
    private const val MAX_V = 9_007_199_254_740_991.0
    private val NUTRIENTS = listOf("protein_g", "carbs_g", "fat_g", "fiber_g", "sugar_g", "sodium_mg")
    private val DATE = Regex("""^\d{4}-\d{2}-\d{2}$""")
    private val TIME = Regex("""^([01]\d|2[0-3]):[0-5]\d$""")
    /** <any scheme>://import?d=... (also the older ://log?d=... form), anywhere in the text. */
    private val LINK = Regex("""[A-Za-z][A-Za-z0-9+.\-]*://(?:import|log)\?\S*?\bd=([A-Za-z0-9_\-%=]+)""")

    /**
     * Accepted text (share sheet, intents, links): a one-tap link anywhere in the text, a bare base64url
     * blob, raw JSON, or JSON inside surrounding chat text / a ```json fence. Day or bundle.
     */
    fun fromText(text: String, nowEpochSec: Long = System.currentTimeMillis() / 1000): List<Day> {
        val t = text.trim()
        if (t.isEmpty()) throw ValidationException(listOf("nothing to import"))
        val json = when {
            t.startsWith("{") || t.startsWith("[") -> t
            LINK.containsMatchIn(t) -> decodeBase64Url(URLDecoder.decode(LINK.find(t)!!.groupValues[1], "UTF-8"))
            t.indexOf('{').let { it >= 0 && t.lastIndexOf('}') > it } -> t.substring(t.indexOf('{'), t.lastIndexOf('}') + 1)
            !t.contains("://") && !t.contains(' ') -> decodeBase64Url(t)
            else -> throw ValidationException(listOf("no link or JSON data found"))
        }
        return parseAny(json, nowEpochSec)
    }

    fun decodeBase64Url(encoded: String): String {
        val s = encoded.trim().trimEnd('=')
        if (s.length % 4 == 1) throw ValidationException(listOf("link data is cut off (invalid base64url length)"))
        return try { String(Base64.getUrlDecoder().decode(s), Charsets.UTF_8) }
        catch (e: IllegalArgumentException) { throw ValidationException(listOf("link data is not base64url")) }
    }

    /** Day or bundle -> days. */
    fun parseAny(json: String, nowEpochSec: Long = System.currentTimeMillis() / 1000): List<Day> {
        val root = rootObject(json)
        return if (root.has("days")) parseBundle(root, nowEpochSec) else listOf(parseDayObject(root, "$", nowEpochSec))
    }

    /** Exactly one day (inbox files). [nowEpochSec] is used as the version when "v" is absent. */
    fun parse(json: String, nowEpochSec: Long = System.currentTimeMillis() / 1000): Day {
        val root = rootObject(json)
        if (root.has("days")) throw ValidationException(listOf("$: inbox files must contain one day, not a bundle (\"days\")"))
        return parseDayObject(root, "$", nowEpochSec)
    }

    /** Validation only: every problem found, empty = valid. */
    fun validate(json: String): List<String> = try { parseAny(json, 0); emptyList() } catch (e: ValidationException) { e.issues }

    private fun rootObject(json: String): JSONObject {
        val v = try { JSONTokener(json).nextValue() } catch (e: Exception) {
            throw ValidationException(listOf("not valid JSON: ${e.message}"))
        }
        return v as? JSONObject ?: throw ValidationException(listOf("$: must be a JSON object"))
    }

    private fun checkSpec(o: JSONObject, path: String, issues: MutableList<String>) {
        if (!o.has("spec")) return
        val s = o.opt("spec")
        if (s !is Number || s.toDouble() != SPEC_VERSION.toDouble())
            issues += "$path.spec: must be $SPEC_VERSION, got ${JSONObject.wrap(s)} (this app understands spec v$SPEC_VERSION; update the app?)"
    }

    private fun parseBundle(root: JSONObject, now: Long): List<Day> {
        val issues = ArrayList<String>()
        checkSpec(root, "$", issues)
        val arr = root.opt("days") as? JSONArray
        if (arr == null) issues += "$.days: must be an array"
        else if (arr.length() !in 1..MAX_DAYS) issues += "$.days: needs 1 to $MAX_DAYS days, got ${arr.length()}"
        if (issues.isNotEmpty() || arr == null) throw ValidationException(issues)
        val days = ArrayList<Day>()
        val firstIndex = HashMap<LocalDate, Int>()
        for (i in 0 until arr.length()) {
            val p = "$.days[$i]"
            val o = arr.opt(i) as? JSONObject
            if (o == null) { issues += "$p: must be an object"; continue }
            try {
                val d = parseDayObject(o, p, now)
                firstIndex[d.date]?.let { issues += "$p.date: ${d.date} already used by $.days[$it]" } ?: run { firstIndex[d.date] = i }
                days += d
            } catch (e: ValidationException) { issues += e.issues }
        }
        if (issues.isNotEmpty()) throw ValidationException(issues)
        return days
    }

    private fun parseDayObject(o: JSONObject, path: String, now: Long): Day {
        val issues = ArrayList<String>()
        checkSpec(o, path, issues)

        var date: LocalDate? = null
        when (val d = o.opt("date")) {
            null -> issues += "$path: missing required 'date'"
            !is String -> issues += "$path.date: must be a string YYYY-MM-DD"
            else -> if (!DATE.matches(d)) issues += "$path.date: \"$d\" must be YYYY-MM-DD"
                    else try { date = LocalDate.parse(d) } catch (e: DateTimeParseException) { issues += "$path.date: \"$d\" is not a real calendar date" }
        }

        var version: Long? = null
        if (o.has("v") && !o.isNull("v")) {
            val v = o.opt("v")
            val dv = (v as? Number)?.toDouble()
            if (dv == null || !dv.isFinite() || dv % 1.0 != 0.0 || dv < 0 || dv > MAX_V)
                issues += "$path.v: must be a whole number >= 0 (Unix seconds), got ${JSONObject.wrap(v)}"
            else version = (v as Number).toLong()
        }
        (o.opt("source"))?.let { if (it !is String || it.length > 64) issues += "$path.source: must be a string of at most 64 characters" }

        val meals = ArrayList<Meal>()
        val arr = o.opt("meals")
        when {
            arr == null -> issues += "$path: missing required 'meals'"
            arr !is JSONArray -> issues += "$path.meals: must be an array"
            arr.length() == 0 -> issues += "$path.meals: needs at least 1 meal"
            arr.length() > MAX_MEALS -> issues += "$path.meals: at most $MAX_MEALS meals, got ${arr.length()}"
            else -> {
                val counts = HashMap<String, Int>()
                for (i in 0 until arr.length()) {
                    val mp = "$path.meals[$i]"
                    val m = arr.opt(i) as? JSONObject
                    if (m == null) { issues += "$mp: must be an object"; continue }
                    parseMeal(m, mp, counts, issues)?.let { meals += it }
                }
            }
        }
        if (issues.isNotEmpty()) throw ValidationException(issues)
        return Day(date!!, version ?: now, meals)
    }

    private fun parseMeal(m: JSONObject, p: String, counts: HashMap<String, Int>, issues: MutableList<String>): Meal? {
        val before = issues.size
        val rawType = m.opt("type")
        val type = (rawType as? String)?.trim()?.lowercase()
        when {
            rawType == null -> issues += "$p: missing required 'type'"
            type !in MEAL_TYPES -> issues += "$p.type: must be one of ${MEAL_TYPES.joinToString()}, got ${JSONObject.wrap(rawType)}"
        }
        val kcal = num(m, "kcal", p, 100_000.0, required = true, issues)
        val n = NUTRIENTS.associateWith { num(m, it, p, if (it == "sodium_mg") 100_000_000.0 else 100_000.0, required = false, issues) }
        val name = m.opt("name")?.let { if (it is String && it.length <= 100) it.trim().ifEmpty { null } else { issues += "$p.name: must be a string of at most 100 characters"; null } }
        val time = m.opt("time")?.let {
            if (it is String && TIME.matches(it)) LocalTime.parse(it) else { issues += "$p.time: must be HH:MM (24 h), got ${JSONObject.wrap(it)}"; null }
        }
        if (issues.size > before || type == null || kcal == null) return null
        val idx = (counts[type] ?: 0) + 1
        counts[type] = idx
        if (idx > MAX_PER_TYPE) { issues += "$p: more than $MAX_PER_TYPE '$type' entries in one day"; return null }
        return Meal(type, kcal, n["protein_g"], n["carbs_g"], n["fat_g"], n["fiber_g"], n["sodium_mg"], n["sugar_g"], name, time, idx)
    }

    /** Finite, non-negative number within Health Connect's accepted range. JSON null = absent (optional fields only). */
    private fun num(o: JSONObject, key: String, p: String, max: Double, required: Boolean, issues: MutableList<String>): Double? {
        if (!o.has(key) || o.isNull(key)) {
            if (required) issues += "$p: missing required '$key'"
            return null
        }
        val v = o.opt(key)
        val d = (v as? Number)?.toDouble()
        if (d == null) { issues += "$p.$key: must be a number, got ${JSONObject.wrap(v)}"; return null }
        if (!d.isFinite() || d < 0 || d > max) { issues += "$p.$key: must be between 0 and ${max.toLong()}, got $v"; return null }
        return d
    }

    fun defaultTime(type: String): LocalTime = when (type) {
        "breakfast" -> LocalTime.of(7, 0)
        "lunch" -> LocalTime.of(12, 0)
        "dinner" -> LocalTime.of(18, 30)
        else -> LocalTime.of(21, 0)
    }

    /** Start time: explicit "time", else the slot default; repeated entries don't overlap (30-min records). */
    fun timeFor(m: Meal): LocalTime = m.time ?: defaultTime(m.type).plusMinutes(31L * (m.idx - 1))
    fun timeFor(type: String, idx: Int): LocalTime = defaultTime(type).plusMinutes(31L * (idx - 1))

    fun clientId(date: LocalDate, type: String, idx: Int, prefix: String = Config.RECORD_ID_PREFIX) =
        "$prefix-$date-$type" + if (idx > 1) "-$idx" else ""

    /** Every id this app could have written for [date]; used to delete meals dropped from a correction. */
    fun allIds(date: LocalDate, prefix: String = Config.RECORD_ID_PREFIX): List<String> =
        MEAL_TYPES.flatMap { t -> (1..MAX_PER_TYPE).map { clientId(date, t, it, prefix) } }
}
