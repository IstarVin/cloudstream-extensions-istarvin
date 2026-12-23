package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.addAniListId
import com.lagradost.cloudstream3.LoadResponse.Companion.addImdbId
import com.lagradost.cloudstream3.LoadResponse.Companion.addMalId
import com.lagradost.cloudstream3.LoadResponse.Companion.addTrailer
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.addDate
import com.lagradost.cloudstream3.addEpisodes
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder

/**
 * fli.cx (Flicx): a Next.js site over its own JSON API. Titles are keyed by IMDb id and anime by AniList id; details
 * come from the title page's JSON-LD. Streams are resolved by [FlicxSource] in `shared/flicxsource`, which OmniStream
 * compiles in too.
 */
class Flicx : MainAPI() {
    override var mainUrl = FlicxParser.SITE
    override var name = "Flicx"
    override val hasMainPage = true
    override var lang = "en"
    override val hasQuickSearch = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime, TvType.AnimeMovie)

    override val mainPage = mainPageOf(
        "browse?kind=film&sort=trending" to "Trending movies",
        "browse?kind=show&sort=trending" to "Trending shows",
        "browse?sort=added" to "Just added",
        "browse?kind=film&sort=popular" to "Popular movies",
        "browse?kind=show&sort=popular" to "Popular shows",
        "anime?sort=popular&format=&genre=" to "Popular anime",
        "anime?sort=popular&format=movie&genre=" to "Anime films",
        "browse?q=4k&sort=newest" to "New in 4K",
        "browse?kind=film&sort=rating" to "Top rated movies",
        "browse?kind=show&sort=rating" to "Top rated shows",
        "anime?sort=score&format=&genre=" to "Top rated anime",
    )

    private suspend fun api(path: String): String {
        val response = app.get("$mainUrl/api/$path", headers = FlicxSource.headers, timeout = 30L)
        if (!response.isSuccessful) Log.w(name, "$path: HTTP ${response.code}")
        return response.text
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val from = (page - 1) * PAGE_SIZE
        val result = tryParseJson<FlicxList>(api("${request.data}&from=$from"))
            ?: throw ErrorLoadingException("Could not load ${request.name}")
        val items = result.items.mapNotNull { it.toSearchResponse() }
        return newHomePageResponse(HomePageList(request.name, items), hasNext = items.isNotEmpty() && from + PAGE_SIZE < (result.total ?: 0))
    }

    override suspend fun quickSearch(query: String): List<SearchResponse> = search(query, full = false)

    override suspend fun search(query: String, page: Int): SearchResponseList =
        // Everything comes in one answer.
        newSearchResponseList(if (page > 1) emptyList() else search(query, full = true), hasNext = false)

    private suspend fun search(query: String, full: Boolean): List<SearchResponse> {
        if (query.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val result = tryParseJson<FlicxSearch>(api("search?${if (full) "full=1&" else ""}q=$encoded")) ?: return emptyList()
        return FlicxPageParser.searchOrder(result, query).mapNotNull { it.toSearchResponse() }
    }

    private fun FlicxCard.toSearchResponse(): SearchResponse? {
        val card = this
        if (FlicxPageParser.isAdult(card)) return null
        val title = title ?: return null
        val url = FlicxPageParser.titleUrl(card) ?: return null
        val anime = FlicxPageParser.isAnime(card)
        return if (kind == "show") {
            newTvSeriesSearchResponse(title, url, if (anime) TvType.Anime else TvType.TvSeries) {
                posterUrl = FlicxPageParser.poster(card)
                posterHeaders = FlicxSource.headers
                year = card.year
                score = Score.from10(card.rating)
            }
        } else {
            newMovieSearchResponse(title, url, if (anime) TvType.AnimeMovie else TvType.Movie) {
                posterUrl = FlicxPageParser.poster(card)
                posterHeaders = FlicxSource.headers
                year = card.year
                score = Score.from10(card.rating)
            }
        }
    }

    override suspend fun load(url: String): LoadResponse {
        var pageUrl = url
        var html = app.get(pageUrl, headers = FlicxSource.headers, timeout = 30L).text
        // A library title opened by its IMDb id answers with a client-side redirect to its slug.
        FlicxPageParser.redirect(html)?.let {
            pageUrl = it
            html = app.get(it, headers = FlicxSource.headers, timeout = 30L).text
        }
        val page = FlicxPageParser.page(html, pageUrl) ?: throw ErrorLoadingException("Could not read the title page")
        val slug = FlicxPageParser.slug(pageUrl)

        val response = when {
            page.anilistId != null && page.movie ->
                newMovieLoadResponse(page.title, pageUrl, TvType.AnimeMovie, FlicxLink(anilistId = page.anilistId, episode = 1))
            page.anilistId != null -> anime(page, page.anilistId, pageUrl)
            page.imdbId == null -> throw ErrorLoadingException("${page.title} has no IMDb id")
            page.movie -> newMovieLoadResponse(page.title, pageUrl, TvType.Movie, FlicxLink(page.imdbId))
            else -> newTvSeriesLoadResponse(page.title, pageUrl, TvType.TvSeries, episodes(page, page.imdbId, slug))
        }
        return response.apply {
            posterUrl = page.poster
            posterHeaders = FlicxSource.headers
            backgroundPosterUrl = page.backdrop
            plot = page.plot
            year = page.year
            tags = page.genres
            duration = page.minutes
            score = Score.from10(page.rating)
            actors = page.actors.map { ActorData(Actor(it)) }
            // Only library titles have neighbours; the endpoint is a 404 for the others.
            if (page.anilistId == null && slug != page.imdbId) {
                recommendations = tryParseJson<FlicxList>(api("similar?slug=$slug"))?.items?.mapNotNull { it.toSearchResponse() }
            }
            addImdbId(page.imdbId)
            addTrailer(page.trailer?.let { "https://www.youtube.com/watch?v=$it" })
        }
    }

    private suspend fun episodes(page: FlicxPage, imdbId: String, slug: String) = inBatches(page.seasons) { number ->
        "tv/season?show=$slug&n=$number" to { info: FlicxEpisode ->
            newEpisode(FlicxLink(imdbId, number, info.number)) {
                season = number
                fill(info)
            }
        }
    }

    private suspend fun anime(page: FlicxPage, anilistId: Int, url: String): LoadResponse {
        val infos = inBatches(FlicxPageParser.episodeRanges(maxOf(page.subbed, page.dubbed))) { range ->
            "anime/episodes?id=$anilistId&from=${range.first}&to=${range.last}" to { info: FlicxEpisode -> info }
        }
        fun episodes(lang: String, available: (FlicxEpisode) -> Boolean) = infos.filter(available).map { info ->
            newEpisode(FlicxLink(anilistId = anilistId, episode = info.number, lang = lang)) { fill(info) }
        }
        val subbed = episodes("sub") { it.plays != false }
        val dubbed = episodes("dub") { it.dub == true }
        return newAnimeLoadResponse(page.title, url, TvType.Anime) {
            japName = page.japaneseTitle
            if (subbed.isNotEmpty()) addEpisodes(DubStatus.Subbed, subbed)
            if (dubbed.isNotEmpty()) addEpisodes(DubStatus.Dubbed, dubbed)
            addMalId(page.malId)
            addAniListId(anilistId)
        }
    }

    /** Fetches one episode list per key, a few at a time, and maps the episodes that have a number. */
    private suspend fun <K, T> inBatches(keys: List<K>, request: (K) -> Pair<String, (FlicxEpisode) -> T>): List<T> {
        val permits = Semaphore(4)
        return keys.amap { key ->
            val (path, map) = request(key)
            val body = permits.withPermit { api(path) }
            tryParseJson<FlicxEpisodes>(body)?.episodes.orEmpty().filter { it.number != null }.map(map)
        }.flatten()
    }

    private fun Episode.fill(info: FlicxEpisode) {
        episode = info.number
        name = info.title
        description = info.overview
        posterUrl = info.still?.src
        runTime = info.runtime
        score = Score.from10(info.rating)
        addDate(info.aired)
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean = coroutineScope {
        val link = parseJson<FlicxLink>(data)
        val subtitles = async { FlicxSubtitles.load(link, subtitleCallback) }
        val found = FlicxSource.load(link, name, callback)
        // Playback starts when this returns, so a slow subtitle list only gets a short grace.
        if (found) withTimeoutOrNull(SUBTITLE_GRACE_MS) { subtitles.await() }
        subtitles.cancel()
        found
    }

    companion object {
        private const val PAGE_SIZE = 48
        private const val SUBTITLE_GRACE_MS = 3_000L
    }
}
