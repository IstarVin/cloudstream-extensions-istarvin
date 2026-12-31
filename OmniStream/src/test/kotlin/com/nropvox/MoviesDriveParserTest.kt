package com.nropvox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MoviesDriveParserTest {
    private fun text(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun page(name: String) = Jsoup.parse(text(name), "https://new8.moviesdrive.cyou/")

    @Test fun movieArchives() {
        val archives = MoviesDriveParser.archives(page("moviesdrive-interstellar.html"))
        assertEquals(listOf(480, 480, 720, 720, 1080, 1080, 1080, 2160), archives.map { MoviesDriveParser.quality(it.heading) })
        assertEquals("https://mdrive.lol/archive/18844/", archives.last().url)
        assertTrue(archives.all { it.season == null })
        assertEquals("10.8GB", MoviesDriveParser.size(archives.last().heading))
        val name = LinkName.of("MoviesDrive", host = "HubCloud [FSLv2]", release = listOf(archives.last().heading), size = "10.8GB")
        assertTrue(name, name.startsWith("MoviesDrive HubCloud [FSLv2] [Hindi, English] ") && name.endsWith(" [10.8GB]"))
    }

    @Test fun showArchivesCarryTheirSeasonAndNoZips() {
        val archives = MoviesDriveParser.archives(page("moviesdrive-breaking-bad.html"))
        assertEquals(setOf(1, 2, 3, 4, 5), archives.mapNotNull { it.season }.toSet())
        assertTrue(archives.none { it.heading.contains("zip", true) })
        assertEquals(listOf("14120", "14122", "14124"), archives.filter { it.season == 4 }.map { it.url.trimEnd('/').substringAfterLast('/') })
    }

    @Test fun drivesByEpisode() {
        val drives = MoviesDriveParser.drives(page("moviesdrive-archive-episodes.html"))
        assertEquals("https://hubcloud.mov/drive/ym1dkry1rgd8uc5", drives.single { it.episode == 1 }.url)
        assertEquals("https://hubcloud.mov/drive/h2fu02xbobaib2f", drives.single { it.episode == 2 }.url)
        assertEquals((1..drives.size).toList(), drives.map { it.episode })
        assertTrue(drives.first().heading!!.contains("880MB"))
    }

    @Test fun movieDrive() {
        val drives = MoviesDriveParser.drives(page("moviesdrive-archive-movie.html"))
        assertEquals(listOf(MoviesDriveParser.Drive("https://hubcloud.mov/drive/7ujggu2xoyykygk", null, null)), drives)
    }

    /** HubCloud's buttons since 2026-12-31; the TBOX one opens another page, not a file. */
    @Test fun hubcloudFileButton() {
        val doc = Jsoup.parse("""<a href="https://hubcloud.mov/drive/zd/x" class="btn"><i></i> Download [TBOX Server]</a>
            <a href="https://files.example.workers.dev/ab/[[ site ]] Film 2014.mkv" class="btn"><i></i> Download File [4.72 GB]</a>
            <a href="https://hubcloud.mov/tg/go?id=1">Download From Telegram</a>""")
        assertEquals(
            listOf("TBOX Server" to "https://hubcloud.mov/drive/zd/x", "File" to "https://files.example.workers.dev/ab/[[%20site%20]]%20Film%202014.mkv"),
            NexdriveParser.mirrors(doc),
        )
    }

    @Test fun searchFindsTheShowAndNotItsFilm() {
        val search = jacksonObjectMapper().readValue<VgSearch>(text("moviesdrive-search-breaking-bad.json"))
        val hits = search.hits!!.map { hit ->
            val raw = hit.document!!.title!!
            OmniStreamParser.SiteHit(hit.document!!.permalink, VegamoviesParser.cleanTitle(raw), VegamoviesParser.year(raw),
                hit.document!!.imdbId, VegamoviesParser.isSeries(raw), raw)
        }
        assertEquals(listOf("/breaking-bad-season-1-5/"), OmniStreamParser.matches(hits, listOf("Breaking Bad"), listOf(2008), "tt0903747", true, 3))
    }
}
