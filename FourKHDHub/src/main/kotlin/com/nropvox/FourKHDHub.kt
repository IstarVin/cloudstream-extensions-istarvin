package com.nropvox

import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.addImdbId
import com.lagradost.cloudstream3.LoadResponse.Companion.addTMDbId
import com.lagradost.cloudstream3.LoadResponse.Companion.addTrailer
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.ShowStatus
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.addDate
import com.lagradost.cloudstream3.app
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
 * Server-rendered PHP site; every file is a HubCloud drive behind an encoded redirector, resolved by
 * [FourKHDHubSource] in `shared/fourkhdhubsource` (shared with OmniStream).
 */
class FourKHDHub : MainAPI() {
    override var mainUrl = FourKHDHubSource.SITE
    override var name = "4KHDHub"
    override var lang = "en"
    override val hasMainPage = true
    override val hasQuickSearch = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime)

    override val mainPage = mainPageOf(
        "" to "Latest",
        "category/movies/" to "Movies",
        "category/series/" to "Series",
        "category/anime/" to "Anime",
        "category/2160p-HDR/" to "4K HDR",
        "category/netflix/" to "Netflix",
        "category/amazon_prime_video/" to "Amazon Prime",
        "category/disney/" to "Disney+",
        "category/hbo_max/" to "HBO Max",
        "category/apple_tv/" to "Apple TV+",
        "category/jiohotstar/" to "JioHotstar",
        "category/imdb/" to "Top IMDb",
        "category/hindi-movies/" to "Hindi Movies",
        "category/english-movies/" to "English Movies",
        "category/korean-series/" to "K-Drama",
    )

    @Volatile
    private var domainRead = 0L

    /** Follows the site to a new domain, asking the list at most once an hour. */
    private suspend fun syncDomain() {
        if (System.currentTimeMillis() - domainRead < DOMAIN_TTL_MS) return
        domainRead = System.currentTimeMillis()
        val found = safely(name, "domains") { app.get(DOMAINS, timeout = 6L).takeIf { it.isSuccessful }?.text }
            ?.let { FourKHDHubTmdbParser.domain(it, "4khdhub") } ?: return
        // A mainUrl the user changed (a cloned site) stays.
        if (mainUrl == FourKHDHubSource.site) mainUrl = found
        FourKHDHubSource.site = found
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        syncDomain()
        val url = if (page <= 1) "$mainUrl/${request.data}" else "$mainUrl/${request.data}page/$page/"
        val doc = app.get(url, timeout = 30L).document
        val cards = FourKHDHubParser.cards(doc, mainUrl)
        return newHomePageResponse(request.name, cards.map { it.toSearchResponse() }, hasNext = FourKHDHubParser.hasNext(doc))
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        if (query.isBlank()) return newSearchResponseList(emptyList(), hasNext = false)
        syncDomain()
        val (cards, hasNext) = FourKHDHubSource.search(query, page)
        return newSearchResponseList(cards.map { it.toSearchResponse() }, hasNext = hasNext)
    }

    override suspend fun quickSearch(query: String): List<SearchResponse> = search(query, 1).items

    private fun FkCard.toSearchResponse(): SearchResponse = if (series) {
        newTvSeriesSearchResponse(title, url, if (anime) TvType.Anime else TvType.TvSeries) {
            posterUrl = poster
            this.year = this@toSearchResponse.year
            this.quality = FourKHDHubSource.searchQuality(this@toSearchResponse.quality)
        }
    } else {
        newMovieSearchResponse(title, url, TvType.Movie) {
            posterUrl = poster
            this.year = this@toSearchResponse.year
            this.quality = FourKHDHubSource.searchQuality(this@toSearchResponse.quality)
        }
    }

    override suspend fun load(url: String): LoadResponse {
        syncDomain()
        // On the current domain: the app keys bookmarks and progress by the address after mainUrl.
        val page = url.replaceFirst(Regex("""^https?://[^/?#]+"""), mainUrl)
        val response = app.get(page, timeout = 30L)
        val doc = response.document
        val title = FourKHDHubParser.title(doc) ?: throw ErrorLoadingException("No title on $url")
        val year = FourKHDHubParser.year(doc)
        val series = FourKHDHubParser.isSeries(url)
        val type = if (series) "tv" else "movie"
        // Movie pages name their TMDB id in the player script; series pages are searched by title and year.
        val tmdbId = (if (series) null else FourKHDHubParser.tmdbId(response.text))
            ?: FourKHDHubTmdb.find(type, title, year)
        val tmdb = tmdbId?.let { FourKHDHubTmdb.details(type, it) }

        val load: LoadResponse = if (series) {
            // Each season has one block per quality; an episode plays from every block that lists it.
            val releases = FourKHDHubParser.episodes(doc)
                .groupBy { it.season to it.episode }
                .toSortedMap(compareBy({ it.first }, { it.second }))
            if (releases.isEmpty()) throw ErrorLoadingException("No episodes listed on $url")
            val seasons = tmdb?.id?.let { id -> FourKHDHubTmdb.seasons(id, releases.keys.map { it.first }.distinct()) }.orEmpty()
            val episodes = releases.map { (key, files) ->
                val info = seasons[key.first]?.firstOrNull { it.number == key.second }
                newEpisode(FkLink(files.map { it.file }).toJson()) {
                    season = key.first
                    episode = key.second
                    name = info?.name?.takeIf { it.isNotBlank() } ?: "Episode ${key.second}"
                    posterUrl = FourKHDHubTmdb.image(info?.stillPath, "w300")
                    description = info?.overview?.takeIf { it.isNotBlank() }
                    runTime = info?.runtime
                    score = info?.voteAverage?.takeIf { it > 0 }?.let { Score.from10(it) }
                    addDate(info?.airDate)
                }
            }
            val seriesType = if (FourKHDHubParser.isAnime(doc)) TvType.Anime else TvType.TvSeries
            newTvSeriesLoadResponse(title, page, seriesType, episodes) {
                duration = tmdb?.episodeRunTime?.firstOrNull()
                showStatus = when (tmdb?.status) {
                    "Returning Series", "In Production" -> ShowStatus.Ongoing
                    "Ended", "Canceled" -> ShowStatus.Completed
                    else -> null
                }
            }
        } else {
            val files = FourKHDHubParser.movieFiles(doc)
            if (files.isEmpty()) throw ErrorLoadingException("No download links on $url")
            newMovieLoadResponse(title, page, TvType.Movie, FkLink(files).toJson()) {
                duration = tmdb?.runtime?.takeIf { it > 0 }
            }
        }

        val pageActors = FourKHDHubParser.actors(FourKHDHubParser.metadata(doc)["Stars"])
            .map { (actor, role) -> ActorData(Actor(actor), roleString = role) }
        val tmdbActors = (tmdb?.aggregateCredits ?: tmdb?.credits)?.cast.orEmpty().take(30).mapNotNull { cast ->
            ActorData(
                Actor(cast.name ?: return@mapNotNull null, FourKHDHubTmdb.image(cast.profilePath, "w185")),
                roleString = cast.character ?: cast.roles?.firstOrNull()?.character,
            )
        }
        return load.apply {
            posterUrl = FourKHDHubTmdb.image(tmdb?.posterPath, "w500") ?: FourKHDHubParser.poster(doc)
            backgroundPosterUrl = FourKHDHubTmdb.image(tmdb?.backdropPath, "original")
            logoUrl = tmdb?.let { FourKHDHubTmdb.image(FourKHDHubTmdbParser.logoPath(it), "w500") }
            plot = tmdb?.overview?.takeIf { it.isNotBlank() } ?: FourKHDHubParser.plot(doc)
            this.year = year
            tags = tmdb?.genres?.mapNotNull { it.name }?.takeIf { it.isNotEmpty() } ?: FourKHDHubParser.genres(doc)
            score = tmdb?.voteAverage?.takeIf { it > 0 }?.let { Score.from10(it) }
            contentRating = tmdb?.let { FourKHDHubTmdbParser.certification(it) }
            actors = tmdbActors.ifEmpty { pageActors }
            // The "You May Also Like" grid is the only one on a title page.
            recommendations = FourKHDHubParser.cards(doc, mainUrl).filter { it.url != page }.map { it.toSearchResponse() }
            addTMDbId(tmdbId?.toString())
            addImdbId(tmdb?.imdbId ?: tmdb?.externalIds?.imdbId)
            addTrailer(FourKHDHubParser.trailer(doc))
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean = tryParseJson<FkLink>(data)?.let { FourKHDHubSource.loadLinks(it, name, callback) } ?: false

    private companion object {
        /** The same list OmniStream reads for this site's current domain. */
        const val DOMAINS = "https://raw.githubusercontent.com/phisher98/TVVVV/refs/heads/main/domains.json"
        const val DOMAIN_TTL_MS = 60 * 60 * 1000L
    }
}
