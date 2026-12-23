package com.nropvox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Responses saved from fli.cx on 2026-12-23 (src/test/resources; pages trimmed to the parts the parser reads). */
class FlicxParserTest {
    private fun text(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test fun sourceUrlsByKind() {
        assertEquals(listOf("https://fli.cx/api/sources/tt1375666"), FlicxParser.sourceUrls(FlicxLink("tt1375666")))
        assertEquals(listOf("https://fli.cx/api/sources/tt33043892?s=1&e=2"), FlicxParser.sourceUrls(FlicxLink("tt33043892", 1, 2)))
        assertEquals(listOf("https://fli.cx/api/sources/anime/21?e=5&dub=1"), FlicxParser.sourceUrls(FlicxLink(anilistId = 21, episode = 5, lang = "dub")))
        assertEquals(
            listOf("https://fli.cx/api/sources/anime/21519?e=1", "https://fli.cx/api/sources/anime/21519?e=1&dub=1"),
            FlicxParser.sourceUrls(FlicxLink(anilistId = 21519, episode = 1))
        )
        // OmniStream titles may have no IMDb id.
        assertTrue(FlicxParser.sourceUrls(FlicxLink(null, 1, 1)).isEmpty())
        assertTrue(FlicxParser.sourceUrls(FlicxLink("")).isEmpty())
    }

    @Test fun subtitleUrls() {
        assertEquals("https://opensubtitles-v3.strem.io/subtitles/movie/tt1375666.json", FlicxPageParser.subtitlesUrl(FlicxLink("tt1375666")))
        assertEquals("https://opensubtitles-v3.strem.io/subtitles/series/tt0903747:4:2.json", FlicxPageParser.subtitlesUrl(FlicxLink("tt0903747", 4, 2)))
        assertNull(FlicxPageParser.subtitlesUrl(FlicxLink(anilistId = 21, episode = 1)))
    }

    @Test fun ownServersComeBeforeBackups() {
        val tiers = FlicxParser.serverTiers(text("sources-movie.json"))
        assertEquals(listOf(2, 10, 1), tiers.map { it.size })
        assertEquals(listOf("", "Mirror 1"), tiers[0].mapIndexed { index, server -> FlicxParser.serverLabel(server, index) })
        assertTrue(FlicxParser.absolute(tiers[0][0].src!!).startsWith("https://fli.cx/api/s/"))
        assertTrue(FlicxParser.absolute(tiers[0][1].src!!).startsWith("https://s.fli.cx/s/"))
        assertEquals("Vega", FlicxParser.serverLabel(tiers[1][0], 0))
        assertEquals("Aldebaran", tiers[2].single().name)
    }

    @Test fun animeKeepsOnlyHlsServers() {
        val server = FlicxParser.serverTiers(text("sources-anime-dub.json")).single().single()
        assertEquals("Beta", server.name)
        assertEquals("Dub", FlicxParser.serverLabel(server, 0))
    }

    @Test fun badServerAnswers() {
        assertTrue(FlicxParser.serverTiers("""{"error":"an IMDb id (tt...)"}""").isEmpty())
        assertTrue(FlicxParser.serverTiers("<!DOCTYPE html>").isEmpty())
    }

    @Test fun subtitlesAreCappedPerLanguage() {
        val subtitles = FlicxPageParser.subtitles(text("subtitles-tt1375666.json"), 2)
        assertEquals(2, subtitles.count { it.first == "eng" })
        assertEquals("https://subs5.strem.io/en/download/subencoding-stremio-utf8/src-api/file/1952594403", subtitles.first { it.first == "eng" }.second)
        assertTrue(FlicxPageParser.subtitles("<html>", 2).isEmpty())
    }

    @Test fun masterQuality() {
        val master = text("master-tt1375666.m3u8")
        assertTrue(FlicxParser.isPlaylist(master))
        assertFalse(FlicxParser.isPlaylist("<!doctype html>"))
        assertEquals(2160, FlicxParser.topQuality(master))
        assertEquals(2160, FlicxParser.topQuality("#EXT-X-STREAM-INF:RESOLUTION=3840x1600"))
        assertEquals(1080, FlicxParser.topQuality("#EXT-X-STREAM-INF:RESOLUTION=1920x800"))
        assertNull(FlicxParser.topQuality("#EXTM3U"))
    }

    @Test fun titleUrls() {
        fun url(slug: String, kind: String? = null) = FlicxPageParser.titleUrl(FlicxCard(id = "tt1", slug = slug, kind = kind))
        assertEquals("https://fli.cx/movie/inception-2010", url("inception-2010"))
        assertEquals("https://fli.cx/tv/dexter-2006", url("dexter-2006", "show"))
        assertEquals("https://fli.cx/title/tt9686194", url("tt9686194", "show"))
        assertEquals("https://fli.cx/anime/21", url("anilist-21", "show"))
        assertEquals("anilist-21", FlicxPageParser.slug("https://fli.cx/anime/21"))
        assertEquals("dexter-2006", FlicxPageParser.slug("https://fli.cx/tv/dexter-2006#s1e2"))
    }

    @Test fun catalogLists() {
        val mapper = jacksonObjectMapper()
        val films = mapper.readValue<FlicxList>(text("browse-film.json"))
        assertEquals(6742, films.total)
        assertEquals("https://fli.cx/movie/iron-man-2008", FlicxPageParser.titleUrl(films.items.first()))
        assertEquals("https://s.fli.cx/a/poster/medium/tt0371746/img", FlicxPageParser.poster(films.items.first()))
        val anime = mapper.readValue<FlicxList>(text("anime-pop.json"))
        assertEquals(48, anime.items.size)
        assertTrue(FlicxPageParser.poster(anime.items.first())!!.startsWith("https://ani.pm/"))
    }

    @Test fun adultTitlesAreRecognised() {
        assertTrue(FlicxPageParser.isAdult(FlicxCard(genres = listOf("Comedy", "Hentai"))))
        assertFalse(FlicxPageParser.isAdult(FlicxCard(genres = listOf("Comedy", "Romance"))))
        assertFalse(FlicxPageParser.isAdult(FlicxCard()))
    }

    @Test fun moviePage() {
        val page = FlicxPageParser.page(text("page-movie.html"), "https://fli.cx/movie/inception-2010")!!
        assertEquals("Inception", page.title)
        assertTrue(page.movie)
        assertEquals("tt1375666", page.imdbId)
        assertEquals(2010, page.year)
        assertEquals(148, page.minutes)
        assertEquals(8.8, page.rating!!, 0.0)
        assertEquals("cdx31ak4KbQ", page.trailer)
        assertEquals("https://s.fli.cx/a/poster/large/tt1375666/img", page.poster)
        assertEquals("Leonardo DiCaprio", page.actors.first())
    }

    @Test fun showPage() {
        val page = FlicxPageParser.page(text("page-tv.html"), "https://fli.cx/tv/dexter-resurrection-2025")!!
        assertFalse(page.movie)
        assertEquals(listOf(1, 2), page.seasons)
        assertEquals("tt33043892", page.imdbId)
    }

    /** Titles outside the library have neither seasons nor images in their JSON-LD. */
    @Test fun showPageByImdbId() {
        val page = FlicxPageParser.page(text("page-title-tv.html"), "https://fli.cx/title/tt9686194")!!
        assertEquals("War of the Worlds", page.title)
        assertEquals(listOf(1, 2, 3), page.seasons)
        assertEquals("https://s.fli.cx/a/poster/large/tt9686194/img", page.poster)
    }

    @Test fun animePages() {
        val show = FlicxPageParser.page(text("page-anime.html"), "https://fli.cx/anime/21")!!
        assertEquals(21, show.anilistId)
        assertEquals(21, show.malId)
        assertEquals(1180 to 1162, show.subbed to show.dubbed)
        assertEquals(1999, show.year)
        val film = FlicxPageParser.page(text("page-anime-film.html"), "https://fli.cx/anime/21519")!!
        assertTrue(film.movie)
        assertEquals("君の名は。", film.japaneseTitle)
        assertEquals(1 to 1, film.subbed to film.dubbed)
    }

    @Test fun redirectShell() {
        assertEquals("https://fli.cx/movie/inception-2010", FlicxPageParser.redirect(text("page-redirect.html")))
        assertNull(FlicxPageParser.redirect("""digest:\"NEXT_REDIRECT;replace;/;307;\""""))
    }

    @Test fun animeEpisodesInHundreds() {
        assertEquals(listOf(1..100, 101..200, 201..220), FlicxPageParser.episodeRanges(220))
        assertTrue(FlicxPageParser.episodeRanges(0).isEmpty())
    }

    @Test fun searchPutsTitleMatchesFirst() {
        val result = jacksonObjectMapper().readValue<FlicxSearch>(text("search-dexter.json"))
        val titles = FlicxPageParser.searchOrder(result, "Dexter").map { it.title!! }
        assertTrue(titles.first().contains("Dexter"))
        assertTrue(titles.indexOf("Lock, Stock and Two Smoking Barrels") > titles.indexOfLast { it.contains("Dexter") })
    }
}
