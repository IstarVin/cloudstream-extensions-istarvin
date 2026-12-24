package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Test

class VegamoviesParserTest {
    @Test fun bookmarksFromOldDomainsMoveToTheCurrentOne() {
        val path = "/download-nine-to-six-season-1-hindi-dubbed-series-480p-720p-1080p-web-dl/"
        for (old in listOf("https://new1.vegamovies.lease", "https://vegamoviez.im")) {
            assertEquals("https://vegamoviez.im$path", VegamoviesParser.onSite("$old$path", "https://vegamoviez.im"))
        }
    }
}
