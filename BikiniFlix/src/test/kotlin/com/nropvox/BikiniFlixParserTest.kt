package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Responses saved from media.bikiniflix.xyz on 2026-12-07 (src/test/resources). */
class BikiniFlixParserTest {
    private fun text(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test fun titleUrlsRoundTrip() {
        assertEquals("tv" to 1396, BikiniFlixParser.titleRef("https://bikiniflix.xyz/title/tv/1396"))
        assertEquals("movie" to 603, BikiniFlixParser.titleRef("https://bikiniflix.xyz/watch/movie/603"))
        assertEquals("tv" to 1396, BikiniFlixParser.titleRef(BikiniFlixParser.titleUrl("https://bikiniflix.xyz", "tv", 1396)))
        assertNull(BikiniFlixParser.titleRef("https://bikiniflix.xyz/search?q=x"))
    }

    @Test fun sourceUrlByType() {
        assertEquals(
            "https://media.bikiniflix.xyz/source1/movie/603?format=png&title=The+Matrix&year=1999",
            BikiniFlixParser.sourceUrl(BikiniFlixLink(603, "movie", "The Matrix", 1999))
        )
        assertEquals(
            "https://media.bikiniflix.xyz/source1/tv/1396/2/5?format=png&title=Breaking+Bad",
            BikiniFlixParser.sourceUrl(BikiniFlixLink(1396, "tv", "Breaking Bad", season = 2, episode = 5))
        )
    }

    @Test fun titleIsAlwaysSent() {
        // Without a title the resolver answers an empty 400.
        assertTrue("title=Unknown" in BikiniFlixParser.sourceUrl(BikiniFlixLink(603, "movie")))
        assertTrue("title=Unknown" in BikiniFlixParser.sourceUrl(BikiniFlixLink(603, "movie", " ")))
    }

    @Test fun movieAnswerGivesPlaylist() {
        val answer = BikiniFlixParser.answer(text("source1-movie-603.json"))!!
        val url = BikiniFlixParser.playlistUrl(answer)!!
        assertTrue(url.startsWith("https://media.bikiniflix.xyz/asset/bikini1/"))
        assertTrue(url.endsWith(".m3u8"))
        assertTrue(BikiniFlixParser.captions(answer).isEmpty())
    }

    @Test fun tvAnswerListsCaptions() {
        val answer = BikiniFlixParser.answer(text("source1-tv-1396-1-1.json"))!!
        val captions = BikiniFlixParser.captions(answer)
        assertEquals(1, captions.size)
        assertEquals("English", captions[0].first)
        assertTrue(captions[0].second.startsWith("https://media.bikiniflix.xyz/asset/bikini1/"))
    }

    @Test fun missIsNotJson() {
        assertNull(BikiniFlixParser.answer(text("source1-miss.txt")))
        assertNull(BikiniFlixParser.answer(""))
    }

    @Test fun disguisedSegmentsAreRefused() {
        // bikini4 answers `png-xor-a5`; its segments are PNG-wrapped and XORed, which a player can't read.
        val answer = BikiniFlixParser.answer(text("source4-tv-1396-1-1.json"))!!
        assertEquals("png-xor-a5", answer.encoded)
        assertNull(BikiniFlixParser.playlistUrl(answer))
    }

    @Test fun foreignPathsAreRefused() {
        assertNull(BikiniFlixParser.playlistUrl(BikiniFlixAnswer("https://evil.example/x.m3u8", "none")))
        assertNull(BikiniFlixParser.playlistUrl(BikiniFlixAnswer("/asset/bikini1/../x.m3u8", "none")))
        assertNull(BikiniFlixParser.playlistUrl(BikiniFlixAnswer("/asset/bikini4/abc", "none")))
        assertNull(BikiniFlixParser.playlistUrl(BikiniFlixAnswer(null, "none")))
    }

    @Test fun masterPlaylistHeight() {
        val master = text("master-movie-603.m3u8")
        assertTrue(BikiniFlixParser.isPlaylist(master))
        assertEquals(2160, BikiniFlixParser.topHeight(master))
        assertNull(BikiniFlixParser.topHeight("#EXTM3U\n"))
        assertFalse(BikiniFlixParser.isPlaylist("<!DOCTYPE html>"))
    }

    @Test fun animeIsJapaneseAnimation() {
        assertTrue(BikiniFlixParser.isAnime(listOf(16, 10759), listOf("JP")))
        assertFalse(BikiniFlixParser.isAnime(listOf(16), listOf("US")))
        assertFalse(BikiniFlixParser.isAnime(null, null))
    }
}
