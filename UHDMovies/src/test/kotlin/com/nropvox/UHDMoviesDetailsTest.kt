package com.nropvox

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UHDMoviesDetailsTest {
    private fun doc(name: String) =
        Jsoup.parse(javaClass.classLoader!!.getResource(name)!!.readText(), "https://uhdmovies.forum/")

    private fun entry(url: String, updated: String = "2026-01-01") = UhdMoviesParser.entry(url, null, updated)!!

    @Test fun trailerIsTheFirstEmbeddedVideo() {
        assertEquals("https://www.youtube.com/watch?v=HhesaQXLuRY", UHDMoviesDetails.trailer(doc("post-series.html")))
        // `youtube.com/embed/undefined` is no video.
        assertNull(UHDMoviesDetails.trailer(doc("post-long-series.html")))
        assertNull(UHDMoviesDetails.trailer(doc("post-movie.html")))
    }

    @Test fun aliasedTitlesAreAskedByEitherName() {
        assertEquals(
            listOf("Kırık Hayatlar AKA Broken Lives", "Kırık Hayatlar", "Broken Lives"),
            UHDMoviesDetails.names("Kırık Hayatlar AKA Broken Lives"),
        )
        assertEquals(listOf("Dark"), UHDMoviesDetails.names("Dark"))
    }

    @Test fun recommendationsAreThePostsTheSiteHas() {
        val entries = listOf(
            entry("https://uhdmovies.forum/download-dune-2021-1080p/"),
            entry("https://uhdmovies.forum/download-dune-1984-1080p/"),
            entry("https://uhdmovies.forum/download-dark-season-1-3-2017-1080p/"),
        )
        val movies = listOf(
            TmdbHit(title = "Missing", releaseDate = "2020-01-01"),
            TmdbHit(title = "Dune", releaseDate = "1984-12-14"),
            TmdbHit(title = "Dune", releaseDate = "2000-01-01"),
        )
        assertEquals(listOf(1984), UHDMoviesDetails.onSite(movies, series = false, entries).map { it.year })
        val shows = listOf(TmdbHit(name = "Dark", firstAirDate = "2016-01-01"), TmdbHit(name = "Dune"))
        assertEquals(listOf("Dark"), UHDMoviesDetails.onSite(shows, series = true, entries).map { it.title })
    }

    @Test fun anotherShowWithASimilarNameIsNotRecommended() {
        val entries = listOf(
            entry("https://uhdmovies.forum/download-snow-fall-season-1-2024-1080p/"),
            entry("https://uhdmovies.forum/download-greys-anatomy-season-1-2005-1080p/"),
        )
        val hits = listOf(TmdbHit(name = "Snowfall"), TmdbHit(name = "Grey's Anatomy", firstAirDate = "2005-03-27"))
        assertEquals(listOf("Greys Anatomy"), UHDMoviesDetails.onSite(hits, series = true, entries).map { it.title })
        val remake = listOf(TmdbHit(name = "Snow Fall", firstAirDate = "2030-01-01"))
        assertEquals(emptyList<UhdEntry>(), UHDMoviesDetails.onSite(remake, series = true, entries))
    }
}
