package com.nropvox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OmniSourceListTest {
    @Test fun schemaHasOneSwitchPerSource() {
        val entries = jacksonObjectMapper().readValue<List<Map<String, Any?>>>("[${OmniSourceList.SCHEMA}]")
        assertEquals(OmniSourceList.names.map { it to OmniSourceList.key(it) }, entries.map { it["label"] to it["key"] })
        assertTrue(entries.all { it["type"] == "boolean" && it["default"] == true && it["file"] == "OmniStream" })
        assertEquals(entries.size, entries.map { it["key"] }.toSet().size)
    }

    /** The sources need the app to run, so their labels are read from the code that registers them. */
    @Test fun everySourceThatRunsCanBeSwitchedOff() {
        val code = listOf("OmniStream.kt", "OmniStreamAnime.kt").joinToString("\n") { File("src/main/kotlin/com/nropvox/$it").readText() }
        val labels = Regex("\"([^\"]+)\" to \\{ \\w+, \\w+ ->").findAll(code).map { it.groupValues[1] }.toSet() + "GoPlay"
        assertEquals(OmniSourceList.names.toSet(), labels)
    }

    @Test fun summaries() {
        assertEquals("All 26 on", OmniSourceList.summary(26, 26))
        assertEquals("3 of 26 on", OmniSourceList.summary(3, 26))
        assertEquals("All off · nothing will play", OmniSourceList.summary(0, 26))
    }
}
