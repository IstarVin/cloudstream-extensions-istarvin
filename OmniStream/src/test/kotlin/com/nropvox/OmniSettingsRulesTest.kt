package com.nropvox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.nropvox.OmniHealth.Outcome
import com.nropvox.OmniHealth.Run
import com.nropvox.OmniLinkFilter.Rules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules behind the settings sheet: link filters, source health and home rows. */
class OmniSettingsRulesTest {
    private fun hides(rules: Rules, name: String, quality: Int = 1080) = OmniLinkFilter.hides(rules, name, quality)

    @Test fun camCopies() {
        val rules = Rules(hideCam = true)
        listOf("X [Stream] HDCAM 1080p", "X 720p HDTS", "X HD-TC", "X · CAM · 1GB", "X 1080p TS", "X DVDScr").forEach { assertTrue(it, hides(rules, it)) }
        listOf("X DTS 5.1", "Camelot 1080p", "x.ts", "Its here", "X WEB-DL").forEach { assertFalse(it, hides(rules, it)) }
    }

    @Test fun codecsAndHdr() {
        assertTrue(hides(Rules(hideAv1 = true), "X 1080p AV1"))
        assertTrue(hides(Rules(hideDolbyVision = true), "X 2160p DV HDR"))
        assertTrue(hides(Rules(hideDolbyVision = true), "X Dolby.Vision"))
        assertFalse(hides(Rules(hideDolbyVision = true), "X DVDRip Dolby Digital"))
    }

    @Test fun limitsOnlyHideLinksThatNameMore() {
        assertTrue(hides(Rules(maxHeight = 1080), "X", 2160))
        assertFalse(hides(Rules(maxHeight = 1080), "X", 1080))
        assertFalse(hides(Rules(maxHeight = 720), "X", 400))
        // A link of unknown quality counts by the height in its name.
        assertTrue(hides(Rules(maxHeight = 1080), "Movy [Boise] [4K]", 400))
        assertTrue(hides(Rules(maxHeight = 720), "X 1080p", 400))
        assertFalse(hides(Rules(maxHeight = 1080), "4KHDHub HubCloud 10Gbps [Download] 1080p", 400))
        assertTrue(hides(Rules(maxSizeGb = 10), "X [10.8GB]"))
        assertFalse(hides(Rules(maxSizeGb = 10), "X [880MB]"))
        assertFalse(hides(Rules(maxSizeGb = 3), "X"))
        // A link speed is not a size.
        assertFalse(hides(Rules(maxSizeGb = 3), "Vegamovies V-Cloud GD 10 Gbps [Download] [1.2GB]"))
        assertFalse(hides(Rules(), "X HDCAM AV1 DV [90GB]", 2160))
    }

    @Test fun hubCloudLinksStayListedWhenDead() {
        assertTrue(OmniLinkFilter.staysListed("4KHDHub HubCloud [Instant Download] BLURAY REMUX H264 [9.73 GB]"))
        assertTrue(OmniLinkFilter.staysListed("Vegamovies [FSLv2] [200MB/E]"))
        assertFalse(OmniLinkFilter.staysListed("Vegamovies [Pixeldrain]"))
        assertFalse(OmniLinkFilter.staysListed("ArrowTV [Berlin]"))
    }

    @Test fun filterSummary() {
        assertEquals("Off · every link is listed", OmniLinkFilter.summary(Rules()))
        assertEquals("Hiding CAM, above 1080p, over 10 GB", OmniLinkFilter.summary(Rules(hideCam = true, maxHeight = 1080, maxSizeGb = 10)))
    }

    @Test fun pausesAfterFiveFailuresInARow() {
        val race = listOf(Run("Bad", Outcome.FAILED), Run("Good", Outcome.FOUND, 1_500))
        var stats = emptyMap<String, OmniHealth.Stat>()
        repeat(4) { stats = OmniHealth.after(stats, race, 1_000) }
        assertFalse(OmniHealth.paused(stats["Bad"], 1_000))
        stats = OmniHealth.after(stats, race, 1_000)
        assertTrue(OmniHealth.paused(stats["Bad"], 1_000))
        assertFalse(OmniHealth.paused(stats["Bad"], 1_000 + OmniHealth.PAUSE_MS))
        assertEquals("Paused 60 min · failed 5 times in a row", OmniHealth.describe(stats["Bad"], 1_000))
        assertEquals("Found links in 5 of 5 · first after 1.5 s", OmniHealth.describe(stats["Good"], 1_000))
        // Not having the title is an answer, so it ends the streak.
        stats = OmniHealth.after(stats, listOf(Run("Bad", Outcome.NOTHING)), 1_000)
        assertFalse(OmniHealth.paused(stats["Bad"], 1_000))
    }

    @Test fun beingOfflineBlamesNobody() {
        assertEquals(emptyMap<String, Any>(), OmniHealth.after(emptyMap(), listOf(Run("A", Outcome.FAILED), Run("B", Outcome.FAILED)), 0))
    }

    @Test fun healthSurvivesARestart() {
        val stats = OmniHealth.after(emptyMap(), listOf(Run("Cno.to", Outcome.FOUND, 900), Run("B", Outcome.NOTHING)), 0)
        assertEquals(stats, OmniHealth.read(OmniHealth.write(stats)))
        assertEquals(emptyMap<String, Any>(), OmniHealth.read("not json"))
        assertNull(OmniHealth.describe(null, 0))
        assertEquals("Found nothing in 1 play", OmniHealth.describe(stats["B"], 0))
    }

    @Test fun schemaMatchesTheHomeRows() {
        val entries = jacksonObjectMapper().readValue<List<Map<String, Any?>>>("[${OmniHomeRows.SCHEMA}]")
        assertEquals(OmniHomeRows.rows.map { Triple(it.title, it.key, it.on) }, entries.map { Triple(it["label"], it["key"], it["default"]) })
        assertEquals(entries.size, entries.map { it["key"] }.toSet().size)
        assertEquals(OmniHomeRows.rows.size, OmniHomeRows.rows.map { it.path }.toSet().size)
    }

    @Test fun schemaOffersTheFilterChoices() {
        val entries = jacksonObjectMapper().readValue<List<Map<String, Any?>>>("[${OmniLinkFilter.SCHEMA}]").associateBy { it["key"] }
        fun values(key: String) = (entries.getValue(key)["options"] as List<*>).map { (it as Map<*, *>)["value"].toString().toInt() }
        assertEquals(OmniLinkFilter.HEIGHTS, values(OmniLinkFilter.MAX_HEIGHT))
        assertEquals(OmniLinkFilter.SIZES_GB, values(OmniLinkFilter.MAX_SIZE))
        assertEquals(5, entries.size)
    }

    @Test fun theHomePageIsNeverEmpty() {
        assertEquals(listOf("Trending this week"), OmniHomeRows.active { false }.map { it.title })
    }
}
