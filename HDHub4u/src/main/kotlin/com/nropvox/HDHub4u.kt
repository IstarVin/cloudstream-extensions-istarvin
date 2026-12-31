package com.nropvox

import com.nropvox.TmdbDetailsSource.addTmdb
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.addImdbId
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchQuality
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import com.lagradost.cloudstream3.utils.ExtractorLink

/**
 * A WordPress download site whose search and category lists come from a public Typesense index; [Hd4uSource] in
 * `shared/hdhub4usource` (shared with OmniStream) reads the title pages and follows their links.
 */
class HDHub4u : MainAPI() {
    override var mainUrl = Hd4uSource.SITE
    override var name = "HDHub4u"
    override var lang = "en"
    override val hasMainPage = true
    override val hasQuickSearch = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    override val mainPage = mainPageOf(
        "" to "Latest",
        "BollyWood" to "Bollywood",
        "HollyWood" to "Hollywood",
        "South Hindi Movies" to "South Hindi",
        "WEB-Series" to "Web Series",
        "Netflix" to "Netflix",
        "Amazon Prime Video" to "Prime Video",
        "JioHotstar" to "JioHotstar",
        "Animated" to "Animated",
    )

    private suspend fun syncDomain() {
        // A mainUrl the user changed (a cloned site) stays.
        val followed = mainUrl == Hd4uSource.site
        Hd4uSource.syncDomain()
        if (followed) mainUrl = Hd4uSource.site else Hd4uSource.site = mainUrl
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        syncDomain()
        val (cards, hasNext) = Hd4uSource.search(null, page, category = request.data.ifEmpty { null })
        return newHomePageResponse(HomePageList(request.name, cards.map { it.toSearchResponse() }), hasNext = hasNext)
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        if (query.isBlank()) return newSearchResponseList(emptyList(), hasNext = false)
        syncDomain()
        val (cards, hasNext) = Hd4uSource.search(query, page)
        return newSearchResponseList(cards.map { it.toSearchResponse() }, hasNext = hasNext)
    }

    override suspend fun quickSearch(query: String): List<SearchResponse> = search(query, 1).items

    /** A show has one post per season, so its cards name the season. */
    private fun Hd4uCard.toSearchResponse(): SearchResponse {
        val title = if (season != null) "$name (Season $season)" else name
        val badge = when (quality) {
            "CAM" -> SearchQuality.HdCam
            "BluRay" -> SearchQuality.BlueRay
            "WEB-DL" -> SearchQuality.WebRip
            else -> null
        }
        return if (series) {
            newTvSeriesSearchResponse(title, mainUrl + path, TvType.TvSeries) {
                posterUrl = poster
                this.year = this@toSearchResponse.year
                this.quality = badge
            }
        } else {
            newMovieSearchResponse(title, mainUrl + path, TvType.Movie) {
                posterUrl = poster
                this.year = this@toSearchResponse.year
                this.quality = badge
            }
        }
    }

    override suspend fun load(url: String): LoadResponse {
        syncDomain()
        // Saved addresses may be on an older domain; the app keys bookmarks by what follows mainUrl.
        val path = url.replaceFirst(Regex("""^https?://[^/?#]+"""), "")
        val post = Hd4uSource.post(path) ?: throw ErrorLoadingException("No title or links on $url")
        val type = if (post.series) "tv" else "movie"
        val found = TmdbDetailsSource.find(type, post.name, post.year.takeUnless { post.series })
            ?.let { TmdbDetailsSource.details(type, it) }
        // The page's IMDb id rules out a namesake.
        val tmdb = found?.takeIf { details ->
            val id = details.imdbId ?: details.externalIds?.imdbId
            post.imdbId == null || id == null || id == post.imdbId
        }

        val load: LoadResponse = if (post.series) {
            if (post.episodes.isEmpty()) throw ErrorLoadingException("Only zipped season packs on $url")
            val season = post.season ?: 1
            val info = tmdb?.id?.let { TmdbDetailsSource.seasons(it, listOf(season)) }?.get(season).orEmpty()
            val episodes = post.episodes.map { (number, files) ->
                newEpisode(Hd4uLinks(post.raw, files).toJson()) {
                    this.season = season
                    episode = number
                    name = "Episode $number"
                    addTmdb(info.firstOrNull { it.number == number })
                }
            }
            newTvSeriesLoadResponse("${post.name} (Season $season)", mainUrl + path, TvType.TvSeries, episodes)
        } else {
            if (post.files.isEmpty()) throw ErrorLoadingException("No download links on $url")
            newMovieLoadResponse(post.name, mainUrl + path, TvType.Movie, Hd4uLinks(post.raw, post.files).toJson())
        }

        return load.apply {
            posterUrl = post.poster
            plot = post.plot
            year = post.year
            tags = post.genres
            actors = post.actors.map { ActorData(Actor(it)) }
            addTmdb(tmdb)
            // The page's own id stands even when TMDB didn't answer.
            addImdbId(post.imdbId)
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean = tryParseJson<Hd4uLinks>(data)?.let { Hd4uSource.loadLinks(it, name, subtitleCallback, callback) } ?: false
}
