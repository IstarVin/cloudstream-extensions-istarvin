package com.nropvox

import com.nropvox.OnlyKDramaParser.Host
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages saved from onlykdrama.shop and its file hosts on 2026-10-29, scripts and styles stripped (src/test/resources). */
class OnlyKDramaParserTest {
    private val base = "https://onlykdrama.shop"

    private fun page(name: String, uri: String = base): Document =
        Jsoup.parse(javaClass.classLoader!!.getResource(name)!!.readText(), uri)

    @Test fun cloudflareChallengesAreNotParsedAsContent() {
        assertTrue(OnlyKDramaParser.challenged(403, "cloudflare", null, ""))
        assertTrue(OnlyKDramaParser.challenged(503, "Cloudflare-nginx", null, ""))
        assertTrue(OnlyKDramaParser.challenged(200, null, "challenge", ""))
        assertTrue(OnlyKDramaParser.challenged(403, null, null,
            "<title>Just a moment...</title><script src='/cdn-cgi/challenge-platform/h/g/orchestrate/chl_page/v1'></script>"))
        assertFalse(OnlyKDramaParser.challenged(200, "cloudflare", null, page("show-100-days.html").html()))
        assertFalse(OnlyKDramaParser.challenged(404, "cloudflare", null, "Page not found"))
        assertFalse(OnlyKDramaParser.challenged(403, "nginx", null, "Forbidden"))
        assertFalse(OnlyKDramaParser.challenged(200, "cloudflare", null,
            "<title>Drama</title><script src='/cdn-cgi/challenge-platform/turnstile.js'></script>"))
    }

    @Test fun browserCookiesPreserveEqualsInClearance() {
        assertEquals(mapOf("cf_clearance" to "abc=def==", "session" to "xyz"),
            OnlyKDramaParser.cookies(" cf_clearance=abc=def==; session=xyz; empty=; invalid"))
        assertTrue(OnlyKDramaParser.cookies("").isEmpty())
    }

    @Test fun verificationRequiresANewClearance() {
        assertFalse(OnlyKDramaParser.freshClearance("cf_clearance=rejected; session=other", "rejected"))
        assertFalse(OnlyKDramaParser.freshClearance("session=other", "rejected"))
        assertFalse(OnlyKDramaParser.freshClearance("cf_clearance=", null))
        assertTrue(OnlyKDramaParser.freshClearance("cf_clearance=renewed", "rejected"))
        assertTrue(OnlyKDramaParser.freshClearance("cf_clearance=first", null))
    }

    @Test fun aMovedSiteIsFollowedToItsNewDomain() {
        val saved = "https://onlykdrama.shop/drama/100-days/?s=a%20b"
        val now = "https://onlykdrama.love/drama/100-days/?s=a%20b"
        assertEquals("onlykdrama.love", OnlyKDramaParser.movedHost(saved, now))
        assertEquals(now, OnlyKDramaParser.onHost(saved, "onlykdrama.love"))
        assertEquals("https://onlykdrama.love", OnlyKDramaParser.onHost("https://onlykdrama.shop", "onlykdrama.love"))
        assertEquals(saved, OnlyKDramaParser.onHost(saved, null))
        // The same host, or a redirect to some other page, is not a move.
        assertNull(OnlyKDramaParser.movedHost(now, now))
        assertNull(OnlyKDramaParser.movedHost(saved, "https://parked.example/"))
    }

    @Test fun restFallbackKeepsTitleAndPlayableEpisodes() {
        val full = page("show-100-days.html")
        val content = full.selectFirst("div[itemprop=description]")!!.html()
        val doc = OnlyKDramaParser.restDocument(OkRestPost(
            content = OkRendered(content), title = OkRendered("100 Days My Prince (2018) Hindi Korean Drama")
        ), "$base/drama/100-days-my-prince-2018-hindi-korean-drama/")!!
        assertEquals(OnlyKDramaParser.title(full), OnlyKDramaParser.title(doc))
        assertEquals(2018, OnlyKDramaParser.year(doc))
        assertEquals(OnlyKDramaParser.entries(full), OnlyKDramaParser.entries(doc))
        assertEquals(OnlyKDramaParser.plot(full), OnlyKDramaParser.plot(doc))
    }

