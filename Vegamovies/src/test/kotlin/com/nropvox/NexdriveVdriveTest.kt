package com.nropvox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NexdriveVdriveTest {
    @Test fun vdriveFileSaysWhetherItHasItsOwnCopy() {
        // GET two.vegadrive.me/api/file/<id>, 2026-12-24
        val json = """{"name":"x.mp4","status":"active","providers":[{"provider":"pixeldrain","status":"pending"},
            {"provider":"skydrop","status":"ready"}],"media_ready":["download","watch"]}"""
        val file = jacksonObjectMapper().readValue(json, VdFile::class.java)
        assertEquals(listOf("download", "watch"), file.media)
        assertEquals(listOf("pixeldrain" to "pending", "skydrop" to "ready"), file.providers!!.map { it.provider to it.status })
    }

    @Test fun vdrivePrepareUrlIsUnescaped() {
        val page = """const prepareUrl = "https:\/\/two.vegadrive.me\/__vega_bridge\/prepare\/u9L1sc?provider=skydrop";"""
        assertEquals("https://two.vegadrive.me/__vega_bridge/prepare/u9L1sc?provider=skydrop", NexdriveParser.vdrivePrepareUrl(page))
        assertNull(NexdriveParser.vdrivePrepareUrl("<html></html>"))
    }
}
