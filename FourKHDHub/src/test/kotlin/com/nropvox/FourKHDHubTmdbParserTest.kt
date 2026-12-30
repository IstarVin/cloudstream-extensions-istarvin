package com.nropvox

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** TMDB answers saved on 2026-12-30 (src/test/resources). */
class FourKHDHubTmdbParserTest {
    private fun text(name: String): String = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun <T> parse(name: String, type: Class<T>): T = FourKHDHubTmdbParser.parse(text(name), type)!!

    @Test fun searchPicksTheResultWithThePageTitle() {
        val search = parse("tmdb-search-dark.json", TmdbSearch::class.java)
        assertEquals(70523, FourKHDHubTmdbParser.match(search, "Dark"))
        assertNull(FourKHDHubTmdbParser.match(search, "Something Else"))
        assertEquals(1, FourKHDHubTmdbParser.match(TmdbSearch(listOf(TmdbHit(id = 1, name = "Romaji"))), "English"))
        assertEquals(2, FourKHDHubTmdbParser.match(TmdbSearch(listOf(TmdbHit(id = 2, title = "Fast & Furious"))), "Fast and Furious"))
    }

    @Test fun seriesDetailsCarryRatingLogoAndCertification() {
        val details = parse("tmdb-tv-dark.json", TmdbDetails::class.java)
        assertEquals(70523, details.id)
        assertEquals("Ended", details.status)
        assertEquals("tt5753856", details.externalIds?.imdbId)
        assertEquals("Jonas Kahnwald", details.aggregateCredits?.cast?.first()?.roles?.first()?.character)
        assertEquals("TV-MA", FourKHDHubTmdbParser.certification(details))
        assertEquals(true, FourKHDHubTmdbParser.logoPath(details)?.endsWith(".png"))
    }

    @Test fun certificationAndLogoFallBack() {
        val details = TmdbDetails(
            releaseDates = TmdbReleases(
                listOf(
                    TmdbCountryReleases("US", listOf(TmdbRelease(""))),
                    TmdbCountryReleases("IN", listOf(TmdbRelease("UA"))),
                )
            ),
            images = TmdbImages(listOf(TmdbLogo("/a.svg", "en"), TmdbLogo("/b.png", "de"), TmdbLogo("/c.png", null))),
        )
        assertEquals("UA", FourKHDHubTmdbParser.certification(details))
        assertEquals("/c.png", FourKHDHubTmdbParser.logoPath(details))
    }

    @Test fun appendedSeasonsAreReadByNumber() {
        val seasons = FourKHDHubTmdbParser.seasons(text("tmdb-season-dark.json"), listOf(1, 2))
        assertEquals(listOf(1, 2), seasons.getValue(1).map { it.number })
        assertEquals("Secrets", seasons.getValue(1).first().name)
        assertEquals(emptyList<TmdbEpisode>(), seasons.getValue(2))
    }

    @Test fun domainList() {
        val json = """{"4khdhub": "https://4khdhub.lol/", "bad": "not a url"}"""
        assertEquals("https://4khdhub.lol", FourKHDHubTmdbParser.domain(json, "4khdhub"))
        assertNull(FourKHDHubTmdbParser.domain(json, "bad"))
        assertNull(FourKHDHubTmdbParser.domain("<html>", "4khdhub"))
    }

    @Test fun seriesYearComesFromTheSocialTitle() {
        val doc = Jsoup.parse(
            """<meta property="og:title" content="Dark (2017) - 4K-HDHub"><h1 class="page-title">Dark</h1>"""
        )
        assertEquals(2017, FourKHDHubParser.year(doc))
    }

    @Test fun cardsCarryTheirBestRelease() {
        val html = """<a class="movie-card" href="/a-movie-1/"><span class="quality-badge badge-4k">4K</span>
            <h3 class="movie-card-title">A</h3></a>
            <a class="movie-card" href="/b-movie-2/"><h3 class="movie-card-title">B</h3>
            <span class="movie-card-format">WEB-DL</span></a>"""
        assertEquals(listOf("4K", "WEB-DL"), FourKHDHubParser.cards(Jsoup.parse(html), "https://x.test").map { it.quality })
    }
}
