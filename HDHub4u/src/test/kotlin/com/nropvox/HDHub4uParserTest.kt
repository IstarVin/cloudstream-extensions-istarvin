package com.nropvox

import com.nropvox.Hd4uParser.Kind
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.util.Base64

/** Pages and a search response saved from new19.hdhub4u.cl and its link hosts on 2026-12-31 (src/test/resources). */
class HDHub4uParserTest {
    private fun text(name: String): String = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun page(name: String, base: String = "https://new19.hdhub4u.cl/"): Document = Jsoup.parse(text(name), base)
    private val decode: (String) -> String = { String(Base64.getDecoder().decode(it)) }

    // --- Search index ---

    @Test fun searchUrlHidesAdultTrailerAndInjectedPosts() {
        val url = URLDecoder.decode(Hd4uParser.searchUrl(null, 2, 30, category = "Netflix"), "UTF-8")
        assertTrue(url.contains("q=*&query_by=post_title&sort_by=sort_by_date:desc"))
        assertTrue(url.contains("category:!=[`18+ [Adult]`,`TRAiLER's`,`Test`]"))
        assertTrue(url.contains("sort_by_date:<1999999999"))
        assertTrue(url.contains("category:=`Netflix`"))
        assertTrue(url.endsWith("per_page=30&page=2"))
        assertTrue(URLDecoder.decode(Hd4uParser.searchUrl(null, 1, 5, imdbId = "tt1160419"), "UTF-8").contains("imdb_id:=tt1160419"))
    }

    @Test fun cardsKeepOnlyRealPosts() {
        val (cards, found) = Hd4uParser.cards(text("search.json"))
        assertTrue(found > 10000)
        // The first entries of that response are injected ones (`movie`, a script in place of the poster).
        assertTrue(cards.none { it.raw == "movie" || it.raw.startsWith("ARTX") })
        val card = cards.first()
        assertEquals("One Last Shot", card.name)
        assertEquals(2026, card.year)
        assertEquals("/one-last-shot-2026-hindi-webrip-full-movie/", card.path)
        assertEquals("tt37971717", card.imdbId)
        assertEquals("WEB-DL", card.quality)
        assertFalse(card.series)
        assertTrue(cards.all { it.poster?.startsWith("https://") != false })
    }

    @Test fun permalinksOfOlderDomainsKeepTheirPath() {
        assertEquals("/dune-2021/", Hd4uParser.path("https://new17.hdhub4u.cl/dune-2021/"))
        assertEquals("/dune-2021/", Hd4uParser.path("/dune-2021/"))
        assertNull(Hd4uParser.path("https://example.com/dune-2021/"))
        assertNull(Hd4uParser.path("//evil.test/x"))
    }

    // --- Post titles ---

    @Test fun titlesGiveNameYearSeasonAndRip() {
        val movie = "Dune: Part Three (2026) HDTC [Hindi (CLEAN)] 1080p 720p & 480p [x264] | Full Movie"
        assertEquals("Dune: Part Three", Hd4uParser.name(movie))
        assertEquals(2026, Hd4uParser.year(movie))
        assertNull(Hd4uParser.season(movie))
        assertEquals("CAM", Hd4uParser.quality(movie))
        assertEquals("Hindi HDTC", Hd4uParser.releaseBase(movie))

        val series = "Dark (Season 2) DS4K WEB-DL [Hindi (Studio-Dub DD5.1) & English] 4K 1080p | [ALL Episodes] | NF Series"
        assertEquals("Dark", Hd4uParser.name(series))
        assertEquals(2, Hd4uParser.season(series))
        assertEquals("Hindi English WEB-DL", Hd4uParser.releaseBase(series))

        assertEquals("The Wolf of Wall Street", Hd4uParser.name("[18+] The Wolf of Wall Street (2013) BluRay [Hindi DD5.1]"))
        assertEquals("Student of the Year: After Dark", Hd4uParser.name("Student of the Year: After Dark (Season 1) WEB-DL"))
    }

    // --- Links ---