    @Test fun restTitleIsDecodedAndMissingContentIsRejected() {
        val doc = OnlyKDramaParser.restDocument(OkRestPost(
            content = OkRendered("<p>Synopsis</p>"), title = OkRendered("Dali &amp; Cocky Prince (2021)")
        ), base)!!
        assertEquals("Dali & Cocky Prince (2021)", OnlyKDramaParser.title(doc))
        assertNull(OnlyKDramaParser.restDocument(OkRestPost(), base))
        assertNull(OnlyKDramaParser.restDocument(OkRestPost(content = OkRendered("")), base))
    }

    @Test fun archiveCardsSkipSidebar() {
        val doc = page("archive-drama-p2.html")
        val cards = OnlyKDramaParser.cards(doc, base)
        assertEquals(60, cards.size)
        val lucky = cards.first()
        assertEquals("Lucky’s First Love (2019) Hindi Chinese Drama", lucky.title)
        assertEquals("https://onlykdrama.shop/drama/luckys-first-love-2019-hindi-chinese-drama/", lucky.url)
        assertEquals("https://image.tmdb.org/t/p/w342/bbG6odHs2A5uXJKN0iH2TFbdID5.jpg", lucky.poster)
        assertEquals(2019, lucky.year)
        assertFalse(lucky.movie)
        assertTrue(OnlyKDramaParser.hasNext(doc))
    }

    @Test fun searchCardsCarryType() {
        val doc = page("search-prince.html")
        val cards = OnlyKDramaParser.cards(doc, base)
        assertEquals(60, cards.size)
        assertEquals("Princess Silver (2019) Hindi Chinese Drama", cards.first().title)
        assertEquals("https://image.tmdb.org/t/p/w342/nGHIcpN52RhRaW4UAb3jU46JSh3.jpg", cards.first().poster)
        assertEquals(2019, cards.first().year)
        assertTrue(cards.any { it.movie && "/movies/" in it.url })
        assertTrue(cards.none { !it.movie && "/movies/" in it.url })
        assertTrue(OnlyKDramaParser.hasNext(doc))
    }

    @Test fun lazyLoadedPostersUseTheRealUrl() {
        val svg = "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 200 300'%3E%3C/svg%3E"
        val doc = Jsoup.parse("""<article class="item tvshows"><div class="poster"><img src="$svg" data-lazy-src="https://image.tmdb.org/t/p/w185/abc.jpg" class="kd-lazy-loading"></div>
            <div class="data"><h3><a href="https://onlykdrama.shop/drama/x/">The Art of Sarah (2026) Korean Drama</a></h3></div></article>
            <article class="item tvshows"><div class="poster"><img src="$svg"></div><div class="data"><h3><a href="https://onlykdrama.shop/drama/y/">No Art (2026)</a></h3></div></article>""", base)
        val cards = OnlyKDramaParser.cards(doc, base)
        assertEquals("https://image.tmdb.org/t/p/w342/abc.jpg", cards[0].poster)
        assertEquals(null, cards[1].poster)
    }

    @Test fun cleanTitlesForMatching() {
        assertEquals("100 Days My Prince", OnlyKDramaParser.cleanTitle("100 Days My Prince (2018) Hindi Korean Drama"))
        assertEquals("Dali & Cocky Prince", OnlyKDramaParser.cleanTitle("Dali & Cocky Prince (2021) Hindi Dubbed Drama"))
        assertEquals("My Mighty Princess", OnlyKDramaParser.cleanTitle("My Mighty Princess (2008) Korean Movie"))
        assertEquals("The Prince of Tennis ~ Match! Tennis Juniors ~",
            OnlyKDramaParser.cleanTitle("The Prince of Tennis ~ Match! Tennis Juniors ~ (2019) Chinese Drama"))
        assertEquals("Queen of Tears", OnlyKDramaParser.cleanTitle("Queen of Tears Korean Drama"))
        assertEquals("Where the Mask Ends", OnlyKDramaParser.cleanTitle("Where the Mask Ends EP 25"))
        assertEquals("Where the Mask Ends", OnlyKDramaParser.cleanTitle("Where the Mask Ends Episode 3-6"))
        assertEquals("Episode", OnlyKDramaParser.cleanTitle("Episode"))
        val names = OnlyKDramaParser.cards(page("search-prince.html"), base).map { OnlyKDramaParser.cleanTitle(it.title) }
        assertTrue("Surplus Princess" in names)
        assertTrue("Hwa Jung, the Princess of Light" in names)
    }

