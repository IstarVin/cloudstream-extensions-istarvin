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
import com.lagradost.cloudstream3.runAllAsync
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList

/**
 * ntv.st is a Laravel/Inertia site over its own JSON (`/api/get-matches`, `/api/get-channels`) that lists the
 * embeds of four upstream servers. Titan matches and the cdnlive / Falcon channels resolve to plain HLS (Falcon through a
 * loopback playlist, see [NTVStreamLocalServer]); Raptor matches (streamer.st) are played in a hidden WebView to find the
 * playlist ([NTVStreamBrowser]). Phoenix (dlhd) and the embedsports matches are left out.
 */
class NTVStream : MainAPI() {
    override var mainUrl = "https://ntv.st"
    override var name = "NTVStream"
    override var lang = "en"
    override val hasMainPage = true
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.Live)

    private val matchLock = Mutex()
    @Volatile private var matches: Pair<List<NtvMatch>, Long>? = null

    override val mainPage = mainPageOf(
        "live" to "Live Now",
        "soon" to "Upcoming",
        "channels" to "Channels",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val now = System.currentTimeMillis()
        return when (request.data) {
            "live" -> row(request, page, allMatches().filter { NTVStreamParser.isLive(it, now) }.sortedBy { it.date })
            "soon" -> row(request, page, NTVStreamParser.upcoming(allMatches(), now).take(UPCOMING_LIMIT))
            else -> {
                val list = channelPage(page, null)
                // Raptor's 24/7 channels are listed as matches without a date; they are never "live" or "upcoming".
                val raptor = if (page > 1) emptyList() else allMatches().filter { it.server == RAPTOR && (it.date ?: 0L) <= 0L }
                newHomePageResponse(
                    HomePageList(request.name, raptor.map { it.toSearchResponse() } + list.items.map { it.toSearchResponse() }, isHorizontalImages = true),
                    hasNext = list.hasMore
                )
            }
        }
    }

    private fun row(request: MainPageRequest, page: Int, items: List<NtvMatch>): HomePageResponse =
        newHomePageResponse(
            HomePageList(request.name, if (page > 1) emptyList() else items.map { it.toSearchResponse() }, isHorizontalImages = true),
            hasNext = false
        )

    override suspend fun search(query: String, page: Int): SearchResponseList {
        val q = query.trim()
        if (q.isEmpty() || page > 1) return newSearchResponseList(emptyList(), hasNext = false)
        val hits = allMatches().filter { m ->
            listOf(m.title, m.category, m.tournament).any { it?.contains(q, ignoreCase = true) == true }
        }.take(SEARCH_LIMIT).map { it.toSearchResponse() } + channelPage(1, q).items.map { it.toSearchResponse() }
        return newSearchResponseList(hits, hasNext = false)
    }

    private fun NtvMatch.toSearchResponse(): SearchResponse =
        newLiveSearchResponse(NTVStreamParser.cleanTitle(title.orEmpty()), NTVStreamParser.matchUrl(mainUrl, server, id!!), TvType.Live)

    private fun NtvChannel.toSearchResponse(): SearchResponse =
        newLiveSearchResponse(name!!, NTVStreamParser.channelUrl(mainUrl, this), TvType.Live) {
            posterUrl = image?.ifBlank { null }
        }

    override suspend fun load(url: String): LoadResponse {
        NTVStreamParser.matchRef(url)?.let { (server, id) ->
            val match = allMatches().firstOrNull { it.server == server && it.id == id }
                ?: throw ErrorLoadingException("Match $id is no longer listed on ntv.st (they disappear once over)")
            val links = NTVStreamParser.playable(match).mapIndexed { i, it -> NtvLink(NTVStreamParser.linkName(it, i), it.url!!) }
            if (links.isEmpty()) throw ErrorLoadingException("No playable source for this match")
            return newLiveStreamLoadResponse(NTVStreamParser.cleanTitle(match.title.orEmpty()), url, NTVStreamParser.linksJson(links)) {
                plot = NTVStreamParser.matchPlot(match, System.currentTimeMillis())
                tags = listOfNotNull(match.category?.ifBlank { null }, match.tournament?.ifBlank { null })
            }
        }
        val (embed, channelName) = NTVStreamParser.channelRef(url) ?: throw ErrorLoadingException("Not an ntv.st match or channel URL: $url")
        val title = channelName.ifBlank { "Channel" }
        return newLiveStreamLoadResponse(title, url, NTVStreamParser.linksJson(listOf(NtvLink(title, embed))))
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val links = NTVStreamParser.links(data).ifEmpty { return false }
        val found = CopyOnWriteArrayList<Boolean>()
        // A WebView per Raptor embed: cap both how many are tried and how many run at once.
        val (browser, direct) = links.partition { NTVStreamParser.hostOf(it.url) == NTVStreamParser.STREAMER_HOST }
        val gate = Semaphore(PARALLEL_WEBVIEWS)
        runAllAsync(*(direct + browser.take(MAX_EMBEDS)).map { link ->
            suspend {
                val embedded = NTVStreamParser.hostOf(link.url) == NTVStreamParser.STREAMER_HOST
                val playlist = try {
                    if (embedded) gate.withPermit { NTVStreamBrowser.sniffPlaylist(link.url, EMBED_TIMEOUT_MS) }
                    else resolveEmbed(link.url)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(name, "${link.url}: ${e.message}")
                    null
                }
                if (playlist != null) {
                    callback(newExtractorLink(name, LinkName.of(name, link.name), playlist, ExtractorLinkType.M3U8) {
                        quality = NTVStreamParser.quality(link)
                        // streamer.st's CDN wants a browser UA and no Referer.
                        if (embedded) headers = mapOf("User-Agent" to PLAYER_UA)
                    })
                    found.add(true)
                } else {
                    Log.w(name, "no playlist from ${link.url}")
                }
            }
        }.toTypedArray())
        return found.isNotEmpty()
    }

    /** The playlist URL of one embed page, or null when it cannot be resolved without a browser. */
    private suspend fun resolveEmbed(embed: String): String? = when (NTVStreamParser.hostOf(embed)) {
        "cdnlivetv.tv" -> NTVStreamParser.cdnlivePlaylist(app.get(embed, referer = "$mainUrl/").text)?.takeIf { answers(it) }
        // The token on wideiptv.top's URLs lasts 5 minutes, so the player gets a loopback playlist that re-mints it.
        "hesgoal.team" -> NTVStreamParser.wideiptvChannel(embed)?.takeIf {
            withContext(Dispatchers.IO) { NTVStreamLocalServer.isLive(it) }
        }?.let(NTVStreamLocalServer::playlistUrl)
        else -> null
    }

    /** Whether a playlist URL really serves a playlist; a channel that is down answers 502. */
    private suspend fun answers(playlist: String): Boolean {
        val res = app.get(playlist, timeout = 10L)
        return (res.isSuccessful && NTVStreamParser.isPlaylist(res.text)).also {
            if (!it) Log.w(name, "HTTP ${res.code} from ${playlist.substringBefore('?')}")
        }
    }

    /** All Titan and Raptor matches with a playable source; empty when there are none, so the rows stay empty. */
    private suspend fun allMatches(): List<NtvMatch> {
        matches?.takeIf { System.currentTimeMillis() - it.second < MATCH_TTL_MS }?.let { return it.first }
        return matchLock.withLock {
            matches?.takeIf { System.currentTimeMillis() - it.second < MATCH_TTL_MS }?.let { return@withLock it.first }
            val lists = coroutineScope { SERVERS.map { server -> async { server to serverMatches(server) } }.awaitAll() }
            // A list that failed this time keeps its last good copy.
            val all = lists.flatMap { (server, list) -> list ?: matches?.first?.filter { it.server == server }.orEmpty() }
            if (lists.any { it.second != null }) matches = all to System.currentTimeMillis()
            all
        }
    }

    /** One server's playable matches, or null when it could not be read. */
    private suspend fun serverMatches(server: String): List<NtvMatch>? = try {
        var list: NtvMatchList? = null
        // upstream_busy means the server-side cache is still warming.
        for (attempt in 0..2) {
            list = NTVStreamParser.matches(app.get("$mainUrl/api/get-matches?server=$server&type=both").text)
            if (list != null && !(list.upstreamBusy && list.all.isEmpty())) break
            delay(2_000L * (attempt + 1))
        }
        list?.takeUnless { it.upstreamBusy && it.all.isEmpty() }?.all
            ?.filter { !it.id.isNullOrBlank() && !it.title.isNullOrBlank() && NTVStreamParser.playable(it).isNotEmpty() }
            ?.map { it.copy(server = server) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(name, "$server matches: ${e.message}")
        null
    }

    private class ChannelPage(val items: List<NtvChannel>, val hasMore: Boolean)

    /** 50 channels of the merged list; the ones on unsupported servers are dropped client side. */
    private suspend fun channelPage(page: Int, query: String?): ChannelPage {
        val offset = (page - 1).coerceAtLeast(0) * CHANNEL_PAGE
        val q = query?.let { "&q=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
        val list = NTVStreamParser.channels(app.get("$mainUrl/api/get-channels?limit=$CHANNEL_PAGE&offset=$offset$q").text)
            ?: throw ErrorLoadingException("ntv.st returned no channel list")
        return ChannelPage(list.channels.filter { NTVStreamParser.isSupported(it) }, list.hasMore)
    }

    companion object {
        private const val RAPTOR = "raptor"
        private val SERVERS = listOf("titan", RAPTOR)
        private const val MAX_EMBEDS = 6
        private const val PARALLEL_WEBVIEWS = 3
        private const val EMBED_TIMEOUT_MS = 14_000L
        private const val PLAYER_UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
        private const val CHANNEL_PAGE = 50
        private const val UPCOMING_LIMIT = 60
        private const val SEARCH_LIMIT = 40
        private const val MATCH_TTL_MS = 2 * 60_000L
    }
}
