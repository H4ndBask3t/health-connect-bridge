package io.github.h4ndbask3t.healthconnectbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SourceTest {
    private val OD = SourceId.ONEDRIVE; private val GD = SourceId.GDRIVE; private val LO = SourceId.LOCAL
    private val DB = SourceId.DROPBOX; private val UR = SourceId.URL

    @Test fun defaultIsOneDriveAndEncodingRoundTrips() {
        assertEquals(setOf(OD), SourceConfig.parseActive(null))
        assertEquals(emptySet<SourceId>(), SourceConfig.parseActive(""))
        assertEquals(setOf(GD, LO), SourceConfig.parseActive("local, gdrive,bogus"))
        assertEquals("onedrive,gdrive,local", SourceConfig.encodeActive(setOf(LO, OD, GD)))
        assertEquals(setOf(OD, LO), SourceConfig.parseActive(SourceConfig.encodeActive(setOf(LO, OD))))
        // New sources are appended: existing stored values and tie-break order are unchanged.
        assertEquals("onedrive,gdrive,local,dropbox,url", SourceConfig.encodeActive(setOf(UR, DB, LO, GD, OD)))
        assertEquals(setOf(DB, UR), SourceConfig.parseActive("url,dropbox"))
    }

    @Test fun singleModeSelectsExactlyOne() {
        assertEquals(setOf(GD), SourceConfig.toggle(setOf(OD), GD, on = true, multiple = false))
        assertEquals(setOf(LO), SourceConfig.toggle(setOf(OD, GD), LO, on = true, multiple = false))
        assertEquals(emptySet<SourceId>(), SourceConfig.toggle(setOf(OD), OD, on = false, multiple = false))
    }

    @Test fun multipleModeTogglesIndependently() {
        assertEquals(setOf(OD, GD), SourceConfig.toggle(setOf(OD), GD, on = true, multiple = true))
        assertEquals(setOf(GD), SourceConfig.toggle(setOf(OD, GD), OD, on = false, multiple = true))
        // Leaving multiple mode keeps the highest-priority source only.
        assertEquals(setOf(GD), SourceConfig.applyMultiple(setOf(LO, GD), multiple = false))
        assertEquals(setOf(LO, GD), SourceConfig.applyMultiple(setOf(LO, GD), multiple = true))
    }

    @Test fun networkOnlyForCloudSources() {
        assertFalse(SourceConfig.needsNetwork(setOf(LO)))
        assertFalse(SourceConfig.needsNetwork(emptySet()))
        assertTrue(SourceConfig.needsNetwork(setOf(LO, GD)))
        assertTrue(SourceConfig.needsNetwork(setOf(DB))); assertTrue(SourceConfig.needsNetwork(setOf(UR)))
    }

    @Test fun pathsAreNormalized() {
        assertEquals("Apps/HealthBridge/inbox", SourceConfig.normalizePath(" /Apps//HealthBridge\\inbox/ ", "x"))
        assertEquals("Apps/X/inbox", SourceConfig.normalizePath("", "Apps/X/inbox"))
        assertEquals(Config.GDRIVE_INBOX_PATH, SourceConfig.normalizePath(null, Config.GDRIVE_INBOX_PATH))
        assertEquals(listOf("My Folder", "in box"), SourceConfig.segments("/My Folder/in box/"))
        assertEquals("Apps/Health%20Bridge/inbox", Graph.encPath("/Apps/Health Bridge/inbox/"))
    }

    private fun day(date: String, v: Long, kcal: Double = 1.0) =
        Payload.parse("""{"date":"$date","v":$v,"meals":[{"type":"lunch","kcal":$kcal}]}""")
    private fun cand(s: SourceId, date: String, v: Long, kcal: Double = 1.0) =
        Candidate(s, InboxFile("$date.json", "e", 0, null), day(date, v, kcal))

    @Test fun dedupeHighestVersionWinsPerDate() {
        val picked = Inbox.pickLatest(listOf(
            cand(OD, "2026-11-29", 100, 500.0), cand(GD, "2026-11-29", 200, 600.0), cand(LO, "2026-11-29", 150),
            cand(LO, "2026-11-28", 50),
        ))
        assertEquals(listOf("2026-11-28", "2026-11-29"), picked.map { it.day.date.toString() })
        assertEquals(GD, picked[1].source)
        assertEquals(200L, picked[1].day.version)
        assertEquals(600.0, picked[1].day.meals.single().kcal, 0.0)
    }

    @Test fun dedupeTieBreaksBySourcePriority() {
        val picked = Inbox.pickLatest(listOf(cand(LO, "2026-11-29", 7), cand(GD, "2026-11-29", 7), cand(OD, "2026-11-29", 7)))
        assertEquals(OD, picked.single().source)
        assertEquals(GD, Inbox.pickLatest(listOf(cand(LO, "2026-11-29", 7), cand(GD, "2026-11-29", 7))).single().source)
        assertEquals(LO, Inbox.pickLatest(listOf(cand(UR, "2026-11-29", 7), cand(DB, "2026-11-29", 7), cand(LO, "2026-11-29", 7))).single().source)
        assertEquals(DB, Inbox.pickLatest(listOf(cand(UR, "2026-11-29", 7), cand(DB, "2026-11-29", 7))).single().source)
        assertEquals(UR, Inbox.pickLatest(listOf(cand(UR, "2026-11-29", 8), cand(OD, "2026-11-29", 7))).single().source)
    }

    @Test fun seenKeysArePerSourceAndPruned() {
        val all = mapOf(
            Inbox.seenKey(OD, "2026-11-28.json") to "a", Inbox.seenKey(GD, "2026-11-28.json") to "b",
            "2026-11-28.json" to "legacy", Inbox.seenKey(LO, "2025-01-01.json") to "old",
        )
        assertEquals(mapOf("2026-11-28.json" to "a"), Inbox.seenFor(all, OD))
        assertEquals(mapOf("2026-11-28.json" to "b"), Inbox.seenFor(all, GD))
        val pruned = Inbox.pruneSeen(all, LocalDate.of(2026, 11, 30))
        assertEquals(setOf("onedrive/2026-11-28.json", "gdrive/2026-11-28.json", "2026-11-28.json"), pruned.keys)
    }
}
