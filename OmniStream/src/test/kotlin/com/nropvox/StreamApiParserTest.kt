package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamApiParserTest {
    private fun sample(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test fun urls() {
        assertEquals("https://api.movenerds.space/api/stream?tmdbId=550&type=movie&language=en", StreamApiParser.moverNerdsUrl("movie", 550, null, null))
        assertEquals("https://api.movenerds.space/api/stream?tmdbId=1396&type=tv&season=1&episode=2&language=en", StreamApiParser.moverNerdsUrl("tv", 1396, 1, 2))
        assertEquals("https://api.framextv.app/api/stream?type=movie&id=550&provider=vexa", StreamApiParser.frameXUrl("vexa", "movie", 550, null, null))
        assertEquals("https://api.framextv.app/api/stream?type=tv&id=1396&season=1&episode=2&provider=vexa", StreamApiParser.frameXUrl("vexa", "tv", 1396, 1, 2))
    }

    @Test fun moverNerdsListsEachBackendOnce() {
        val answer = StreamApiParser.moverNerds(sample("movernerds-breaking-bad-s1e1.json"))
        assertEquals(
            listOf("CineJoy Polaris" to 1080, "CineJoy Ultra • Nebula" to 1080, "VidRock • Nova" to 1080, "VidNest • FlixHQ" to 2160,
                "VidZee • Studio Master" to 1080, "VidRock • Astra" to 720),
            answer.streams.map { it.label to it.height },
        )
        assertTrue(answer.streams.all { it.hls && it.url.startsWith("https://") })
        assertTrue(answer.subtitles.size > 10)
    }

    @Test fun proxiedStreamsLeaveTheUpstreamHeadersOut() {
        val proxied = StreamApiParser.moverNerds(sample("movernerds-breaking-bad-s1e1.json")).streams
            .filter { it.url.startsWith(StreamApiParser.MOVERNERDS) }
        assertTrue(proxied.isNotEmpty())
        assertTrue(proxied.all { it.headers.isEmpty() })
    }

    @Test fun frameXKeepsHeadersAndTrustsThePathOverTheLabel() {
        val answer = StreamApiParser.frameX(sample("framex-chorus-fight-club.json"))
        assertEquals(listOf("Chorus (English)", "Chorus (Hindi)"), answer.streams.map { it.label })
        // Labelled "1080p / Auto", served from /720/.
        assertEquals(720, answer.streams[0].height)
        assertNull(answer.streams[1].height)
        assertEquals(mapOf("Referer" to "https://quske451vub.com/"), answer.streams[1].headers)
        assertEquals("Bulgarian", answer.subtitles.first().label)
    }

    @Test fun frameXLabelsLeaveOutAKnownHeight() {
        val json = """{"sources": [
            {"url": "https://x/a.m3u8", "quality": "4K", "server": "Polaris · Prism · English · 4K"},
            {"url": "https://x/b.m3u8", "quality": "auto", "server": "Polaris · Prism · Hindi · 480p"},
            {"url": "https://x/c.m3u8", "quality": "4K", "server": "Polaris · Edge 4K"}]}"""
        assertEquals(listOf("Polaris · Prism · English", "Polaris · Prism · Hindi · 480p", "Polaris · Edge"), StreamApiParser.frameX(json).streams.map { it.label })
    }

    @Test fun serversLeaveOutEveryHeight() {
        assertEquals("Polaris · Prism · Hindi", StreamApiParser.server("Polaris · Prism · Hindi · 480p"))
        assertEquals("CineJoy Ultra • Nebula", StreamApiParser.server("CineJoy Ultra • Nebula"))
    }

    @Test fun heights() {
        assertEquals(2160, StreamApiParser.height("4K", "https://x/master.m3u8"))
        assertEquals(720, StreamApiParser.height("HD 720P", "https://x/master.m3u8"))
        assertEquals(480, StreamApiParser.height("720p", "https://x/hls_mps/abc/480/index.m3u8"))
        assertNull(StreamApiParser.height("auto", "https://x/master.m3u8"))
        assertNull(StreamApiParser.height(null, "https://x/master.m3u8"))
    }

    @Test fun sameFileSignedTwiceIsOneStream() {
        fun stream(url: String) = StreamApiParser.Stream("a", url, null, true)
        assertEquals(1, StreamApiParser.distinct(listOf(stream("https://x/a.m3u8?sig=1"), stream("https://x/a.m3u8?sig=2"))).size)
        assertEquals(2, StreamApiParser.distinct(listOf(stream("https://x/api/proxy?url=1"), stream("https://x/api/proxy?url=2"))).size)
    }

    @Test fun brokenAnswers() {
        listOf("", "<html>", "[]", """{"success":false,"sources":[]}""", """{"sources":[{"url":null},{"url":"https://x/a.mpd"}]}""").forEach {
            assertEquals(emptyList<Any>(), StreamApiParser.frameX(it).streams)
            assertEquals(emptyList<Any>(), StreamApiParser.moverNerds(it).streams)
        }
    }
}
