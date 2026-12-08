package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/**
 * Values from sports4u.st/api responses saved on 2026-12-08 (src/test/resources, recon folder
 * /mnt/AJ/Projects/sports4u.st-recon/samples). The server clock was 2026-12-08T02:55Z.
 */
class Sports4UParserTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private val events get() = Sports4UParser.events(res("events.json"))
    private val utc = TimeZone.getTimeZone("UTC")
    private val watchJson get() = res("watch.json")

    private fun slug(s: String) = events.first { it.slug == s }
    private val cricketLive = "faisalabad-region-vs-lahore-region-whites-2026-12-06"
    private val tennis = "hiroki-moriya-vs-florent-bax-2026-12-08"
    private val finished = "canada-vs-united-arab-emirates-2026-12-07"

    // --- JSON ---------------------------------------------------------------------------------------------------

    @Test fun eventsParseWithStatesAndScores() {
        assertEquals(7, events.size)
        val e = slug(cricketLive)
        assertEquals("espn:cricket:1561011:1561040", e.id)
        assertEquals("cricket", e.sport)
        assertEquals("live", e.status?.state)
        assertEquals("429/6", e.competitors.first { it.role == "home" }.score)
    }

    @Test fun badBodiesGiveNothing() {
        assertTrue(Sports4UParser.events("not json").isEmpty())
        assertTrue(Sports4UParser.events("""{"error":{"status":404}}""").isEmpty())
        assertNull(Sports4UParser.event("""{"error":{"code":"not_found"}}"""))
        assertNull(Sports4UParser.watch("""{"error":{"code":"not_found"}}"""))
        assertNull(Sports4UParser.watchableIds("nope"))
    }

    @Test fun singleEventAndSearch() {
        assertEquals("espn:cricket:1561011:1561040", Sports4UParser.event(res("event.json"))!!.id)
        assertEquals(3, Sports4UParser.searchEvents(res("search.json")).size)
    }

    @Test fun watchableAndPopular() {
        val ids = Sports4UParser.watchableIds(res("watchable.json"))!!
        assertEquals(12, ids.size)
        assertTrue("espn:basketball:nba:401937104" in ids)
        assertEquals(9, Sports4UParser.popularSlugs(res("popular.json")).size)
    }

    // --- URLs ---------------------------------------------------------------------------------------------------

    @Test fun pageUrlsRoundTripTheSlug() {
        val url = Sports4UParser.pageUrl(tennis)
        assertEquals("https://sports4u.st/match/$tennis", url)
        assertEquals(tennis, Sports4UParser.slugOf(url))
        assertEquals(tennis, Sports4UParser.slugOf("$url/?x=1#top"))
        assertNull(Sports4UParser.slugOf("https://sports4u.st/live"))
        assertNull(Sports4UParser.slugOf("https://sports4u.st/match/"))
        assertNull(Sports4UParser.slugOf("https://sports4u.st/match/a/b"))
    }

    @Test fun apiUrlsKeepColonsInIds() {
        assertEquals(
            "https://sports4u.st/api/events/espn:basketball:nba:401937105/watch?lang=en",
            Sports4UParser.watchApiUrl("espn:basketball:nba:401937105")
        )
        assertEquals("https://sports4u.st/api/events/$tennis", Sports4UParser.eventUrl(tennis))
        assertEquals("https://sports4u.st/api/search?q=real+madrid", Sports4UParser.searchUrl(" real madrid "))
        assertEquals(
            "https://sports4u.st/api/events?date=2026-12-08&tz=Asia%2FManila&limit=5000",
            Sports4UParser.eventsUrl("2026-12-08", "Asia/Manila")
        )
    }

    @Test fun redirectsResolveAgainstTheRequest() {
        val watch = "https://sports4u.st/watch/abc/live.m3u8"
        assertEquals(
            "https://edge10.sports4u.st/v/abc/live.m3u8",
            Sports4UParser.resolveRedirect(watch, "https://edge10.sports4u.st/v/abc/live.m3u8")
        )
        assertEquals("https://sports4u.st/v/abc/live.m3u8", Sports4UParser.resolveRedirect(watch, "/v/abc/live.m3u8"))
        assertNull(Sports4UParser.resolveRedirect(watch, null))
        assertNull(Sports4UParser.resolveRedirect(watch, "  "))
        assertNull(Sports4UParser.resolveRedirect(watch, "javascript:alert(1)"))
    }

    // --- Time ---------------------------------------------------------------------------------------------------

    @Test fun isoStartsParse() {
        assertEquals(1796706000000L, Sports4UParser.millis("2026-12-08T05:00:00Z"))
        assertEquals(1796706000000L, Sports4UParser.millis("2026-12-08T05:00:00.000Z"))
        assertNull(Sports4UParser.millis(null))
        assertNull(Sports4UParser.millis("tomorrow"))
    }

    @Test fun dayFollowsTheZoneNotUtc() {
        val now = Sports4UParser.millis("2026-12-08T02:55:00Z")!!
        assertEquals("2026-12-08", Sports4UParser.day(now, 0, utc))
        assertEquals("2026-12-09", Sports4UParser.day(now, 1, utc))
        assertEquals("2026-12-07", Sports4UParser.day(now, 0, TimeZone.getTimeZone("America/Los_Angeles")))
        assertEquals("2026-12-08", Sports4UParser.day(now, 0, TimeZone.getTimeZone("Asia/Manila")))
        assertEquals("2026-12-08", Sports4UParser.day(now, 1, TimeZone.getTimeZone("America/Los_Angeles")))
    }

    // --- Rows ---------------------------------------------------------------------------------------------------

    @Test fun liveRowNeedsFeeds() {
        val withFeeds = setOf("espn:cricket:1561011:1561038")
        assertEquals(listOf("espn:cricket:1561011:1561038"), Sports4UParser.live(events, withFeeds).map { it.id })
        assertTrue(Sports4UParser.live(events, emptySet()).isEmpty())
    }

    @Test fun upcomingKeepsOnlyScheduledInStartOrder() {
        val now = Sports4UParser.millis("2026-12-08T02:55:00Z")!!
        val up = Sports4UParser.upcoming(events, now, 10)
        assertTrue(up.all { Sports4UParser.state(it) == "scheduled" })
        assertEquals(listOf("s365:4907098", "s365:4907643", "s365:4907098"), up.map { it.id })
        assertEquals(1, Sports4UParser.upcoming(events, now, 1).size)
        // A match that started 20 minutes ago is no longer "starting soon".
        assertTrue(Sports4UParser.upcoming(events, Sports4UParser.millis("2026-12-08T03:20:00Z")!!, 10).isEmpty())
    }

    @Test fun sportRowsPutLiveFirstAndDropEnded() {
        val cricket = Sports4UParser.inSport(events, "cricket", emptySet(), 10)
        assertEquals(3, cricket.size)
        assertTrue(cricket.none { it.slug == finished })
        assertTrue(cricket.all { Sports4UParser.isLive(it) })
        assertEquals(3, Sports4UParser.inSport(events, "tennis", emptySet(), 10).size)
        assertEquals(1, Sports4UParser.inSport(events, "tennis", emptySet(), 1).size)
        assertTrue(Sports4UParser.otherSports(events, emptySet(), 10).isEmpty())
    }

    @Test fun popularKeepsTheSiteOrderAndSkipsUnknownSlugs() {
        val got = Sports4UParser.popular(events, listOf("nope", tennis, cricketLive))
        assertEquals(listOf(tennis, cricketLive), got.map { it.slug })
    }

    @Test fun searchOrderLiveFirstAndDeduplicated() {
        val got = Sports4UParser.searchOrder(events)
        assertEquals(6, got.size)
        assertTrue(Sports4UParser.isLive(got.first()))
    }

    // --- Text ---------------------------------------------------------------------------------------------------

    @Test fun titlesShowStateAndLocalStartTime() {
        assertEquals("● Faisalabad Region vs Lahore Region Whites", Sports4UParser.title(slug(cricketLive), utc))
        assertEquals("03:00 Hiroki Moriya vs Florent Bax", Sports4UParser.title(slug(tennis), utc))
        assertEquals("11:00 Hiroki Moriya vs Florent Bax", Sports4UParser.title(slug(tennis), TimeZone.getTimeZone("Asia/Manila")))
        assertTrue(Sports4UParser.title(slug(finished), utc).endsWith("(ended)"))
    }

    @Test fun plotCarriesLeagueScoresAndVenue() {
        val plot = Sports4UParser.plot(slug(cricketLive), utc)
        assertTrue(plot, plot.contains("Quaid-e-Azam Trophy Gold"))
        assertTrue(plot, plot.contains("Faisalabad Region 429/6"))
        assertFalse(plot, plot.contains("\n"))
        assertTrue(plot, plot.contains("National Ground, Islamabad"))
    }

    @Test fun posterIsTheHomeCrest() {
        val e = slug(cricketLive)
        assertEquals(e.competitors.first { it.role == "home" }.logo, Sports4UParser.poster(e))
        assertNotNull(Sports4UParser.poster(e))
    }

    // --- Feeds --------------------------------------------------------------------------------------------------

    @Test fun feedsStartWithTheSitesBest() {
        val watch = Sports4UParser.watch(watchJson)!!
        assertFalse(watch.pending)
        val feeds = Sports4UParser.feeds(watch)
        assertEquals(8, feeds.size)
        assertEquals("ESPN+ 038 · EN", feeds.first().label)
        assertTrue(feeds.first().best)
        assertTrue(feeds.all { it.watchUrl.startsWith("https://sports4u.st/watch/") && it.watchUrl.endsWith("/live.m3u8") })
    }

    @Test fun healthyFeedsComeBeforeUnknownOnes() {
        val feeds = Sports4UParser.feeds(Sports4UParser.watch(watchJson)!!)
        val firstUnknown = feeds.indexOfFirst { !it.good && !it.best }
        assertTrue(firstUnknown > 0)
        assertTrue(feeds.drop(firstUnknown).none { it.good })
        assertEquals(listOf("SOCCER PPV 17 · EN", "SOCCER PPV 16 · EN"), feeds.drop(firstUnknown).map { it.label })
    }

    @Test fun languageAndQualityShowInTheLabel() {
        val labels = Sports4UParser.feeds(Sports4UParser.watch(watchJson)!!).map { it.label }
        assertTrue(labels.toString(), "TeliaPlay SE 18 · SV" in labels)
        assertTrue(labels.toString(), "ESPN+ PPV 24 · EN" in labels)
    }

    @Test fun pendingMatchesHaveNoFeeds() {
        val watch = Sports4UParser.watch(res("watch-pending.json"))!!
        assertTrue(watch.pending)
        assertTrue(Sports4UParser.feeds(watch).isEmpty())
    }

    @Test fun duplicateRefsAndForeignUrlsAreDropped() {
        val json = """{"data":{"pending":false,"best":null,"groups":[{"label":"A","language":"en","streams":[
            {"ref":"r1","streamUrl":"/watch/r1/live.m3u8","channelName":"One","quality":"hd"},
            {"ref":"r1","streamUrl":"/watch/r1/live.m3u8","channelName":"One again","quality":"hd"},
            {"ref":"r2","streamUrl":"https://other.example/x.m3u8","channelName":"Two"},
            {"ref":"","streamUrl":"/watch/x/live.m3u8"},
            {"ref":"r3","streamUrl":"/watch/r3/live.m3u8"}]}]}}"""
        val feeds = Sports4UParser.feeds(Sports4UParser.watch(json)!!)
        assertEquals(listOf("One · EN", "A · EN"), feeds.map { it.label })
    }

    @Test fun qualityRanksAreHintsFromTheProviderLabel() {
        assertEquals(1080, Sports4UParser.feeds(Sports4UParser.watch(watchJson)!!).first { it.label.startsWith("ESPN+ PPV 24") }.quality)
        assertEquals(1080, Sports4UParser.quality("4k"))
        assertEquals(720, Sports4UParser.quality("HD"))
        assertEquals(480, Sports4UParser.quality("sd"))
        assertEquals(Sports4UParser.UNKNOWN_QUALITY, Sports4UParser.quality("raw"))
        assertEquals(Sports4UParser.UNKNOWN_QUALITY, Sports4UParser.quality(null))
    }
}