    @Test fun linkHostsAreRecognized() {
        assertEquals(Kind.REDIRECT, Hd4uParser.kind("https://greenmotors.club/?id=cUk4cEpV=="))
        assertEquals(Kind.HBLINKS, Hd4uParser.kind("https://hblinks.lol/archives/123581"))
        assertEquals(Kind.HUBDRIVE, Hd4uParser.kind("https://hubdrive.blog/file/2142562018"))
        assertEquals(Kind.PACK, Hd4uParser.kind("https://hubdrive.blog/packs/plfrxfdw"))
        assertEquals(Kind.HUBCLOUD, Hd4uParser.kind("https://hubcloud.mov/drive/sfacun6jja7nzp6"))
        assertEquals(Kind.OTHER, Hd4uParser.kind("https://hubcloud.mov/drive/search-recover.php?from_ac=abc"))
        assertEquals(Kind.OTHER, Hd4uParser.kind("https://hubcloud.mov/tg/go?id=abc"))
        assertEquals(Kind.HUBCDN, Hd4uParser.kind("https://hubcdn.wiki/file/Qq1hnvWlJg"))
        assertEquals(Kind.VIDHIDE, Hd4uParser.kind("https://hdstream4u.com/file/hnf227dnavzw"))
        assertEquals(Kind.VIDARA, Hd4uParser.kind("https://vidaraa.cc/e/yoaKbaUgoR5R"))
        assertEquals(Kind.PLAYER, Hd4uParser.kind("https://playdrive.vip/e/AQAG/s-09/ep-01"))
        assertEquals(Kind.PLAYER, Hd4uParser.kind("https://hdplay4u.tv/watch/tt1160419"))
        assertEquals(Kind.STREAMTAPE, Hd4uParser.kind("https://advtpe.com/v/akokwzMorxt2Qa/Irandu.Vaanam.mkv"))
        assertEquals(Kind.OTHER, Hd4uParser.kind("https://4khdhub.lol/dune-movie-195/"))
    }

    // --- Title pages ---

    @Test fun moviePageListsItsFiles() {
        val post = Hd4uParser.post(page("movie.html"))!!
        assertEquals("Dune", post.name)
        assertEquals(2021, post.year)
        assertFalse(post.series)
        assertNull(post.season)
        assertEquals("tt1160419", post.imdbId)
        assertEquals("https://image.tmdb.org/t/p/w400/v1tRXZ4JtD2Iv6fjkPvT4GiwslV.jpg", post.poster)
        assertEquals(listOf("Science Fiction", "Adventure"), post.genres)
        assertEquals("Timothée Chalamet", post.actors.first())
        assertTrue(post.plot!!.startsWith("Paul Atreides"))
        assertEquals("480p⚡[620MB]", post.files.first().label)
        assertEquals(1, post.files.count { Hd4uParser.kind(it.url) == Kind.HUBCDN })
        assertEquals(2, post.files.count { Hd4uParser.kind(it.url) == Kind.HUBDRIVE })
        assertEquals(4, post.files.count { Hd4uParser.kind(it.url) == Kind.REDIRECT })
        // `WATCH` and `PLAYER-2` are the same page.
        assertEquals(1, post.files.count { Hd4uParser.kind(it.url) == Kind.PLAYER })
        assertTrue(post.episodes.isEmpty())
    }

    @Test fun seriesPageGroupsLinksByEpisode() {
        val post = Hd4uParser.post(page("series.html"))!!
        assertTrue(post.series)
        assertEquals("Dark", post.name)
        assertEquals(1, post.season)
        assertEquals("tt5753856", post.imdbId)
        assertEquals((1..10).toList(), post.episodes.keys.toList())
        val first = post.episodes.getValue(1).map { Hd4uParser.kind(it.url) }
        assertEquals(listOf(Kind.REDIRECT, Kind.PLAYER, Kind.VIDHIDE), first)
        assertEquals(2, post.packs.size)
        // The season's zips (shortened and HubDrive) come before the first episode and stay out of it.
        assertEquals(7, post.files.size)
    }

    @Test fun olderSeriesPageHasEpisodeHeadingsAndASeasonPlayer() {
        val post = Hd4uParser.post(page("series-old.html"))!!
        assertEquals("https://hdplay4u.tv/series/tt5753856/s-01", post.seasonPlayer)
        assertEquals("https://hdplay4u.tv/series/tt5753856/s-01/ep-03", Hd4uParser.episodePlayer(post.seasonPlayer!!, 3))
        val first = post.episodes.getValue(1).map { Hd4uParser.kind(it.url) }
        assertEquals(listOf(Kind.HUBDRIVE, Kind.HUBCDN, Kind.PLAYER, Kind.HUBDRIVE, Kind.HUBCDN), first)
    }

    @Test fun playerSeriesPageNamesItsEpisodes() {
        val html = """<script>window.__PA_SERIES__ = {"seasons":{"1":{"episodes":{"2":{},"1":{}}}}}; window.x = 1;</script>"""
        assertEquals(listOf(1, 2), Hd4uParser.playerEpisodes(html, 1))
        assertEquals(emptyList<Int>(), Hd4uParser.playerEpisodes(html, 2))
    }

    // --- Link pages ---

    @Test fun hblinksHeadingsNameEachFile() {
        val releases = Hd4uParser.releases(page("hblinks-episode.html"))
        assertEquals("480p", releases.first().label)
        assertEquals(3, releases.first().urls.size)
        assertEquals("1080p 10Bit", releases[5].label)
        assertEquals("4K SDR WEB-DL [8.1GB]", releases.last().label)
    }

