package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Responses saved from strmfree.pk on 2026-12-08 (src/test/resources). Embed pages are cut down to their script constants. */
class StrmFreeParserTest {
    private fun text(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    private fun utc(s: Long) = java.text.SimpleDateFormat("EEE d MMM HH:mm 'UTC'", java.util.Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(s * 1000))

    private val listed: List<SfStream> get() = StrmFreeParser.streams(text("streams.json"))

    /** The list with each stream's sources as `/api/v1/sources/{key}` gave them: tennis down, cricket and one NHL game without. */
    private val streams: List<SfStream> get() = listed.map {
        val sources = when (it.key) {
            "skysportstennis" -> listOf(SfSource("FHD", "u", false))
            "skysportscricket", "new-jersey-devils-vs-new-york-rangers" -> emptyList()
            else -> listOf(SfSource("FHD", "u", true))
        }
        it.copy(sources = sources, sourcesChecked = true)
    }

    /** When streams.json was saved. */
    private val now = 1796698810L

    @Test fun listParsesEveryStream() {
        assertEquals(13, listed.size)
        val first = listed.first()
        assertEquals("charlotte-hornets-vs-toronto-raptors", first.key)
        assertEquals("Charlotte Hornets vs Toronto Raptors", first.name)
        assertEquals("basketball", first.category)
        assertEquals("NBA", first.league)
        assertEquals(1796689800L, first.timestamp)
        assertTrue(first.sources.isEmpty())
        assertFalse(first.sourcesChecked)
    }

    @Test fun liveMeansASourceIsUpNotATimestamp() {
        val live = StrmFreeParser.live(streams, now)
        assertEquals(10, live.size)
        // started long ago by the clock, but down
        assertFalse(live.any { it.key == "skysportstennis" || it.key == "skysportscricket" || it.key == "new-jersey-devils-vs-new-york-rangers" })
        assertTrue(live.any { it.key == "skyf1" })
        assertTrue(live.zipWithNext().all { (a, b) -> a.viewers >= b.viewers })
    }

    @Test fun unfetchedSourcesFallBackToTheStartTime() {
        val kickoff = 1_800_000_000L
        assertFalse(StrmFreeParser.isLive(SfStream(timestamp = kickoff), kickoff - 541))
        assertTrue(StrmFreeParser.isLive(SfStream(timestamp = kickoff), kickoff - 540))
        assertFalse(StrmFreeParser.isLive(SfStream(), now))
        assertFalse(StrmFreeParser.isLive(SfStream(timestamp = kickoff - 9_999, sourcesChecked = true), now))
    }

    @Test fun upcomingIsDownAndRecentOrAhead() {
        // the down 24/7 channels have timestamps weeks old, and the NHL game without a source is over 3 h late
        assertTrue(StrmFreeParser.upcoming(streams, now).isEmpty())
        // an hour before that game's start it is simply not up yet
        val earlier = StrmFreeParser.upcoming(streams, 1796688000L - 3_600)
        assertEquals(listOf("new-jersey-devils-vs-new-york-rangers"), earlier.map { it.key })
        assertTrue(earlier.none { StrmFreeParser.isLive(it, 1796688000L - 3_600) })
    }

    @Test fun categoryRowPutsLiveFirst() {
        val cricket = StrmFreeParser.inCategory(streams, "cricket", now)
        assertEquals(listOf("willow", "skysportscricket"), cricket.map { it.key })
        assertEquals(listOf("willow", "skysportscricket"), StrmFreeParser.inCategory(listed, "cricket", now).map { it.key })
        val basketball = StrmFreeParser.inCategory(streams, "basketball", now)
        assertEquals(4, basketball.size)
        assertEquals("golden-state-warriors-vs-new-orleans-pelicans", basketball.first().key)
    }

    @Test fun searchMatchesNameLeagueAndCategory() {
        assertEquals(1, streams.count { StrmFreeParser.matches(it, "raptors") })
        assertEquals(3, streams.count { StrmFreeParser.matches(it, "nba") })
        assertTrue(StrmFreeParser.matches(streams.first { it.key == "willow" }, "CRICKET"))
        assertFalse(StrmFreeParser.matches(streams.first(), "zzz"))
    }

    @Test fun playerUrlsRoundTrip() {
        val url = StrmFreeParser.playerUrl("https://strmfree.pk", "soccer", "ghana-vs-england")
        assertEquals("https://strmfree.pk/player/soccer/ghana-vs-england", url)
        assertEquals("soccer" to "ghana-vs-england", StrmFreeParser.playerRef("$url?t=3"))
        assertEquals("football" to "a b", StrmFreeParser.playerRef("https://strmfree.pk/player/football/a%20b"))
        assertNull(StrmFreeParser.playerRef("https://strmfree.pk/multi-stream"))
    }

    @Test fun thumbnailsAreMadeAbsolute() {
        assertEquals(
            "https://streamfree.top/thumbnails/basketball_charlotte-hornets-vs-toronto-raptors_Charlotte_Hornets_vs_Toronto_R",
            StrmFreeParser.thumbnail("https://strmfree.pk", streams.first())
        )
        assertEquals(
            "https://strmfree.pk/thumbnails/x",
            StrmFreeParser.thumbnail("https://strmfree.pk", SfStream(thumbnail = "/thumbnails/x"))
        )
    }

    @Test fun singleStreamAndSourceEndpoints() {
        val one = """{"id":"x","name":"Sky Sports F1","category":"racing","league":"F1","stream_key":"skyf1","match_timestamp":1782403200,
            "sources":[{"quality":"FHD","url":"https://strmfree.st/embed/racing/skyf11080p","live":true,"broadcast":"Sky Sports F1"}]}"""
        assertEquals("skyf1", StrmFreeParser.stream(one)!!.key)
        assertNull(StrmFreeParser.stream("""{"error":"Stream not found"}"""))
        val sources = StrmFreeParser.sources("""{"stream_key":"skyf1","sources":[{"quality":"FHD","url":"https://strmfree.st/embed/racing/skyf11080p","live":true,"broadcast":"Sky Sports F1"}]}""")
        assertEquals(1, sources.size)
        assertEquals("Sky Sports F1", sources.single().broadcast)
        assertTrue(StrmFreeParser.sources("""{"stream_key":"wales-vs-norway","sources":[]}""").isEmpty())
        assertTrue(StrmFreeParser.sources("<html>").isEmpty())
    }

    @Test fun variantAndQualityOfSources() {
        assertEquals("ghana-vs-england1080p", StrmFreeParser.variantOf("https://strmfree.st/embed/soccer/ghana-vs-england1080p"))
        assertEquals("ghana-vs-england1080p2", StrmFreeParser.variantOf("https://strmfree.st/embed/soccer/ghana-vs-england1080p2?x=1"))
        assertEquals(listOf(480, 720, 1080, 2160, 480), listOf("SD", "HD", "FHD", "4K", null).map(StrmFreeParser::heightOfLabel))
        assertEquals(1080, StrmFreeParser.heightOfQuality("1080p"))
        assertEquals(0, StrmFreeParser.heightOfQuality("auto"))
    }

    @Test fun sourceLabelsNameTheBroadcaster() {
        val s = SfSource(quality = "FHD", url = "u", live = true, broadcast = "Sky Sports Main Event")
        assertEquals("StrmFree [Sky Sports Main Event] [FHD]", StrmFreeParser.sourceLabel("StrmFree", s, 0))
        assertEquals("StrmFree [FHD]", StrmFreeParser.sourceLabel("StrmFree", s.copy(broadcast = null), 0))
        assertEquals("StrmFree [Source 2]", StrmFreeParser.sourceLabel("StrmFree", SfSource(url = "u"), 1))
    }

    @Test fun liveEmbedGivesVariantAndSignedToken() {
        val embed = StrmFreeParser.embed(text("embed-live.html"))!!
        assertEquals("charlotte-hornets-vs-toronto-raptors", embed.key)
        assertEquals("1080p", embed.quality)
        assertEquals("", embed.suffix)
        assertEquals("charlotte-hornets-vs-toronto-raptors1080p", embed.variant)
        assertTrue(embed.live)
        val token = embed.token!!
        assertEquals("OhR-Srln9cAXafdnoKQT6w", token.t)
        assertEquals("42Qbd3JN1tHAWY4poHqpxA", token.ta)
        assertEquals(1796727562L, token.e)
        assertEquals("xy3dpbj3NdHoF9MgAIRJhQ", token.s)
        assertEquals("u5ydn-co9qP-snqBdH8-cQ", token.sa)
    }

    @Test fun upcomingEmbedIsNotLive() {
        val embed = StrmFreeParser.embed(text("embed-upcoming.html"))!!
        assertEquals("skysportstennis1080p", embed.variant)
        assertFalse(embed.live)
        assertNotNull(embed.token)
    }

    @Test fun otherSourcesCarryASuffixAndTheirOwnToken() {
        val html = text("embed-live.html").replace("const SOURCE_SUFFIX = ''", "const SOURCE_SUFFIX = '2'")
        val embed = StrmFreeParser.embed(html)!!
        assertEquals("charlotte-hornets-vs-toronto-raptors1080p2", embed.variant)
        assertEquals("S8yRL2RBjqPSWIt1izYa6w", embed.token!!.t)
    }

    @Test fun pagesWithoutPlayerDataGiveNull() {
        assertNull(StrmFreeParser.embed("<html><body>403</body></html>"))
        val noToken = text("embed-live.html").replace("""const _0x = {""", """const _0y = {""")
        assertNull(StrmFreeParser.embed(noToken)!!.token)
        assertNull(StrmFreeParser.playlistUrl("https://strmfree.pk", "live", StrmFreeParser.embed(noToken)!!))
    }

    @Test fun streamKeyResponses() {
        val k = StrmFreeParser.streamKey(text("stream-key.json"))!!
        assertEquals("externalcdn", k.serverName)
        assertFalse(k.isExternal)
        val ext = StrmFreeParser.streamKey("""{"stream_key":"x","is_external":true,"external_url":"https://e.example/x.m3u8","server_name":"origin"}""")!!
        assertTrue(ext.isExternal)
        assertEquals("https://e.example/x.m3u8", ext.externalUrl)
        assertNull(StrmFreeParser.streamKey("<html>"))
    }

    @Test fun playlistPathFollowsTheServerNameAndKeepsTheOthersAsFallback() {
        assertEquals(listOf("live-externalcdn", "live-cdn", "live"), StrmFreeParser.playlistPrefixes("externalcdn"))
        assertEquals(listOf("live", "live-externalcdn", "live-cdn"), StrmFreeParser.playlistPrefixes("origin"))
        assertEquals(listOf("live", "live-externalcdn", "live-cdn"), StrmFreeParser.playlistPrefixes(null))
        assertEquals(listOf("live-cdn", "live-externalcdn", "live"), StrmFreeParser.playlistPrefixes("cdn2"))
    }

    @Test fun playlistUrlCarriesTheSignature() {
        val embed = StrmFreeParser.embed(text("embed-live.html"))!!
        assertEquals(
            "https://strmfree.pk/live-externalcdn/charlotte-hornets-vs-toronto-raptors1080p/index.m3u8" +
                "?_t=OhR-Srln9cAXafdnoKQT6w&_ta=42Qbd3JN1tHAWY4poHqpxA&_e=1796727562&_s=xy3dpbj3NdHoF9MgAIRJhQ&_sa=u5ydn-co9qP-snqBdH8-cQ",
            StrmFreeParser.playlistUrl("https://strmfree.pk", "live-externalcdn", embed)
        )
    }

    @Test fun playlistDetectionRejectsTheForbiddenPage() {
        assertTrue(StrmFreeParser.isPlaylist(text("playlist.m3u8")))
        assertFalse(StrmFreeParser.isPlaylist("<html>\n<head><title>403 Forbidden</title></head>"))
        assertFalse(StrmFreeParser.isPlaylist(""))
    }

    @Test fun plotSaysWhenAndOnWhat() {
        val live = streams.first { it.key == "golden-state-warriors-vs-new-orleans-pelicans" }
        assertEquals("NBA · Live now", StrmFreeParser.plot(live, now))
        val withBroadcast = live.copy(sources = listOf(SfSource("FHD", "u", true, "TNT Sports 1"), SfSource("HD", "v", true, "TNT Sports 1"), SfSource("SD", "w", true, "Sky Sports")))
        assertEquals("NBA · Live now · On TNT Sports 1, Sky Sports", StrmFreeParser.plot(withBroadcast, now))
        val soon = streams.first { it.key == "skysportscricket" }
        assertEquals("SKY · Scheduled " + utc(soon.timestamp!!), StrmFreeParser.plot(soon, now))
        assertEquals("SKY · Starts " + utc(soon.timestamp!!), StrmFreeParser.plot(soon, soon.timestamp!! - 3_600))
        assertNull(StrmFreeParser.plot(SfStream(), now))
    }
}
