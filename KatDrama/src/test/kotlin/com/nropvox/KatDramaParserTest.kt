package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Trimmed from dramahq.tv pages and API answers saved on 2026-12-24. */
class KatDramaParserTest {
    private val base = "https://dramahq.tv"

    private fun resource(name: String) = javaClass.getResource("/$name")!!.readText()

    private fun page(name: String) = KatDramaParser.pageData(resource(name))!!

    @Test fun onlyOldSiteUrlsCarryAnId() {
        assertEquals("tv" to 215720, KatDramaParser.idOf("https://k-drama.in/detail/tv/queen-of-tears-215720"))
        assertEquals("tv" to 94605, KatDramaParser.idOf("https://k-drama.in/detail/tv/arcane-94605?season=2"))
        assertEquals("movie" to 1058424, KatDramaParser.idOf("https://k-drama.in/detail/movie/hope-1058424"))
        assertEquals("tv" to 303745, KatDramaParser.idOf("https://k-drama.in/detail/love-in-disguise-303745"))
        assertNull(KatDramaParser.idOf("https://dramahq.tv/drama/queen-of-tears"))
        assertNull(KatDramaParser.idOf("https://dramahq.tv/movie/district-9"))
    }

    @Test fun catalogCardsAndPaging() {
        val root = KatDramaParser.json(resource("discover.json"))!!
        val cards = KatDramaParser.cards(root, base)
        assertEquals(listOf("Tantara", "Squid Game"), cards.map { it.title })
        assertEquals("https://dramahq.tv/drama/tantara", cards[0].url)
        assertEquals(2021, cards[1].year)
        assertTrue(cards.none { it.animation })
        assertTrue(KatDramaParser.hasNext(root, 1))
        assertEquals(false, KatDramaParser.hasNext(root, 20))
    }

    @Test fun resolvedIdsNameTheWatchPage() {
        val series = KatDramaParser.json(
            """{"cleanSlug":"queen-of-tears","detailUrl":"/drama/queen-of-tears","mediaType":"tv","redirect":true,"tmdbId":215720,"watchUrl":"/watch/drama/queen-of-tears/season-1/episode-1"}"""
        )!!
        assertEquals("/drama/queen-of-tears", KatDramaParser.detailPath(series))
        assertEquals("/watch/drama/queen-of-tears/season-2/episode-13", KatDramaParser.watchPath(series, 2, 13))
        val movie = KatDramaParser.json(
            """{"cleanSlug":"hope","detailUrl":"/movie/hope","mediaType":"movie","redirect":true,"tmdbId":1058424,"watchUrl":"/watch/movie/hope"}"""
        )!!
        assertEquals("/watch/movie/hope", KatDramaParser.watchPath(movie, 1, 1))
        assertNull(KatDramaParser.watchPath(KatDramaParser.json("""{"error":"Title not found"}""")!!, 1, 1))
    }

    @Test fun seriesPageListsSeasonsAndReleasedEpisodes() {
        val details = KatDramaParser.details(page("season.html"))!!
        assertEquals("Squid Game", details.title)
        assertEquals(93405, details.id)
        assertEquals(false, details.isMovie)
        assertEquals(7.8, details.rating!!, 0.001)
        assertEquals(listOf(1, 2, 3), details.seasons.map { it.first })
        assertEquals("/drama/squid-game/season-2", details.seasons[1].second)
        // The third episode of the sample is marked locked.
        assertEquals(listOf(2 to 1, 2 to 2), details.episodes.map { it.season to it.number })
        assertEquals("Bread and Lottery", details.episodes[0].name)
        assertTrue(details.genres.isNotEmpty() && details.cast.isNotEmpty())
    }

    @Test fun watchPageKeepsCastleAndKissKh() {
        val watch = KatDramaParser.watch(page("watch.html"))
        assertEquals(Triple(215720, 1, 1), Triple(watch.id, watch.season, watch.episode))
        assertEquals(
            listOf(
                "https://img.hscow.com/hls_mps/245330346/720/index_287.m3u8",
                "https://img.fcxmb.com/hls_mps/245330346/480/index_266.m3u8",
                "https://hls.cdnvideo11.shop/hls07/8714/Ep1_index.m3u8",
            ),
            watch.streams.map { it.url }
        )
        assertEquals(listOf(720, 480, null), watch.streams.map { it.height })
        // Both audio groups list the same Castle playlists.
        assertEquals(listOf("Korean", "English"), watch.streams[0].languages)
        assertEquals("Andromeda", watch.streams[0].server)
        assertEquals(4, watch.subtitles.size)
        assertTrue(watch.subtitles.all { it.second.startsWith("https://") && "dramahq.tv" !in it.second })
    }

    @Test fun subtitleFilesAreReadFromTheProxyUrl() {
        assertEquals("https://sub.cdnvideo11.shop/a.en.srt",
            KatDramaParser.upstream("/api/v1/subtitles/kisskh?url=https%3A%2F%2Fsub.cdnvideo11.shop%2Fa.en.srt"))
        assertEquals("https://aapanel.devcorp.me/assets/a.vtt",
            KatDramaParser.upstream("/api/v1/orbit/vtt?u=https%3A%2F%2Faapanel.devcorp.me%2Fassets%2Fa.vtt"))
        assertNull(KatDramaParser.upstream("/api/v1/subtitles/castle?id=1"))
    }

    @Test fun aPageWithoutStreamsIsStillATitle() {
        val watch = KatDramaParser.watch(KatDramaParser.json("""{"tmdbId":"3729","season":1,"episode":100}""")!!)
        assertEquals(3729, watch.id)
        assertTrue(watch.streams.isEmpty() && watch.subtitles.isEmpty())
    }
}
