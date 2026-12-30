package com.nropvox

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Trimmed from uhdmovies.forum pages saved on 2026-12-30 (recon folder samples/); gate tokens shortened. */
class UHDMoviesParserTest {
    private fun resource(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun post(name: String) = UhdMoviesParser.post(Jsoup.parse(resource(name), "https://uhdmovies.forum/x/"))!!
    private val entries by lazy { UhdMoviesParser.sitemapEntries(resource("sitemap.xml")) }

    @Test fun postTitles() {
        assertEquals("Harry Potter", UhdMoviesParser.cleanTitle("Download Harry Potter (2026) [S01E02 Added] Dual Audio {Hindi-English}"))
        assertEquals("The English Patient", UhdMoviesParser.cleanTitle("Download The English Patient (1996) English Audio 1080p"))
        assertEquals("Blade Runner 2049", UhdMoviesParser.cleanTitle("Download Blade Runner 2049 (2017) 1080p"))
        assertEquals(2008, UhdMoviesParser.year("Download Breaking Bad (Season 01-05) (2008-2013) {English Audio}"))
        assertTrue(UhdMoviesParser.isSeries("Download Harry Potter (2026) [S01E02 Added]"))
        assertTrue(!UhdMoviesParser.isSeries("Download Oppenheimer (2023) Dual Audio"))
    }

    @Test fun categoryCards() {
        val doc = Jsoup.parse(resource("category.html"), "https://uhdmovies.forum/")
        val cards = UhdMoviesParser.cards(doc)
        assertEquals(3, cards.size)
        assertTrue(cards[0].url.startsWith("https://uhdmovies.forum/download-harry-potter-2026"))
        assertEquals("https://uhdmovies.forum/wp-content/uploads/Harry-Potter-2026-270x405.webp", cards[0].poster)
        assertTrue(UhdMoviesParser.hasNext(doc))
    }

    @Test fun sitemapIndexListsPostSitemaps() {
        assertEquals(
            listOf("https://uhdmovies.forum/post-sitemap.xml", "https://uhdmovies.forum/post-sitemap6.xml"),
            UhdMoviesParser.postSitemaps(
                """<sitemap><loc>https://uhdmovies.forum/post-sitemap.xml</loc></sitemap><sitemap><loc>https://uhdmovies.forum/post-sitemap6.xml</loc></sitemap>
                <sitemap><loc>https://uhdmovies.forum/page-sitemap.xml</loc></sitemap>"""
            )
        )
    }

    @Test fun sitemapSlugsGiveTitleYearAndKind() {
        fun entry(slug: String) = UhdMoviesParser.entry("https://uhdmovies.forum/$slug/", null, "")!!
        entry("download-blade-runner-2049-2017-dual-audio-hindi-english-1080p").let {
            assertEquals("Blade Runner 2049", it.title)
            assertEquals(2017, it.year)
        }
        entry("download-breaking-bad-season-01-05-2008-2013-english-audio-1080p").let {
            assertEquals("Breaking Bad", it.title)
            assertEquals(2008, it.year)
            assertTrue(it.series)
            assertTrue("season 01-05" in it.label)
        }
        entry("download-the-conjuring-collection-2013-2021-hindi-english-1080p").let {
            assertEquals("The Conjuring", it.title)
            assertEquals(2013, it.year)
            assertTrue(it.collection)
        }
        entry("download-1917-2019-english-audio-1080p").let {
            assertEquals("1917", it.title)
            assertEquals(2019, it.year)
        }
        entry("download-the-english-patient-1996-english-audio-1080p").let { assertEquals("The English Patient", it.title) }
        assertTrue(entries.all { it.poster!!.startsWith("https://uhdmovies.forum/wp-content/uploads/") })
    }

    @Test fun searchRanksTheExactTitleFirst() {
        assertEquals("Dune", UhdMoviesParser.search(entries, "dune").first().title)
        assertEquals(2, UhdMoviesParser.search(entries, "Dune 2021").size)
        assertEquals("Spider Man No Way Home", UhdMoviesParser.search(entries, "spiderman").first().title)
        assertEquals("Breaking Bad", UhdMoviesParser.search(entries, "breaking ba").single().title)
        assertTrue(UhdMoviesParser.search(entries, "no such film").isEmpty())
        assertTrue(UhdMoviesParser.search(entries, "  ").isEmpty())
    }

    @Test fun moviePostListsEveryEncode() {
        val post = post("post-movie.html")
        assertEquals("Oppenheimer", post.title)
        assertEquals(2023, post.year)
        assertTrue(!post.series && !post.collection)
        assertEquals(11, post.releases.size)
        val first = post.releases.first().file
        assertEquals("82 GB", first.size)
        assertEquals("UHDMovies [Hindi, English] IMAX UHD BLURAY REMUX 10BIT HEVC X265 DDP5.1 DTS DV HDR [82 GB]",
            LinkName.of("UHDMovies", release = listOf(first.release), size = first.size))
        assertEquals("Oppenheimer", post.releases.last().movie)
        assertEquals("2.3 GB", post.releases.last().file.size)
    }

    @Test fun seriesPostGroupsEpisodesBySeason() {
        val post = post("post-series.html")
        assertTrue(post.series)
        assertEquals("Breaking Bad", post.title)
        assertTrue(post.plot!!.startsWith("Walter White"))
        val seasons = post.releases.groupBy { it.season }.mapValues { (_, files) -> files.map { it.episode!! }.distinct().size }
        assertEquals(mapOf(1 to 7, 2 to 13, 3 to 13, 4 to 13, 5 to 16), seasons)
        // Five qualities of an episode, the zip packs left out.
        assertEquals(5, post.releases.count { it.season == 1 && it.episode == 1 })
        assertEquals("6 GB", post.releases.first().file.size)
    }

    @Test fun laterRunsOfALongShowKeepTheirRelease() {
        val post = post("post-long-series.html")
        assertEquals((1..100).toList(), post.releases.map { it.episode })
        assertEquals(post.releases.first().file.release, post.releases.last().file.release)
    }

    @Test fun animeIsMarkedByItsCategory() {
        val post = post("post-anime.html")
        assertTrue(post.anime && post.series)
        assertEquals(listOf(1, 2, 3, 4), post.releases.mapNotNull { it.season }.distinct().sorted())
    }

    @Test fun collectionSplitsIntoFilms() {
        val post = post("post-collection.html")
        assertTrue(post.collection)
        val films = UhdMoviesParser.films(post.releases)
        assertEquals(listOf("The Conjuring" to 2013, "The Conjuring 2" to 2016, "The Conjuring The Devil Made Me Do It" to 2021),
            films.map { it.first to it.second })
        assertEquals(listOf(4, 3, 2), films.map { it.third.size })
    }

    @Test fun rarPacksAreNotPlayable() {
        assertTrue(post("post-packs.html").releases.isEmpty())
    }

    @Test fun movieNamesFromReleaseLines() {
        assertEquals("King Kong" to 1976, UhdMoviesParser.movieOf("King.Kong.1976.1080p.BluRay.x264.mkv"))
        assertEquals("Blade Runner 2049" to 2017, UhdMoviesParser.movieOf("Blade.Runner.2049.2017.2160p.UHD.BluRay"))
        assertEquals("1917" to 2019, UhdMoviesParser.movieOf("1917 (2019) 1080p BluRay"))
        assertNull(UhdMoviesParser.movieOf("1080p x264").first)
    }

    @Test fun contentRangeOfAWorkerAnswer() {
        assertEquals(Triple(0L, 1023L, 4112503732L), UhdMoviesParser.contentRange("bytes 0-1023/4112503732"))
        assertNull(UhdMoviesParser.contentRange(null))
        assertNull(UhdMoviesParser.contentRange("bytes */100"))
    }

    @Test fun pickSpreadsOverResolutionsSmallestFirst() {
        fun file(release: String, size: String) = UhdFile(release, size, release + size)
        val files = listOf(
            file("A 2160p", "82 GB"), file("B 2160p", "4.6 GB"), file("C 2160p", "36 GB"), file("D 2160p", "20 GB"),
            file("E 1080p", "2.7 GB"), file("F 1080p", "900 MB"), file("G 720p", "2.3 GB"),
        )
        assertEquals(listOf("B 2160p", "D 2160p", "C 2160p", "F 1080p", "E 1080p", "G 720p"), UhdMoviesParser.pick(files).map { it.release })
        assertEquals(2160, UhdMoviesParser.height("2160p 4k SDR Web-DL"))
        assertEquals(2160, UhdMoviesParser.height("Movie 4K HDR"))
    }
}
