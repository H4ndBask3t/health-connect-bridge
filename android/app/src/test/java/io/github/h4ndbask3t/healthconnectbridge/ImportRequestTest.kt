package io.github.h4ndbask3t.healthconnectbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ImportRequestTest {
    private val pkg = "com.example.bridge"
    private val day = """{"date":"2026-11-30","v":10,"meals":[{"type":"lunch","kcal":500}]}"""
    private val noRead: (String) -> String = { throw AssertionError("must not read $it") }

    private fun extract(action: String?, data: String? = null, json: String? = null, text: String? = null,
                        stream: String? = null, read: (String) -> String = noRead) =
        ImportRequest.extract(pkg, action, data, mapOf(ImportRequest.EXTRA_JSON to json, ImportRequest.EXTRA_TEXT to text), stream, read)

    @Test fun importActionIsPackageScoped() {
        assertEquals("com.example.bridge.action.IMPORT", ImportRequest.importAction(pkg))
        assertThrows(ValidationException::class.java) { extract("other.app.action.IMPORT", json = day) }
        assertThrows(ValidationException::class.java) { extract(null, json = day) }
    }

    @Test fun importWithJsonExtraTextExtraOrContentUri() {
        assertEquals(ImportRequest.Parsed(ImportRequest.Origin.API, day), extract("$pkg.action.IMPORT", json = day))
        assertEquals(day, extract("$pkg.action.IMPORT", text = day).text)
        assertEquals(day, extract("$pkg.action.IMPORT", data = "content://files/1", read = { day }).text)
        assertEquals(day, extract("$pkg.action.IMPORT", stream = "content://files/2", read = { day }).text)
        // json extra wins over a URI (the URI is not even read)
        assertEquals(day, extract("$pkg.action.IMPORT", json = day, data = "content://x").text)
    }

    @Test fun nonContentUrisAndEmptyRequestsAreRefused() {
        val e = assertThrows(ValidationException::class.java) { extract("$pkg.action.IMPORT", data = "file:///sdcard/x.json") }
        assertTrue(e.message!!.contains("content://"))
        assertThrows(ValidationException::class.java) { extract("$pkg.action.IMPORT", data = "https://evil/x.json") }
        assertThrows(ValidationException::class.java) { extract("$pkg.action.IMPORT") }
        assertThrows(ValidationException::class.java) { extract(ImportRequest.ACTION_SEND) }
        assertThrows(ValidationException::class.java) { extract("$pkg.action.IMPORT", json = "x".repeat(Http.MAX_BODY + 1)) }
    }

    @Test fun shareAndLinkOrigins() {
        assertEquals(ImportRequest.Origin.SHARE, extract(ImportRequest.ACTION_SEND, text = "hcbridge://import?d=abc").origin)
        assertEquals(day, extract(ImportRequest.ACTION_SEND, stream = "content://shared/1", read = { day }).text)
        assertEquals(ImportRequest.Origin.LINK, extract(ImportRequest.ACTION_VIEW, data = "hcbridge://import?d=abc").origin)
    }

    @Test fun extractedTextStillHasToPassValidation() {
        val text = extract("$pkg.action.IMPORT", json = """{"date":"2026-11-30","meals":[{"type":"lunch","kcal":-1}]}""").text
        assertThrows(ValidationException::class.java) { Payload.fromText(text) }
    }

    @Test fun onlyNewerVersionsAreWritten() {
        val days = Payload.parseAny("""{"days":[{"date":"2026-11-29","v":5,"meals":[{"type":"lunch","kcal":1}]},
            {"date":"2026-11-30","v":10,"meals":[{"type":"lunch","kcal":2}]}]}""")
        val written = mapOf("2026-11-29" to 5L, "2026-11-30" to 9L)
        val (todo, skip) = ImportRequest.newer(days) { written[it] ?: Long.MIN_VALUE }
        assertEquals(listOf(LocalDate.of(2026, 11, 30)), todo.map { it.date })
        assertEquals(listOf(LocalDate.of(2026, 11, 29)), skip.map { it.date })
        assertEquals("2026-11-29: 1 meal · 1 kcal\n2026-11-30: 1 meal · 2 kcal", ImportRequest.summary(days))
    }
}