    @Test fun hostsAreMatchedByLabel() {
        assertEquals(Host.HUBCLOUD, OnlyKDramaParser.host("https://hubcloud.ist/video/pdafr1qpwxqdx2t"))
        assertEquals(Host.HUBCLOUD, OnlyKDramaParser.host("https://hubcloud.one/drive/abc"))
        assertEquals(Host.XCLOUD, OnlyKDramaParser.host("https://new11.xcloud.asia/efca13510bad79f"))
        assertEquals(Host.GDFLIX, OnlyKDramaParser.host("https://gdflix.dev/file/hUDtTg5tFffO6yf"))
        assertEquals(Host.OTHER, OnlyKDramaParser.host("https://gdflix.dev/pack/S1ShSWzJG5"))
        assertEquals(Host.DIRECT, OnlyKDramaParser.host("https://fsl.bawoy82668.workers.dev/download.aspx?file=DJtw&expiry=Ip"))
        assertEquals(Host.PIXELDRAIN, OnlyKDramaParser.host("https://pixeldrain.dev/u/Um5bZwzB"))
        assertEquals(Host.OTHER, OnlyKDramaParser.host("https://tmbcloud.dev/download/UI0Q9A"))
        assertEquals(Host.OTHER, OnlyKDramaParser.host("https://new4.filepress.baby/file/6a35a551a43515bfd1ef8204"))
        assertEquals(Host.OTHER, OnlyKDramaParser.host("https://onlykdrama.shop/how-to-download/"))
    }

    @Test fun showDetails() {
        val doc = page("show-100-days.html")
        assertEquals("100 Days My Prince (2018) Hindi Korean Drama", OnlyKDramaParser.title(doc))
        assertEquals("https://image.tmdb.org/t/p/w500/hzrcHzm5AgPZUVyyW5reAj2jHsy.jpg", OnlyKDramaParser.poster(doc))
        assertEquals(2018, OnlyKDramaParser.year(doc))
        assertEquals(81821, OnlyKDramaParser.tmdbId(doc))
        assertEquals(8.0, OnlyKDramaParser.rating(doc)!!, 0.01)
        assertEquals("https://www.youtube.com/watch?v=iBr2LKzW414", OnlyKDramaParser.trailer(doc))
        assertEquals(false, OnlyKDramaParser.ongoing(doc))
        val genres = OnlyKDramaParser.genres(doc)
        assertTrue("Historical" in genres && "Hindi Dubbed Drama" in genres)
        assertFalse("Completed" in genres)
        val plot = OnlyKDramaParser.plot(doc)!!
        assertTrue(plot.startsWith("Yi Yul, Crown Prince of Joseon"))
        assertTrue("Native Title" in plot)
        assertFalse("Download" in plot)
    }

    @Test fun currentLayoutEpisodes() {
        val entries = OnlyKDramaParser.entries(page("show-100-days.html"))
        // 16 episodes × (5 HubCloud + 5 XCloud releases); TMBCloud is captcha-gated and dropped.
        val episodes = entries.filter { it.episode != null }
        assertEquals(160, episodes.size)
        assertEquals((1..16).toList(), episodes.map { it.episode!! }.distinct().sorted())
        assertTrue(episodes.all { it.season == 1 })
        assertEquals(10, episodes.count { it.episode == 5 })
        // The two GDFlix season packs are /file/ links without an episode number.
        assertEquals(2, entries.count { it.episode == null })
        val first = episodes.first().file
        assertEquals("https://hubcloud.ist/video/pdafr1qpwxqdx2t", first.url)
        assertEquals("5.04 GB", first.size)
        assertTrue(first.name.startsWith("100.Days.My.Prince.S01E01.1080p"))
    }

    @Test fun olderLayoutGroupsByEpisodeHeading() {
        val entries = OnlyKDramaParser.entries(page("show-bloody-flower.html"))
        val episodes = entries.filter { it.episode != null }
        assertEquals((1..8).toList(), episodes.map { it.episode!! }.distinct().sorted())
        val hosts = episodes.filter { it.episode == 1 }.map { OnlyKDramaParser.host(it.file.url) }.toSet()
        assertEquals(setOf(Host.DIRECT, Host.HUBCLOUD, Host.GDFLIX), hosts)
    }

