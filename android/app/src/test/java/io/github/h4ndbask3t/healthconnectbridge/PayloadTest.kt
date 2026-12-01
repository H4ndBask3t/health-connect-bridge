package io.github.h4ndbask3t.healthconnectbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.util.Base64

class PayloadTest {
    private val json = """{"date":"2026-11-27","meals":[{"type":"breakfast","kcal":182,"protein_g":37},
        {"type":"lunch","kcal":210,"protein_g":19},{"type":"dinner","kcal":1310,"protein_g":64}]}"""
    private fun b64(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
    private fun issues(j: String) = (assertThrows(ValidationException::class.java) { Payload.parseAny(j) }).issues

    @Test fun parsesLinkInsideChatText() {
        val d = Payload.fromText("Today: hcbridge://import?d=${b64(json)} tap it", nowEpochSec = 42).single()
        assertEquals(LocalDate.of(2026, 11, 27), d.date)
        assertEquals(3, d.meals.size)
        assertEquals(42L, d.version)
        assertNull(d.meals[0].carbsG)
    }

    @Test fun acceptsOlderLinkFormAnyScheme() {
        assertEquals(3, Payload.fromText("old-app://log?d=${b64(json)}").single().meals.size)
    }

    @Test fun parsesRawJsonBareBlobAndJsonInsideChatText() {
        assertEquals(1702.0, Payload.fromText(json).single().meals.sumOf { it.kcal }, 0.0)
        assertEquals(3, Payload.fromText(b64(json)).single().meals.size)
        assertEquals(3, Payload.fromText("Here you go:\n```json\n$json\n```\nEnjoy").single().meals.size)
    }

    @Test fun explicitVersionNameAndTime() {
        val d = Payload.parse("""{"spec":1,"date":"2026-11-27","v":1764302400,"meals":[{"type":"snack","kcal":1,"name":" Apple ","time":"15:45"}]}""")
        assertEquals(1764302400L, d.version)
        assertEquals("Apple", d.meals[0].name)
        assertEquals(LocalTime.of(15, 45), Payload.timeFor(d.meals[0]))
    }

    @Test fun repeatedSnacksGetDistinctIdsAndTimes() {
        val d = Payload.parse("""{"date":"2026-11-27","meals":[{"type":"snack","kcal":1},{"type":" Snack","kcal":2}]}""")
        assertEquals(listOf("hcb-2026-11-27-snack", "hcb-2026-11-27-snack-2"),
            d.meals.map { Payload.clientId(d.date, it.type, it.idx, prefix = "hcb") })
        assertEquals(LocalTime.of(21, 31), Payload.timeFor(d.meals[1]))
        assertEquals(24, Payload.allIds(d.date, "x").size)
    }

    @Test fun bundleGivesSeveralDays() {
        val days = Payload.parseAny("""{"days":[{"date":"2026-11-28","v":1,"meals":[{"type":"lunch","kcal":1}]},
            {"date":"2026-11-29","v":2,"meals":[{"type":"lunch","kcal":2}]}]}""")
        assertEquals(listOf("2026-11-28", "2026-11-29"), days.map { it.date.toString() })
        // An inbox file must be a single day.
        assertThrows(ValidationException::class.java) { Payload.parse("""{"days":[{"date":"2026-11-28","meals":[{"type":"lunch","kcal":1}]}]}""") }
    }

    @Test fun reportsEveryProblemWithAPath() {
        val i = issues("""{"date":"2026-02-30","v":-1,"meals":[{"type":"brunch","kcal":-5},{"type":"lunch","kcal":"500"},{"type":"lunch"}]}""")
        assertTrue(i.any { it.startsWith("$.date:") && "real calendar date" in it })
        assertTrue(i.any { it.startsWith("$.v:") })
        assertTrue(i.any { it.startsWith("$.meals[0].type:") })
        assertTrue(i.any { it.startsWith("$.meals[0].kcal:") })
        assertTrue(i.any { it.startsWith("$.meals[1].kcal: must be a number") })
        assertTrue(i.any { it == "$.meals[2]: missing required 'kcal'" })
    }

    @Test fun rejectsBadInput() {
        for (bad in listOf(
            """{"date":"27/11/2026","meals":[{"type":"lunch","kcal":1}]}""",
            """{"date":"2026-11-27","meals":[]}""",
            """{"spec":2,"date":"2026-11-27","meals":[{"type":"lunch","kcal":1}]}""",
            """{"date":"2026-11-27","v":1.5,"meals":[{"type":"lunch","kcal":1}]}""",
            """{"date":"2026-11-27","meals":[{"type":"lunch","kcal":1,"time":"25:00"}]}""",
            """[1,2]""", "not json at all {", "",
        )) assertThrows(bad, ValidationException::class.java) { Payload.fromText(bad) }
    }

    @Test fun nullOptionalNutrientIsAbsentAndUnknownKeysIgnored() {
        val d = Payload.parse("""{"date":"2026-11-27","x-future":true,"meals":[{"type":"lunch","kcal":1,"carbs_g":null,"water_ml":5}]}""")
        assertNull(d.meals[0].carbsG)
    }
}
