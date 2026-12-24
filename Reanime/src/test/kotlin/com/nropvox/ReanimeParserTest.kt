package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Test

class ReanimeParserTest {
    /** `/api/flix/154587/1?mal=52991` as of 2026-12-24. */
    private val servers = listOf("HD-1" to 1, "HD-2" to 2).flatMap { (name, v) ->
        listOf("sub", "dub").map { RaFlixServer(name, "https://flixcloud.cc/e/rjyccuaq8h5n?v=$v", it) }
    } + RaFlixServer("H-SUB", "https://flixcloud.cc/e/rjyccuaq8h5n?v=3", "sub")

    @Test fun dubOnlyUsesServersListedAsDubbed() {
        assertEquals(listOf("HD-1", "HD-2"), ReanimeParser.embedsFor(servers, dub = true).map { it.serverName })
        assertEquals(listOf("HD-1", "HD-2", "H-SUB"), ReanimeParser.embedsFor(servers, dub = false).map { it.serverName })
    }

    @Test fun urlsSavedOnTheOldDomainStillParse() {
        assertEquals("naruto-bjfend", ReanimeParser.slugOf("https://reanime.to/anime/naruto-bjfend"))
        val watch = ReanimeParser.parseWatchUrl("https://reanime.to/watch/naruto-bjfend?ep=3&al=20&mal=20&lang=dub")!!
        assertEquals(3, watch.episode)
        assertEquals("dub", watch.lang)
    }
}