    @Test fun movieFiles() {
        val doc = page("movie-yeonae.html")
        assertTrue(OnlyKDramaParser.isMovie("https://onlykdrama.shop/movies/love-is-a-crazy-thing-2005-korean-movie/"))
        val files = OnlyKDramaParser.entries(doc).map { it.file }
        // 2 HubCloud + 3 XCloud; TMBCloud, FileDitch and FilePress are not resolvable.
        assertEquals(5, files.size)
        assertEquals(setOf(Host.HUBCLOUD, Host.XCLOUD), files.map { OnlyKDramaParser.host(it.url) }.toSet())
        assertEquals("1.69 GB", files.first().size)
        assertEquals(1080, OnlyKDramaParser.quality(files.first().name))
    }

    @Test fun releaseLabels() {
        assertEquals(
            "1080p AMZN WEB-DL Hindi DDP2.0-Korean DDP2.0 H.264",
            OnlyKDramaParser.release("100.Days.My.Prince.S01E01.1080p.AMZN.WEB-DL.Hindi.DDP2.0-Korean.DDP2.0.H.264-[OnlyKDrama.top].mkv"),
        )
        assertEquals("1080p WEBRip x264 AAC", OnlyKDramaParser.release("Yeonae.2005.1080p.WEBRip.x264.AAC-[OnlyKDrama.top].mkv"))
        assertEquals(540, OnlyKDramaParser.quality("Robber.S01E01.540p.NF.WEB-DL.x265-SiN"))
    }

    @Test fun hubcloudVideoPageLeadsToServerList() {
        val next = NexdriveParser.hubcloudNext(page("hubcloud-video.html", "https://hubcloud.ist/video/pdafr1qpwxqdx2t"))!!
        assertTrue(next.startsWith("https://gamerxyt.com/hubcloud.php?host=hubvid&id=pdafr1qpwxqdx2t&token="))
        val mirrors = NexdriveParser.mirrors(page("hubcloud-servers.html")).toMap()
        assertEquals("https://pixeldrain.dev/u/Um5bZwzB", mirrors["PixelServer:2"])
        assertTrue(mirrors["Server : 10Gbps"]!!.startsWith("https://gpdl2.hubcloud.ist/?id="))
    }

    @Test fun gdflixPixeldrain() {
        assertEquals("https://pixeldrain.dev/u/nBkDmmQF", OnlyKDramaParser.gdflixPixeldrain(page("gdflix-file.html")))
    }

    @Test fun xcloudChain() {
        val servers = OnlyKDramaParser.xcloudServers(page("xcloud-landing.html", "https://xcloud.tattoo/efca13510bad79f"))!!
        assertTrue(servers.startsWith("https://xcloud1.lol/efca13510bad79f?token="))
        val mirrors = OnlyKDramaParser.xcloudMirrors(page("xcloud-servers.html"), servers)
        assertEquals(listOf("Cloud", "20GBPS"), mirrors.map { it.first })
        assertTrue(mirrors.all { it.second.startsWith("https://xcloud1.lol/apis/cloud") })
        assertNull(OnlyKDramaParser.xcloudServers(page("gdflix-file.html")))
    }

    // Posts of the redesigned template (2026-12-08): scripts, styles and the subtitle box stripped.

    @Test fun redesignedPostDetails() {
        val doc = page("post-crash-s2.html")
        assertEquals("Crash Season 2 EP 7", OnlyKDramaParser.title(doc))
        assertEquals("Crash Season 2", OnlyKDramaParser.cleanTitle(OnlyKDramaParser.title(doc)!!))
        assertEquals("https://image.tmdb.org/t/p/w500/7PbecqJmo620ngl4X3hW0Ht6WVI.jpg", OnlyKDramaParser.poster(doc))
        assertEquals(true, OnlyKDramaParser.ongoing(doc))
        assertEquals(10.0, OnlyKDramaParser.rating(doc)!!, 0.01)
        assertTrue(OnlyKDramaParser.plot(doc)!!.startsWith("Follows the T.C.I. team"))
        val genres = OnlyKDramaParser.genres(doc)
        assertTrue("Korean Drama" in genres && "Crime" in genres)
        assertTrue(genres.none { it.contains("File") || it == "Ongoing" || it == "Koren Drama" })
        assertEquals(false, OnlyKDramaParser.ongoing(page("post-if-wishes.html")))
        assertEquals(2026, OnlyKDramaParser.year(page("post-if-wishes.html")))
    }

