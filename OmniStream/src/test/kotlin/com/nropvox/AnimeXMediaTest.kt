package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnimeXMediaTest {
    private val token = "v1.eyJ1Ijoi_x-9." + "0a".repeat(32)

    @Test fun tokensBecomeUrls() {
        assertEquals("https://sc.123movieshd.se/uwu/$token/master.txt", AnimeXMedia.stream("yuki", token))
        assertEquals("https://sv.123movieshd.se/uwu/$token/master.txt", AnimeXMedia.stream("zuna", token))
        assertEquals("https://sc.123movieshd.se/uwu/$token/asset.txt#.vtt", AnimeXMedia.track("kite", token))
    }

    @Test fun urlsPassAndAnythingElseIsSkipped() {
        assertEquals("https://s-91.megavid.se/a.m3u8", AnimeXMedia.stream("nero", "https://s-91.megavid.se/a.m3u8"))
        assertNull(AnimeXMedia.stream("yuki", "v2.something"))
    }
}
