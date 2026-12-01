package io.github.h4ndbask3t.healthconnectbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class InboxTest {
    private val today = LocalDate.of(2026, 11, 29)
    private fun f(name: String, etag: String = "e1", lm: Long = 100) = InboxFile(name, etag, lm, null)

    @Test fun plansOnlyNewValidRecentFilesOldestFirst() {
        val files = listOf(
            f("2026-11-28.json"), f("2026-11-27.json"), f("notes.txt"), f("2026-11-27.json.tmp"),
            f("2025-01-01.json"), f("2026-12-05.json"), f("2026-11-26.json", "same"), f("2026-02-30.json"),
        )
        val plan = Inbox.plan(files, seenETags = mapOf("2026-11-26.json" to "same"), today = today)
        assertEquals(listOf("2026-11-27.json", "2026-11-28.json"), plan.map { it.name })
    }

    @Test fun changedETagIsReplanned() {
        val plan = Inbox.plan(listOf(f("2026-11-28.json", "e2")), mapOf("2026-11-28.json" to "e1"), today)
        assertEquals(1, plan.size)
    }

    @Test fun parseUsesVOrLastModifiedAndChecksDate() {
        val withV = Inbox.parse(f("2026-11-27.json"), """{"date":"2026-11-27","v":555,"meals":[{"type":"lunch","kcal":1}]}""")
        assertEquals(555L, withV.version)
        val noV = Inbox.parse(f("2026-11-27.json", lm = 777), """{"date":"2026-11-27","meals":[{"type":"lunch","kcal":1}]}""")
        assertEquals(777L, noV.version)
        assertThrows(IllegalArgumentException::class.java) {
            Inbox.parse(f("2026-11-28.json"), """{"date":"2026-11-27","v":1,"meals":[{"type":"lunch","kcal":1}]}""")
        }
    }
}
