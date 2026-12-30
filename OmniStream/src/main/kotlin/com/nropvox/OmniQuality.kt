package com.nropvox

import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * The cards behind the quality badges of the catalogs. TMDB and AniList know nothing about releases, so a title is
 * badged with the best one 4KHDHub lists ([OmniStreamParser.cardQuality]): a catalog row is matched against the site's
 * latest pages, a search against the site's own search for the same words. Older titles in a row that were never
 * searched have no badge. With the 4KHDHub source switched off there are none.
 */
internal object OmniQuality {
    private const val TAG = "OmniStream"
    private const val LATEST_PAGES = 10
    private const val PARALLEL = 5
    private const val TTL_MS = 60 * 60 * 1000L
    private const val CACHE_SIZE = 2000

    /** The longest a catalog waits for badges; the reading goes on and serves the next one. */
    private const val WAIT_MS = 4_000L

    /** Every card read so far, by page address. */
    private val cards = ConcurrentHashMap<String, FkCard>()

    /** Reads outlive the catalog that asked, so a slow one still counts. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var latest: Deferred<Unit>? = null
    private var latestAt = 0L

    private val on get() = OmniSettings.isEnabled("4KHDHub")

    /** What has been read already, without waiting. */
    fun cached(): Collection<FkCard> = if (on) cards.values else emptyList()

    /** The latest releases and every card searched for before. */
    suspend fun known(): Collection<FkCard> {
        if (!on) return emptyList()
        val read = latestRead()
        withTimeoutOrNull(WAIT_MS) { read.await() }
        return cards.values
    }

    /** [known] cards plus the site's matches for [query]. */
    suspend fun search(query: String): Collection<FkCard> {
        if (!on || query.isBlank()) return cached()
        val found = scope.async {
            safely(TAG, "quality search") {
                OmniStreamSites.domains()
                keep(FourKHDHubSource.search(query).first)
            }
        }
        withTimeoutOrNull(WAIT_MS) { found.await() }
        return cards.values
    }

    private fun keep(found: List<FkCard>) {
        if (cards.size > CACHE_SIZE) cards.clear()
        found.forEach { cards[it.url] = it }
    }

    @Synchronized
    private fun latestRead(): Deferred<Unit> {
        val running = latest
        if (running != null && (running.isActive || System.currentTimeMillis() - latestAt < TTL_MS)) return running
        latestAt = System.currentTimeMillis()
        return scope.async {
            var read = false
            safely(TAG, "quality list") {
                OmniStreamSites.domains()
                (1..LATEST_PAGES).chunked(PARALLEL).forEach { pages ->
                    pages.amap { page ->
                        safely(TAG, "quality page $page") {
                            val url = if (page == 1) "${FourKHDHubSource.site}/" else "${FourKHDHubSource.site}/page/$page/"
                            val found = FourKHDHubParser.cards(app.get(url, timeout = 15L).document, FourKHDHubSource.site)
                            if (found.isNotEmpty()) read = true
                            keep(found)
                        }
                    }
                }
            }
            // A read that got nothing is tried again by the next catalog, not after the hour.
            if (!read) latestAt = 0L
        }.also { latest = it }
    }
}
