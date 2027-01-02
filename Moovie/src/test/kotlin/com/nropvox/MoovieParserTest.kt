package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Responses saved from lightspeed.moovie.fun on 2027-01-02 (src/test/resources). */
class MoovieParserTest {
    private fun text(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test
    fun titleUrlsRoundTrip() {
        assertEquals("tv" to 1396, MoovieParser.titleRef("https://moovie.fun/tv/1396"))
        assertEquals("movie" to 969681, MoovieParser.titleRef("https://moovie.fun/stream/movie/969681"))
        assertEquals("tv" to 1396, MoovieParser.titleRef(MoovieParser.titleUrl("https://moovie.fun", "tv", 1396)))
        assertNull(MoovieParser.titleRef("https://moovie.fun/search?q=x"))
    }

    @Test
    fun resolveUrlNamesTheEpisodeOnlyForShows() {
        assertEquals(
            "https://lightspeed.moovie.fun/resolve?id=550&type=movie",
            MoovieParser.resolveUrl(MoovieLink(550, "movie"))
        )
        assertEquals(
            "https://lightspeed.moovie.fun/resolve?id=1396&type=tv&season=2&episode=5",
            MoovieParser.resolveUrl(MoovieLink(1396, "tv", 2, 5))
        )
    }

    @Test
    fun answerGivesThePlaylistAndNamedSubtitles() {
        val answer = MoovieParser.answer(text("resolve-movie-969681.json"))!!
        assertTrue(MoovieParser.playlistUrl(answer)!!.startsWith("https://lightspeed.moovie.fun/proxy?url="))
        val names = MoovieParser.subtitles(answer).map { it.first }
        assertEquals(23, names.size)
        // The second entry is labelled `und`; its file is sub_bul_3.vtt.
        assertEquals(listOf("English", "Bulgarian", "Czech", "Danish", "German"), names.take(5))
        assertFalse("Unknown" in names)
    }

    @Test
    fun undSubtitlesAreNamedByBibliographicCodes() {
        fun name(file: String) = MoovieParser.subtitles(
            MoovieAnswer(subtitles = listOf(MoovieSubtitle("und", "https://x/proxy?url=https%3A%2F%2Fy%2Fsubtitles%2F$file")))
        ).single().first
        assertEquals("German", name("sub_ger_6.vtt"))
        assertEquals("Chinese", name("sub_chi_37.vtt"))
        assertEquals("Russian", name("sub_rus_1.vtt"))
        assertEquals("Unknown", name("other.vtt"))
    }

    @Test
    fun missesAndNonJsonGiveNoPlaylist() {
        assertNull(MoovieParser.playlistUrl(MoovieParser.answer(text("resolve-miss.json"))!!))
        assertNull(MoovieParser.answer("Forbidden"))
        assertNull(MoovieParser.answer(""))
    }

    @Test
    fun masterPlaylistHeight() {
        val master = text("master-movie-969681.m3u8")
        assertTrue(MoovieParser.isPlaylist(master))
        assertEquals(1080, MoovieParser.topHeight(master))
        assertNull(MoovieParser.topHeight("#EXTM3U\n"))
        assertFalse(MoovieParser.isPlaylist("Forbidden"))
    }

    @Test
    fun animeIsJapaneseAnimation() {
        assertTrue(MoovieParser.isAnime(listOf(16, 10759), listOf("JP")))
        assertFalse(MoovieParser.isAnime(listOf(16), listOf("US")))
        assertFalse(MoovieParser.isAnime(null, null))
    }
}
