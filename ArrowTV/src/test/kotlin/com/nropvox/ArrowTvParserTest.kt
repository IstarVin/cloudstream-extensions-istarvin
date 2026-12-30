package com.nropvox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Responses saved from punkflix.net, proxy.yenime.net and proxy1.flikhub.net on 2026-12-07 (src/test/resources). */
class ArrowTvParserTest {
    private fun text(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private val mapper = jacksonObjectMapper()

    private val movie = ArrowTvLink(550, "movie")
    private val episode = ArrowTvLink(1396, "tv", 1, 1)

    @Test fun backendUrlsFollowThePlayersTemplates() {
        assertEquals("https://punkflix.net/movie/550.json", ArrowTvParser.punkflixUrl(movie))
        assertEquals("https://punkflix.net/tv/1396/1/1.json", ArrowTvParser.punkflixUrl(episode))
        assertEquals("https://proxy.yenime.net/movie?id=550&mode=json&sources=zendaya&hevc=1", ArrowTvParser.yenimeUrl(movie, "zendaya"))
        assertEquals(
            "https://proxy1.flikhub.net/tv?id=1396&season=1&episode=1&mode=json&sources=sadie&hevc=1",
            ArrowTvParser.flikhubUrl(episode, "sadie")
        )
        // A show without a season/episode falls back to the movie shape rather than building a broken URL.
        assertEquals("https://punkflix.net/movie/1396.json", ArrowTvParser.punkflixUrl(ArrowTvLink(1396, "tv")))
    }

    @Test fun punkflixMovieIsUltrawide4kAndQualityComesFromTheWidth() {
        val response = mapper.readValue<ArrowTvPunkflix>(text("punkflix-movie-550.json"))
        // 3840x1600: its height would say 1440p.
        assertEquals(2160, ArrowTvParser.qualityFromResolution(response.quality?.resolution))
        assertTrue(response.stream!!.hls!!.startsWith("https://media.punkflix.net/s/"))
        assertEquals(ArrowTvParser.Media.HLS, ArrowTvParser.mediaOf(response.stream!!.hls!!))
        assertEquals(ArrowTvParser.Media.FILE, ArrowTvParser.mediaOf(response.stream!!.remux!!))
        assertEquals(true, response.remuxPlayable)
    }

    @Test fun resolutionsMapByWidth() {
        assertEquals(2160, ArrowTvParser.qualityFromResolution("3840x2160"))
        assertEquals(1080, ArrowTvParser.qualityFromResolution("1920x1080"))
        assertEquals(1080, ArrowTvParser.qualityFromResolution("1920x800"))
        assertEquals(720, ArrowTvParser.qualityFromResolution("1280x720"))
        assertEquals(480, ArrowTvParser.qualityFromResolution("854x480"))
        assertEquals(360, ArrowTvParser.qualityFromResolution("640x360"))
        assertNull(ArrowTvParser.qualityFromResolution(null))
        assertNull(ArrowTvParser.qualityFromResolution("unknown"))
    }

    @Test fun punkflixEpisodeHasAnHlsLink() {
        val response = mapper.readValue<ArrowTvPunkflix>(text("punkflix-tv-1396-1-1.json"))
        assertEquals(1080, ArrowTvParser.qualityFromResolution(response.quality?.resolution))
        assertNotNull(response.stream?.hls ?: response.stream?.original)
    }

    @Test fun punkflixSubtitlesAreNamedByLanguage() {
        val subtitles = mapper.readValue<ArrowTvPunkflix>(text("punkflix-movie-550.json")).subtitles!!
        assertEquals(listOf("English", "English (SDH)", "Hindi"), subtitles.map { ArrowTvParser.punkflixSubtitleName(it) })
        assertEquals("Unknown", ArrowTvParser.languageName(null))
        assertEquals("xyz", ArrowTvParser.languageName("xyz"))
        assertEquals("French", ArrowTvParser.languageName("fra"))
    }

    @Test fun zendayaIsDashWithTheHeightInItsPath() {
        val movieSource = mapper.readValue<ArrowTvProxyResponse>(text("zendaya-movie-550.json")).source!!
        assertEquals("dash", movieSource.type)
        assertEquals(ArrowTvParser.Media.DASH, ArrowTvParser.mediaOf(movieSource.url!!, movieSource.type))
        assertEquals(480, ArrowTvParser.dashQuality(movieSource.url!!))
        val episodeSource = mapper.readValue<ArrowTvProxyResponse>(text("zendaya-tv-1396-1-1.json")).source!!
        assertEquals(1080, ArrowTvParser.dashQuality(episodeSource.url!!))
        assertNull(ArrowTvParser.dashQuality("https://proxy.yenime.net/manifest.mpd?url=https%3A%2F%2Fcdn.example%2Findex.mpd"))
    }

    @Test fun flikhubRepeatsQualitiesPerMirrorAndOnePerLabelRemains() {
        val sadie = mapper.readValue<ArrowTvProxyResponse>(text("flikhub-sadie-550.json")).source!!
        assertTrue(sadie.qualities!!.size > 2)
        val distinct = ArrowTvParser.distinctQualities(sadie.qualities)
        // The 480P entries are the same 720 playlists again.
        assertEquals(listOf("720P"), distinct.map { it.quality })
        assertEquals(720, ArrowTvParser.flikhubQuality(distinct.first().copy(quality = "1080P")))
        assertEquals(480, ArrowTvParser.flikhubQuality(ArrowTvProxyQuality("480P", "https://host.example/a.m3u8", "hls")))
        // Sadie's proxy URLs have no extension; they are still playlists.
        assertEquals(ArrowTvParser.Media.HLS, ArrowTvParser.mediaOf(distinct.first().url!!, distinct.first().type))
    }

    @Test fun berlinOffersAnAutoMaster() {
        val berlin = mapper.readValue<ArrowTvProxyResponse>(text("flikhub-berlin-550.json")).source!!
        val distinct = ArrowTvParser.distinctQualities(berlin.qualities)
        assertEquals(listOf("Auto"), distinct.map { it.quality })
        assertNull(ArrowTvParser.qualityFromLabel("Auto"))
        assertEquals(1080, ArrowTvParser.qualityFromLabel("1080P"))
        assertEquals(720, ArrowTvParser.qualityFromLabel("720p"))
    }

    @Test fun vdrkSubtitleVariantsAreCutToOnePerLanguage() {
        val subtitles = mapper.readValue<ArrowTvProxyResponse>(text("flikhub-sadie-550.json")).subtitles!!
        val distinct = ArrowTvParser.distinctSubtitles(subtitles)
        assertTrue(subtitles.size > distinct.size)
        val names = distinct.map { ArrowTvParser.subtitleName(it) }
        assertEquals(names.size, names.map { it.lowercase() }.toSet().size)
        assertTrue("Czech" in names)
        // The inline data: URI track ("Vylian") is dropped.
        assertFalse("Vylian" in names)
        assertFalse(names.any { it.last().isDigit() })
        assertTrue(distinct.all { it.file!!.startsWith("https://") })
    }
}