    @Test fun redesignedEpisodesComeFromTheDirectoryRows() {
        val entries = OnlyKDramaParser.entries(page("post-crash-s2.html"))
        assertTrue(entries.all { it.episode != null && it.season == 2 })
        assertEquals((1..7).toList(), entries.map { it.episode!! }.distinct().sorted())
        // 33 releases × (HubCloud + XCloud); TMBCloud and Drivenext are not resolvable.
        assertEquals(66, entries.size)
        assertEquals(setOf(Host.HUBCLOUD, Host.XCLOUD), entries.map { OnlyKDramaParser.host(it.file.url) }.toSet())
        val first = entries.first()
        assertEquals("https://hubcloud.mov/video/wh4t49h419znhov", first.file.url)
        assertEquals("Crash.S02E01.480p.10bit.DSNP.WEB-DL.x265-[OnlyKDrama.top].mkv", first.file.name)
        assertEquals("175.24 MB", first.file.size)
        assertEquals(480, OnlyKDramaParser.quality(first.file.name))
        assertEquals("480p 10bit DSNP WEB-DL x265", OnlyKDramaParser.release(first.file.name))
        assertEquals("https://new12.xcloud.asia/941a0addcee4927", entries[1].file.url)
    }

    @Test fun redesignedPacksAndCaptchaHostsAreDropped() {
        val entries = OnlyKDramaParser.entries(page("post-if-wishes.html"))
        assertEquals((1..8).toList(), entries.map { it.episode!! }.distinct().sorted())
        // The `Packs & ZIPs` pane holds GDFlix /pack/ links and a HubCloud drive folder: never an episode.
        assertTrue(entries.none { "/pack/" in it.file.url || "/drive/" in it.file.url })
        assertTrue(entries.any { OnlyKDramaParser.host(it.file.url) == Host.GDFLIX })
        assertTrue(entries.none { "filepress" in it.file.url })
    }

    @Test fun redesignedMovieFiles() {
        val doc = page("post-colony-movie.html", "$base/movies/colony-2026-hindi-korean-movie/")
        assertEquals("Colony", OnlyKDramaParser.cleanTitle(OnlyKDramaParser.title(doc)!!))
        val entries = OnlyKDramaParser.entries(doc)
        assertTrue(entries.isNotEmpty() && entries.all { it.episode == null && it.season == null })
        assertEquals(setOf(Host.HUBCLOUD, Host.XCLOUD, Host.GDFLIX), entries.map { OnlyKDramaParser.host(it.file.url) }.toSet())
        val first = entries.first().file
        assertEquals("952.18 MB", first.size)
        assertEquals(720, OnlyKDramaParser.quality(first.name))
        assertTrue(entries.none { "\u00C2" in it.file.name })
        assertTrue(entries.any { "LUCi ~ r00t[QxR]" in it.file.name })
        assertEquals(setOf(720, 1080, 2160), entries.map { OnlyKDramaParser.quality(it.file.name) }.toSet())
    }

    @Test fun xcloudChainAfterTheDomainMove() {
        val servers = OnlyKDramaParser.xcloudServers(page("xcloud-landing-2026-12.html", "https://xcloud1.space/cf518957fd80c71"))!!
        assertTrue(servers.startsWith("https://xcloud1.sbs/cf518957fd80c71?token="))
        // Only the R2 mirror: 10Gbps is a Google Photos page, Telegram needs the bot and Server answers 403.
        val mirrors = OnlyKDramaParser.xcloudMirrors(page("xcloud-servers-2026-12.html"), servers)
        assertEquals(listOf("Cloud"), mirrors.map { it.first })
        assertTrue(mirrors.single().second.startsWith("https://xcloud1.sbs/redirect/cloud/"))
    }

    @Test fun redesignedSearchCards() {
        val doc = page("search-spooky-2026-12.html")
        val cards = OnlyKDramaParser.cards(doc, base)
        assertEquals(28, cards.size)
        val first = cards.first()
        assertEquals("Spooky in Love (2026) Korean Drama", first.title)
        assertEquals("https://onlykdrama.shop/drama/spooky-in-love-2026-korean-drama/", first.url)
        assertEquals("https://image.tmdb.org/t/p/w342/acVOH8Pr5LEZ7WKZCbzwNuHVr9x.jpg", first.poster)
        assertEquals(2026, first.year)
        assertFalse(first.movie)
        assertEquals("Spooky in Love", OnlyKDramaParser.cleanTitle(first.title))
        assertTrue(cards.any { it.movie && "/movies/" in it.url })
        assertTrue(cards.none { it.poster == null || it.poster.startsWith("data:") })
        assertTrue(OnlyKDramaParser.hasNext(doc))
    }
}
