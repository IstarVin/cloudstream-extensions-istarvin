package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Samples are `__data.json` bodies of miruro.cx saved on 2026-12-24, trimmed to a few entries. */
class MiruroParserTest {
    private fun page(name: String) =
        (SvelteData.parse(javaClass.getResource("/$name")!!.readText()) as SvelteData.Result.Page).data

    @Test fun latestRowsAreListsPerAudio() {
        val home = page("home.ndjson")
        val sub = MiruroParser.latest(home, dub = false)
        assertEquals(listOf("uPCFXxz7Gp2nUZRJbfZ3PZWFH3m0Ra4l"), sub.map { it.animeId })
        assertEquals("A Returner's Magic Should be Special Season 2", sub.single().title?.preferred())
        assertEquals(12, sub.single().episodeCounts?.subbed())
        assertEquals(2, MiruroParser.latest(home, dub = true).size)
    }

    @Test fun watchPageGivesEpisodeDetails() {
        val episodes = MiruroParser.episodes(page("watch-frieren.ndjson"))
        assertEquals(setOf(1, 2), episodes.keys)
        val first = episodes.getValue(1)
        assertEquals("The Journey's End", first.title)
        assertEquals("2023-09-29", first.airDate)
        assertEquals(1800, first.duration)
        assertEquals("https://image.tmdb.org/t/p/original/7SfqQVmW125ugsktoRVTnRXpAkd.jpg", first.image)
    }

    @Test fun watchPageSourcesAreOnlyForTheEpisodeAsked() {
        val watch = page("watch-frieren.ndjson")
        val sources = MiruroParser.sources(watch, 1)!!
        assertEquals("ssub", sources["tracks"][0]["track"].asText())
        assertEquals("sun", sources["tracks"][0]["providers"][0]["provider"].asText())
        assertEquals("sun", sources["providerOrder"][0].asText())
        assertNull(MiruroParser.sources(watch, 999))
    }
}
