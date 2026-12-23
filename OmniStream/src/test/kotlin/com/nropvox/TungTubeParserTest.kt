package com.nropvox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hand-written answers with the fields the site's app.js (v126) reads; not captured from the live API. */
class TungTubeParserTest {
    private fun hash(char: Char) = char.toString().repeat(40)

    private val list = """{"items":[
        {"info_hash":"${hash('a')}","magnet":"magnet:?xt=a","title":"Film 2010 1080p WEB","quality":"1080p","size":4200000000,"source":"WEB-DL","cached":true,"browser":true},
        {"info_hash":"${hash('b')}","title":"Film 2010 1080p BluRay","quality":"1080p","cached":true},
        {"info_hash":"${hash('c')}","title":"Film 2010 2160p","cached":true},
        {"info_hash":"${hash('d')}","title":"Film 2010 720p","quality":"720p","cached":false,"seeders":90},
        {"info_hash":"../x","title":"Bad","cached":true},
        {"title":"No hash","cached":true}]}"""
    private val movie = OmniLink(id = 27205, type = "movie", title = "Film", year = 2010)

    @Test fun streamsUrls() {
        assertEquals("https://media.tung.download/api/streams/movie/27205?hevc=1", TungTubeParser.streamsUrl("movie", 27205, null, null))
        assertEquals("https://media.tung.download/api/streams/tv/1396?season=1&episode=2&hevc=1", TungTubeParser.streamsUrl("tv", 1396, 1, 2))
    }

    @Test fun picksOneCachedReleasePerQuality() {
        val releases = TungTubeParser.releases(list)
        assertEquals(4, releases.size)
        assertEquals(listOf(hash('c'), hash('a')), TungTubeParser.picks(releases).map { it.infoHash })
    }

    @Test fun nothingToPlay() {
        assertTrue(TungTubeParser.releases("""{"not_out":true,"in_cinemas":true}""").isEmpty())
        assertTrue(TungTubeParser.releases("""{"items":null}""").isEmpty())
        assertTrue(TungTubeParser.releases("<html>429 Too Many Requests</html>").isEmpty())
        assertNull(TungTubeParser.ready("""{"state":"preparing","status":"queued","progress":0.1}"""))
        assertNull(TungTubeParser.ready("""{"state":"error","message":"x"}"""))
        assertNull(TungTubeParser.ready("""{"state":"ready"}"""))
        assertNull(TungTubeParser.ready("<html>"))
    }

    @Test fun playBodies() {
        val release = TungTubeParser.releases(list).first()
        val body = jacksonObjectMapper().readTree(TungTubeParser.playBody(release, movie))
        assertEquals(hash('a'), body["info_hash"].asText())
        assertEquals("movie", body["media"].asText())
        assertFalse(body.has("season"))
        val episode = jacksonObjectMapper().readTree(TungTubeParser.playBody(release, movie.copy(type = "tv", season = 1, episode = 2)))
        assertEquals(2, episode["episode"].asInt())
        assertEquals("Film S1:E2", episode["label"].asText())
    }

    @Test fun readyAnswer() {
        val release = TungTubeParser.releases(list).first()
        val ready = TungTubeParser.ready("""{"state":"ready","url":"https://v.tung.download/v/tok/Film.mkv","file":"Film.mkv",
            "torrent_id":7,"subtitles":[{"id":3,"name":"English.srt"},{"name":"no id"}]}""")!!
        assertEquals("https://v.tung.download/v/tok/Film.mkv", ready.url)
        assertEquals(listOf("English.srt" to "https://media.tung.download/api/subtitle/7/3"), ready.subtitles)
        assertEquals("TungTube 1080p WEB-DL 4.2 GB", TungTubeParser.linkName("TungTube", release, ready))
    }

    @Test fun swappedReleaseIsLabelledByItsFile() {
        val release = TungTubeParser.releases(list).first()
        val ready = TungTubeParser.ready("""{"state":"ready","url":"/v/tok/Film.720p.mp4?x=1","raced":"${hash('d')}"}""")!!
        assertEquals("https://media.tung.download/v/tok/Film.720p.mp4?x=1", ready.url)
        assertEquals(720, TungTubeParser.heightOf(release, ready))
        assertEquals("TungTube 720p", TungTubeParser.linkName("TungTube", release, ready))
    }
}
