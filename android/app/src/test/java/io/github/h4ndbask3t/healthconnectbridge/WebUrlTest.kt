package io.github.h4ndbask3t.healthconnectbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class WebUrlTest {
    @Test fun onlyPlainHttpsUrls() {
        assertNull(WebUrl.problem("https://example.com/health/today.json"))
        assertNull(WebUrl.problem("https://example.com/h/{date}.json?key=1"))
        assertNotNull(WebUrl.problem("http://example.com/x.json"))
        assertNotNull(WebUrl.problem("file:///sdcard/x.json"))
        assertNotNull(WebUrl.problem("https://user:pw@example.com/x.json"))
        assertNotNull(WebUrl.problem(""))
        assertNotNull(WebUrl.problem("https:///nohost"))
    }

    @Test fun templateExpandsForRecentDays() {
        val t = WebUrl.targets("https://h/{date}.json", LocalDate.of(2026, 11, 30), days = 3)
        assertEquals(listOf("https://h/2026-11-30.json", "https://h/2026-11-29.json", "https://h/2026-11-28.json"), t.map { it.second })
        assertEquals(LocalDate.of(2026, 11, 29), t[1].first)
        assertEquals(listOf(null to "https://h/all.json"), WebUrl.targets(" https://h/all.json ", LocalDate.of(2026, 11, 30)))
    }

    @Test fun bundleSplitsIntoDayFilesWithContentETags() {
        val body = """{"days":[{"date":"2026-11-29","v":5,"meals":[{"type":"lunch","kcal":1}]},
            {"date":"2026-11-30","v":6,"meals":[{"type":"dinner","kcal":2}]}]}"""
        val parts = WebUrl.split(body, null, 100)
        assertEquals(listOf("2026-11-29.json", "2026-11-30.json"), parts.map { it.first.name })
        assertNotEquals(parts[0].first.eTag, parts[1].first.eTag)
        // The per-day JSON goes through the normal inbox path.
        assertEquals(6L, Inbox.parse(parts[1].first, parts[1].second).version)
        // Same content -> same eTag (not re-written); missing v -> Last-Modified.
        assertEquals(parts[0].first.eTag, WebUrl.split(body, null, 999)[0].first.eTag)
        val noV = WebUrl.split("""{"date":"2026-11-30","meals":[{"type":"lunch","kcal":1}]}""", null, 1234).single()
        assertEquals(1234L, Inbox.parse(noV.first, noV.second).version)
    }

    @Test fun invalidOrMismatchedBodiesAreRejected() {
        assertThrows(ValidationException::class.java) { WebUrl.split("""{"date":"2026-11-30","meals":[]}""", null, 0) }
        assertThrows(ValidationException::class.java) {
            WebUrl.split("""{"date":"2026-11-29","meals":[{"type":"lunch","kcal":1}]}""", LocalDate.of(2026, 11, 30), 0)
        }
        assertThrows(ValidationException::class.java) { WebUrl.split("<html>login</html>", null, 0) }
    }

    @Test fun lastModifiedHeader() {
        assertEquals(784111777L, WebUrl.lastModified("Sun, 06 Nov 1994 08:49:37 GMT"))
        assertNull(WebUrl.lastModified("yesterday"))
        assertNull(WebUrl.lastModified(null))
    }
}