    @Test fun hblinksParagraphsAreCopiesOfOneFile() {
        val release = Hd4uParser.releases(page("hblinks-movie.html")).single()
        assertNull(release.label)
        assertEquals(listOf(Kind.HUBCLOUD, Kind.HUBDRIVE, Kind.HUBCDN), release.urls.map(Hd4uParser::kind))
    }

    @Test fun packRowsGiveEpisodesWithoutTheZip() {
        val files = Hd4uParser.packFiles(page("packs.html", "https://hubdrive.blog/packs/plfrxfdw"))
        assertEquals((1..10).toList(), files.map { it.episode })
        assertTrue(files.all { it.season == 1 })
        assertEquals("https://hubdrive.blog/file/3373191548", files.first().file.url)
        assertTrue(files.first().file.label!!.endsWith("[2.51 GB]"))
    }

    @Test fun hubcdnRedirectHoldsTheDownload() {
        val target = "https://hubcdn.club/dl/?link=https://video-downloads.googleusercontent.com/ADGPM2"
        val html = """var reurl = "https://inventoryidea.com/?r=${Base64.getEncoder().encodeToString(target.toByteArray())}";"""
        assertEquals("https://video-downloads.googleusercontent.com/ADGPM2", Hd4uParser.hubcdnTarget(html, decode))
        assertNull(Hd4uParser.hubcdnTarget("<html></html>", decode))
    }

    @Test fun vidhidePrefersTheSiteRelativePlaylist() {
        val script = """var links={"hls2":"https://cdn.test/a/master.m3u8?t=1","hls4":"/stream/x/master.m3u8"};""" +
            """tracks:[{file:"/dl?op=get_slides",kind:"thumbnails"},{file:"https://cdn.test/eng.vtt",label:"English",kind:"captions"}]"""
        val (playlist, subtitles) = Hd4uParser.vidhide(script, "https://hdstream4u.com/file/abc")
        assertEquals("https://hdstream4u.com/stream/x/master.m3u8", playlist)
        assertEquals(listOf("English" to "https://cdn.test/eng.vtt"), subtitles)
    }

    @Test fun masterPlaylistGivesQualityAndLanguages() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="Hindi (5.1)",LANGUAGE="hi",URI="/a"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="English",LANGUAGE="en",URI="/b"
            #EXT-X-STREAM-INF:BANDWIDTH=2,CODECS="hvc1",RESOLUTION=1920x960,AUDIO="audio"
            /v1
            #EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1280x640,AUDIO="audio"
            /v2
        """.trimIndent()
        assertEquals(1080, Hd4uParser.masterHeight(master))
        assertEquals("Hindi English", Hd4uParser.masterLanguages(master))
        assertEquals(0, Hd4uParser.masterHeight("#EXTM3U"))
    }

    @Test fun domainListEntryIsReadInAnyCase() {
        assertEquals("https://new20.hdhub4u.cl", Hd4uParser.domain("""{"HDHUB4u":"https://new20.hdhub4u.cl/"}"""))
        assertNull(Hd4uParser.domain("""{"HDHUB4u":"http://x.test/path"}"""))
        assertNull(Hd4uParser.domain("not json"))
    }

    @Test
    fun sizeAlone() {
        assertEquals("18.9GB", Hd4uParser.size("4K SDR [2160p SDR WEB-DL GD 18.9GB]"))
        assertEquals("620MB", Hd4uParser.size("480p⚡[620MB]"))
        assertEquals("1.2GB", Hd4uParser.size("720p 10Bit HEVC [1.2GB]"))
        assertNull(Hd4uParser.size("1080p"))
    }

    @Test
    fun shortEpisodeHeadings() {
        fun row(n: Int) = """<h4>E0$n – <a href="https://hubdrive.blog/file/$n">Drive</a> | <a href="https://hubcdn.wiki/file/x$n">Instant</a> |
            <a href="https://hdplay4u.tv/series/tt7366338/s-01">Watch</a></h4>"""
        val doc = Jsoup.parse(
            """<h1><span class="material-text">Chernobyl (Season 1) BluRay [Hindi &amp; English]</span></h1>
            <main class="page-body">${row(1)}${row(2)}</main>"""
        )
        val post = Hd4uParser.post(doc)!!
        assertEquals(listOf(1, 2), post.episodes.keys.toList())
        assertEquals(listOf("https://hubdrive.blog/file/2", "https://hubcdn.wiki/file/x2"), post.episodes[2]!!.map { it.url })
        assertEquals("https://hdplay4u.tv/series/tt7366338/s-01", post.seasonPlayer)
        assertEquals("tt7366338", post.imdbId)
    }
}
