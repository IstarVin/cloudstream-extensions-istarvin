package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.addTMDbId
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.addDate
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.CancellationException
import java.net.URLEncoder
import java.util.Calendar

/**
 * dramahq.tv ("KatDrama", formerly k-drama.in) is a catalog over TMDB: lists and search come from its JSON API, title
 * pages embed their data, and streams are read by [KatDramaSource] in `shared/katdramasource` (shared with OmniStream).
 */
class KatDrama : MainAPI() {
    override var mainUrl = KatDramaSource.SITE
    override var name = "KatDrama"
    override var lang = "en"
    override val hasMainPage = true
    override val hasQuickSearch = true
    override val supportedTypes = setOf(TvType.AsianDrama, TvType.Movie)

    // `catalog/discover` queries. Genre 18 is Drama, which leaves out variety shows.
    override val mainPage = mainPageOf(
        "types=tv&countries=KR&includeGenres=18&sort=popularity" to "Popular K-Dramas",
        "types=tv&countries=KR&includeGenres=18&sort=newest&minRating=1" to "Latest K-Dramas",
        "types=tv&countries=KR&includeGenres=18&sort=rating" to "Top Rated K-Dramas",
        "types=tv&countries=CN&includeGenres=18&sort=popularity" to "Chinese Dramas",
        "types=tv&countries=JP&includeGenres=18&sort=popularity" to "Japanese Dramas",
        "types=tv&countries=TH&includeGenres=18&sort=popularity" to "Thai Dramas",
        "types=movie&countries=KR,CN,JP,TH&sort=popularity" to "Asian Movies",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        // Newest-first starts with announced titles years ahead unless the year is capped.
        val cap = if ("sort=newest" in request.data) "&yearTo=${Calendar.getInstance().get(Calendar.YEAR)}" else ""
        val root = KatDramaParser.json(app.get("$mainUrl/api/v1/catalog/discover?scope=global&${request.data}$cap&page=$page").text)
            ?: throw ErrorLoadingException("Could not load ${request.name}")
        // These are drama rows, and the API's `excludeGenres` still lets anime through.
        val cards = KatDramaParser.cards(root, mainUrl).filterNot { it.animation }
        val items = cards.map { it.toSearchResponse() }
        return newHomePageResponse(request.name, items, hasNext = items.isNotEmpty() && KatDramaParser.hasNext(root, page))
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        if (query.isBlank()) return newSearchResponseList(emptyList(), hasNext = false)
        val url = "$mainUrl/api/v1/catalog/search?q=${URLEncoder.encode(query.trim(), "UTF-8")}&page=$page"
        val root = KatDramaParser.json(app.get(url).text) ?: throw ErrorLoadingException("Could not search $name")
        val items = KatDramaParser.cards(root, mainUrl).map { it.toSearchResponse() }
        return newSearchResponseList(items, hasNext = items.isNotEmpty() && KatDramaParser.hasNext(root, page))
    }

    override suspend fun quickSearch(query: String): List<SearchResponse> =
        if (query.trim().length < 2) emptyList() else search(query, 1).items

    private fun KatDramaParser.Card.toSearchResponse(): SearchResponse = if (isMovie) {
        newMovieSearchResponse(title, url, TvType.Movie) {
            posterUrl = poster
            this.year = this@toSearchResponse.year
        }
    } else {
        newTvSeriesSearchResponse(title, url, TvType.AsianDrama) {
            posterUrl = poster
            this.year = this@toSearchResponse.year
        }
    }

    private suspend fun page(url: String): KatDramaParser.Details? =
        KatDramaParser.pageData(app.get(url).text)?.let { KatDramaParser.details(it) }

    override suspend fun load(url: String): LoadResponse {
        // Titles saved from k-drama.in carry the TMDB id; dramahq.tv names them by slug.
        val pageUrl = KatDramaParser.idOf(url)?.let { (type, id) ->
            val path = KatDramaSource.resolve(type, id)?.let { KatDramaParser.detailPath(it) }
                ?: throw ErrorLoadingException("$name no longer lists this title")
            "$mainUrl$path"
        } ?: url
        // The bare series page shows season 1.
        val first = page(pageUrl) ?: throw ErrorLoadingException("Could not parse $pageUrl")

        fun LoadResponse.fill() {
            posterUrl = first.poster
            backgroundPosterUrl = first.backdrop
            plot = first.plot
            year = first.year
            tags = first.genres
            score = first.rating?.let { Score.from10(it) }
            actors = first.cast.map { ActorData(Actor(it.name, it.image), roleString = it.role) }
            addTMDbId(first.id.toString())
        }

        if (first.isMovie) {
            val data = KatLink(first.id, "movie", 1, 1, first.title, first.year).toJson()
            return newMovieLoadResponse(first.title, pageUrl, TvType.Movie, data) { fill() }
        }

        val shown = first.episodes.firstOrNull()?.season
        val others = first.seasons.filter { it.first != shown }.amap { (season, path) ->
            try {
                page("$mainUrl$path")?.episodes.orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(name, "Season $season of ${first.id} failed: ${e.message}")
                emptyList()
            }
        }
        val episodes = (first.episodes + others.flatten()).sortedWith(compareBy({ it.season }, { it.number })).map { episode ->
            newEpisode(KatLink(first.id, "tv", episode.season, episode.number, first.title, first.year).toJson()) {
                name = episode.name
                season = episode.season
                this.episode = episode.number
                description = episode.plot
                posterUrl = episode.still
                addDate(episode.date)
            }
        }
        return newTvSeriesLoadResponse(first.title, pageUrl, TvType.AsianDrama, episodes) { fill() }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean = KatDramaSource.load(parseJson<KatLink>(data), name, subtitleCallback, callback)
}
