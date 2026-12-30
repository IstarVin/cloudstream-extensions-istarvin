package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newLiveSearchResponse
import com.lagradost.cloudstream3.newLiveStreamLoadResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.TimeZone

/**
 * sports4u.st is a Vite/React SPA over a first-party JSON API (`/api/events*`, `/api/events/{id}/watch`). A match's
 * watch answer lists feeds as `/watch/<ref>/live.m3u8`, which 302 to an `edgeNN.sports4u.st` HLS playlist whose
 * segments are root-relative paths that only exist on that edge host. No headers, tokens or DRM are involved.
 */
class Sports4U : MainAPI() {
    override var mainUrl = Sports4UParser.SITE
    override var name = "Sports4U"
    override var lang = "en"
    override val hasMainPage = true
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.Live)

    private val lock = Mutex()
    @Volatile private var cached: Snapshot? = null

    /** Everything the home rows need, fetched once per [SNAPSHOT_TTL_MS] because the app loads all rows in parallel. */
    private class Snapshot(
        val events: List<S4uEvent>,
        val watchable: Set<String>,
        val popular: List<String>,
        val fetchedAt: Long,
    )

    override val mainPage = mainPageOf(
        "live" to "Live now",
        "popular" to "Popular",
        "upcoming" to "Starting soon",
        *Sports4UParser.SPORTS.map { "sport:${it.first}" to it.second }.toTypedArray(),
        "other" to "More sports",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val zone = TimeZone.getDefault()
        val snap = snapshot()
        val items = when {
            page > 1 -> emptyList()
            request.data == "live" -> Sports4UParser.live(snap.events, snap.watchable)
            request.data == "popular" -> Sports4UParser.popular(snap.events, snap.popular)
            request.data == "upcoming" -> Sports4UParser.upcoming(snap.events, System.currentTimeMillis(), UPCOMING_LIMIT)
            request.data == "other" -> Sports4UParser.otherSports(snap.events, snap.watchable, ROW_LIMIT)
            request.data.startsWith("sport:") ->
                Sports4UParser.inSport(snap.events, request.data.removePrefix("sport:"), snap.watchable, ROW_LIMIT)
            else -> emptyList()
        }
        return newHomePageResponse(
            HomePageList(request.name, items.map { it.toSearchResponse(zone) }, isHorizontalImages = false),
            hasNext = false
        )
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        if (query.isBlank() || page > 1) return newSearchResponseList(emptyList(), hasNext = false)
        val zone = TimeZone.getDefault()
        val json = app.get(Sports4UParser.searchUrl(query), timeout = 20L).text
        val items = Sports4UParser.searchOrder(Sports4UParser.searchEvents(json)).map { it.toSearchResponse(zone) }
        return newSearchResponseList(items, hasNext = false)
    }

    private fun S4uEvent.toSearchResponse(zone: TimeZone): SearchResponse =
        newLiveSearchResponse(Sports4UParser.title(this, zone), Sports4UParser.pageUrl(slug!!), TvType.Live) {
            posterUrl = Sports4UParser.poster(this@toSearchResponse)
        }

    override suspend fun load(url: String): LoadResponse {
        val slug = Sports4UParser.slugOf(url) ?: throw ErrorLoadingException("Not a sports4u.st match URL: $url")
        val zone = TimeZone.getDefault()
        val event = cached?.events?.firstOrNull { it.slug == slug }
            ?: get(Sports4UParser.eventUrl(slug))?.let(Sports4UParser::event)
            ?: throw ErrorLoadingException("sports4u.st no longer lists this match")
        return newLiveStreamLoadResponse(event.name.orEmpty().trim(), Sports4UParser.pageUrl(slug), Sports4UParser.pageUrl(slug)) {
            posterUrl = Sports4UParser.poster(event)
            plot = Sports4UParser.plot(event, zone)
            tags = listOfNotNull(event.sport?.replace('-', ' '), event.league?.name).filter { it.isNotBlank() }
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val slug = Sports4UParser.slugOf(data) ?: return false
        // Always ask again: feeds are assigned shortly before kickoff and their refs belong to the live slot.
        val watch = get(Sports4UParser.watchApiUrl(slug))?.let(Sports4UParser::watch) ?: return false
        val feeds = Sports4UParser.feeds(watch).take(MAX_FEEDS)
        if (feeds.isEmpty()) {
            Log.i(name, "$slug: no feeds (pending=${watch.pending})")
            return false
        }
        val gate = Semaphore(PARALLEL_RESOLVES)
        val found = java.util.concurrent.atomic.AtomicBoolean(false)
        coroutineScope {
            feeds.map { feed ->
                async {
                    val url = gate.withPermit { withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { edgeUrl(feed.watchUrl) } } ?: feed.watchUrl
                    callback(newExtractorLink(name, LinkName.of(name, *feed.label.split(" · ").toTypedArray()), url, ExtractorLinkType.M3U8) {
                        referer = ""
                        quality = feed.quality
                    })
                    found.set(true)
                }
            }.awaitAll()
        }
        return found.get()
    }

    /**
     * `/watch/<ref>/live.m3u8` answers 302 to the edge playlist. Its segments are root-relative, so the player must
     * resolve them against the edge host; the redirect is resolved here so that does not depend on the player.
     */
    private suspend fun edgeUrl(watchUrl: String): String? = try {
        val res = app.get(watchUrl, allowRedirects = false, timeout = 8L)
        Sports4UParser.resolveRedirect(watchUrl, res.headers["Location"])
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(name, "redirect: ${e.javaClass.simpleName} ${e.message}")
        null
    }

    private suspend fun snapshot(): Snapshot {
        cached?.takeIf { fresh(it) }?.let { return it }
        return lock.withLock {
            cached?.takeIf { fresh(it) }?.let { return@withLock it }
            val old = cached
            val now = System.currentTimeMillis()
            val zone = TimeZone.getDefault()
            val tz = zone.id
            val fetched = try {
                coroutineScope {
                    val today = async { get(Sports4UParser.eventsUrl(Sports4UParser.day(now, 0, zone), tz)) }
                    val tomorrow = async { get(Sports4UParser.eventsUrl(Sports4UParser.day(now, 1, zone), tz)) }
                    val live = async { get(Sports4UParser.liveUrl(tz)) }
                    val watchable = async { get("${Sports4UParser.API}/events/watchable") }
                    val popular = async { get("${Sports4UParser.API}/events/popular") }
                    val events = (live.await().orEmpty().let(Sports4UParser::events) +
                        today.await().orEmpty().let(Sports4UParser::events) +
                        tomorrow.await().orEmpty().let(Sports4UParser::events)).distinctBy { it.id }
                    Snapshot(
                        events,
                        watchable.await()?.let(Sports4UParser::watchableIds) ?: old?.watchable.orEmpty(),
                        popular.await()?.let(Sports4UParser::popularSlugs).orEmpty(),
                        now,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(name, "snapshot: ${e.javaClass.simpleName} ${e.message}")
                null
            }
            if (fetched == null || fetched.events.isEmpty()) {
                old ?: throw ErrorLoadingException("sports4u.st returned no matches")
            } else {
                fetched.also { cached = it }
            }
        }
    }

    private fun fresh(s: Snapshot) = System.currentTimeMillis() - s.fetchedAt < SNAPSHOT_TTL_MS

    /** The body of an API answer, or null (logged) on an HTTP error or failed request, so one refused list costs only itself. */
    private suspend fun get(url: String): String? = try {
        val res = app.get(url, timeout = 25L)
        if (res.isSuccessful) res.text else null.also { Log.w(name, "HTTP ${res.code} from $url") }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(name, "${e.javaClass.simpleName} ${e.message} from $url")
        null
    }

    companion object {
        private const val SNAPSHOT_TTL_MS = 45_000L
        private const val ROW_LIMIT = 80
        private const val UPCOMING_LIMIT = 60
        private const val MAX_FEEDS = 16
        private const val PARALLEL_RESOLVES = 4
        private const val RESOLVE_TIMEOUT_MS = 8_000L
    }
}
