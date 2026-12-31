package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkNameTest {
    private fun release(text: String) = LinkName.of("Site", release = listOf(text))

    @Test fun labelsGoInBrackets() {
        assertEquals("AnimeX [Kiwi] [DUB]", LinkName.of("AnimeX", "Kiwi", "DUB"))
        assertEquals("BikiniFlix", LinkName.of("BikiniFlix", null, "", "Auto"))
        assertEquals("Site [FSL Server]", LinkName.of("Site", "[FSL Server]", "fsl server"))
    }

    @Test fun hostsStandBehindTheSource() {
        assertEquals("Reanime Kiwi [Dub]", LinkName.of("Reanime", "Dub", host = "Kiwi"))
        assertEquals("FrameX • Vexa", LinkName.of("FrameX", host = "• Vexa"))
        assertEquals("Vegamovies [Pixeldrain]", LinkName.of("Vegamovies", null, host = "[Pixeldrain]"))
        assertEquals("Site", LinkName.of("Site", host = " "))
        // The host already says so.
        assertEquals("4KHDHub HubCloud 10Gbps [Download]", LinkName.of("4KHDHub", "Download", host = "HubCloud 10Gbps [Download]"))
    }

    @Test fun fileLinksCarryTagsAndSize() {
        assertEquals("4KHDHub HubCloud [FSLv2] WEB-DL HEVC X265 ATMOS HDR10+ DV AMZN [14.36 GB]", LinkName.of("4KHDHub", host = "HubCloud [FSLv2]",
            release = listOf("Verity (2026) 2160p HDR10+ DV AMZN WEB-DL HEVC x265 Atmos"), size = "14.36 GB"))
        assertEquals("Vegamovies V-Cloud GD 10 Gbps [Download] [Hindi, English] 1080p WEB-DL X264 [2.3GB]", LinkName.of("Vegamovies",
            "Download", host = "V-Cloud GD 10 Gbps", release = listOf("Runner (2026) {Hindi-English} WEB-DL 1080p x264 [2.3GB]"), height = 1080))
        assertEquals("Site 4K", LinkName.of("Site", height = 2160))
        assertEquals("Site", LinkName.of("Site", height = 0))
    }

    @Test fun sourcesAreOnePerServer() {
        assertEquals("4KHDHub HubCloud [FSLv2]", LinkName.source("4KHDHub", null, host = "HubCloud [FSLv2]"))
        assertEquals("4KHDHub HubCloud 10Gbps [Download]", LinkName.source("4KHDHub", "Download", host = "HubCloud 10Gbps [Download]"))
        assertEquals("Vegamovies V-Cloud GD 10 Gbps [Download]", LinkName.source("Vegamovies", "Download", host = "V-Cloud GD 10 Gbps"))
        // Where the server keeps a file differs from title to title.
        assertEquals("4KHDHub HubCloud [FSL Server]", LinkName.source("4KHDHub", host = "HubCloud [FSL Server (Cloudflare R2)]"))
    }

    @Test fun readsReleaseNames() {
        assertEquals("Site [Hindi, Korean] WEB-DL H264 DDP2.0 AMZN",
            release("100.Days.My.Prince.S01E01.1080p.AMZN.WEB-DL.Hindi.DDP2.0-Korean.DDP2.0.H.264-[OnlyKDrama.top].mkv"))
        assertEquals("Site WEBRIP X264 AAC", release("Yeonae.2005.1080p.WEBRip.x264.AAC-[OnlyKDrama.top].mkv"))
        assertEquals("Site WEB-DL H265 DDP5.1 ATMOS HDR", release("Schindlers List 1993 2160p MA WEB DL H 265 HDR DDP5 1 Atmos HHWEB mkv"))
        assertEquals("Site [Hindi, English] BLURAY H265 DDP5.1",
            release("The Devil Wears Prada 2 (2026) 1080p BluRay [Hindi DDP 5 1 + English DDP 5 1] H 265 (Celdra IvY) mkv"))
        assertEquals("Site [English, Korean] WEB-DL H264", release("Alchemy of Souls S01 E03 1080p WEB DL English Korean ESubs H 264 mkv"))
        assertEquals("Site WEB-DL H264 AAC2.0 HS", release("Bleach S02E04 Heart Of Wolf 720p HS WEB DL AAC2 0 H 264 CFD mkv"))
        assertEquals("Site BLURAY DTS-HD5.1 DV", release("Film 2020 BluRay DTS-HD 5.1 Dolby Vision"))
        assertEquals("Site [Hindi, English] WEB-DL DDP5.1 ATMOS AMZN",
            release("Verity (2026) 1080p AMZN WEB-DL [Hindi AMZN DDP 5.1 640kbps + English DDP Atmos 5.1] ESub.mkv"))
        assertEquals("Site HDCAM", release("Film 2026 1080p HD-CAM x.ts"))
        assertEquals("Site TS X264", release("Film 2026 1080p TS x264"))
        assertEquals("Site 10BIT [180MB]", release("720p · 10bit · 180MB"))
        assertEquals("Site HEVC DUAL MULTI SUBS", release("[Grp] Show - 01 [Dual-Audio][HEVC][Multi Subs].mkv"))
    }

    @Test fun titleWordsAreNotTags() {
        assertEquals("Site WEB-DL", release("The English Patient Uncut 1996 WEB-DL"))
        assertEquals("Site WEB-DL", release("Dual (2022) WEB-DL"))
        assertEquals("Site BLURAY", release("Stan and Camelot BluRay"))
        // Nothing after the year: the tags must be before it.
        assertEquals("Site WEB-DL", release("WEB-DL release of 2024"))
        assertEquals("Site [Korean] X265", release("Show S01 Korean English Subs x265"))
    }

    @Test fun severalTextsMerge() {
        assertEquals("MoviesMod Driveseed [Cloud] [English, Hindi] WEB-DL 10BIT X265 [1.7GB]", LinkName.of("MoviesMod", "Cloud", host = "Driveseed",
            release = listOf("Download Runner (2026) {English-Hindi} 1080p 10bit [1.7GB]", "Runner.2026.1080p.10bit.WEB-DL.x265.mkv")))
    }

    @Test fun resolutionLabels() {
        assertEquals(1080, LinkName.height("1080p"))
        assertEquals(720, LinkName.height("720"))
        assertEquals(2160, LinkName.height("4k"))
        assertNull(LinkName.height("Original"))
        assertNull(LinkName.height(null))
    }
}
