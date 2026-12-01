package io.github.h4ndbask3t.healthconnectbridge

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The app's parser must agree with the published spec: every spec/examples/valid file parses, every
 * spec/examples/invalid file is rejected, and the schema lists the same meal types and fields.
 * (Unit tests run with android/app as the working directory.)
 */
class SpecExamplesTest {
    private val spec = File("../../spec")

    private fun files(dir: String) = File(spec, "examples/$dir").listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name }

    @Test fun validExamplesParse() {
        val valid = files("valid")
        assertTrue("no valid examples found in ${spec.absolutePath}", valid.size >= 3)
        for (f in valid) assertEquals("${f.name} should be valid", emptyList<String>(), Payload.validate(f.readText()))
    }

    @Test fun invalidExamplesAreRejectedWithReasons() {
        val invalid = files("invalid")
        assertTrue(invalid.size >= 8)
        for (f in invalid) assertTrue("${f.name} should be invalid", Payload.validate(f.readText()).isNotEmpty())
    }

    @Test fun inboxExampleNameMatchesDate() {
        val f = File(spec, "examples/valid/2026-11-30.json")
        val day = Inbox.parse(InboxFile(f.name, "e", 0, null), f.readText())
        assertEquals(5, day.meals.size)
        assertEquals("Greek yogurt and berries", day.meals[0].name)
    }

    @Test fun schemaMatchesTheParser() {
        val schema = JSONObject(File(spec, "schema/v1/health-connect-bridge.schema.json").readText())
        assertEquals("https://json-schema.org/draft/2020-12/schema", schema.getString("\$schema"))
        val defs = schema.getJSONObject("\$defs")
        val meal = defs.getJSONObject("meal").getJSONObject("properties")
        val types = meal.getJSONObject("type").getJSONArray("enum").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertEquals(Payload.MEAL_TYPES, types)
        assertEquals(setOf("type", "kcal", "protein_g", "carbs_g", "fat_g", "fiber_g", "sugar_g", "sodium_mg", "name", "time"), meal.keySet())
        assertEquals(Payload.SPEC_VERSION, defs.getJSONObject("specVersion").getInt("const"))
        assertEquals(Payload.MAX_MEALS, defs.getJSONObject("day").getJSONObject("properties").getJSONObject("meals").getInt("maxItems"))
        assertEquals(Payload.MAX_DAYS, defs.getJSONObject("bundle").getJSONObject("properties").getJSONObject("days").getInt("maxItems"))
    }
}
