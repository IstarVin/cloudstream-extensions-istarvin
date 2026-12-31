package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.addDate
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.LoadResponse.Companion.addTrailer
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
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
import com.nropvox.TmdbDetailsSource.addTmdb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * UHDMovies is a WordPress link blog: each post lists many encodes of a movie or show behind a SafeLink ad gate to
 * DriveSeed. Its search is behind a Cloudflare challenge, so posts are found in its sitemaps instead. The network
 * side is [UhdMoviesSource] in `shared/uhdmoviessource` (shared with OmniStream).
 */
class UHDMovies : MainAPI() {
    override var mainUrl = UhdMoviesSource.SITE
    override var name = "UHDMovies"
    override var lang = "en"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime)

    override val mainPage = mainPageOf(
        "" to "Latest",
        "movies/" to "Movies",
        "tv-series/" to "TV Series",
        "web-series/" to "Web Series",
        "anime/" to "Anime",
        "4k-hdr/" to "4K HDR",
        "2160p-hevc/" to "2160p HEVC",
        "imax/" to "IMAX",
        "1080p-10bit/" to "1080p 10bit",
        "movies/dual-audio-movies/" to "Dual Audio Movies",
        "movies/english-movies/" to "English Movies",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = if (page <= 1) "$mainUrl/${request.data}" else "$mainUrl/${request.data}page/$page/"
        val doc = UhdMoviesSource.page(url)
        val items = UhdMoviesParser.cards(doc).map { card ->
            val title = UhdMoviesParser.cleanTitle(card.title).ifEmpty { card.title }
            result(title, card.url, card.poster, UhdMoviesParser.year(card.title), UhdMoviesParser.isSeries(card.title))
        }
        return newHomePageResponse(HomePageList(request.name, items), hasNext = UhdMoviesParser.hasNext(doc))
    }

    private fun result(title: String, url: String, poster: String?, year: Int?, series: Boolean): SearchResponse =
        if (series) newTvSeriesSearchResponse(title, url, TvType.TvSeries) {
            posterUrl = poster
            this.year = year
        } else newMovieSearchResponse(title, url, TvType.Movie) {
            posterUrl = poster
            this.year = year
        }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        if (query.isBlank()) return newSearchResponseList(emptyList(), hasNext = false)
        val found = UhdMoviesParser.search(UhdMoviesSource.index(), query)
        val items = found.drop((page - 1) * PAGE_SIZE).take(PAGE_SIZE).map { it.toSearchResponse() }
        return newSearchResponseList(items, hasNext = page * PAGE_SIZE < found.size)
    }

    private fun UhdEntry.toSearchResponse(): SearchResponse =
        result(if (collection) "$title Collection" else title, url, poster, year, series || collection)

    override suspend fun load(url: String): LoadResponse {
        val pageUrl = UhdMoviesParser.onSite(url, mainUrl)
        val doc = UhdMoviesSource.page(pageUrl)
        val post = UhdMoviesParser.post(doc) ?: throw ErrorLoadingException("No post on $pageUrl")
        if (post.releases.isEmpty()) throw ErrorLoadingException("No playable files listed on $pageUrl (season packs only?)")

        val films = if (post.collection) UhdMoviesParser.films(post.releases) else emptyList()
        // A collection's films are listed like episodes, one entry each.
        val collection = films.size > 1
        val type = if (post.series) "tv" else if (collection) "collection" else "movie"
        val tmdb = findTmdb(type, post.title, post.year)
            ?.let { TmdbDetailsSource.details(type, it, "recommendations".takeUnless { collection }) }

        val response: LoadResponse = when {
            post.series -> {
                val releases = post.releases.groupBy { (it.season ?: 1) to (it.episode ?: 1) }
                    .toSortedMap(compareBy<Pair<Int, Int>> { it.first }.thenBy { it.second })
                val seasons = tmdb?.id?.let { id -> TmdbDetailsSource.seasons(id, releases.keys.map { it.first }.distinct()) }.orEmpty()
                val episodes = releases.map { (number, files) ->
                    newEpisode(UhdLink(files.map { it.file }).toJson()) {
                        season = number.first
                        episode = number.second
                        name = "Episode ${number.second}"
                        addTmdb(seasons[number.first]?.firstOrNull { it.number == number.second })
                    }
                }
                newTvSeriesLoadResponse(post.title, pageUrl, if (post.anime) TvType.Anime else TvType.TvSeries, episodes)
            }
            collection -> newTvSeriesLoadResponse(post.title, pageUrl, TvType.TvSeries, filmEpisodes(films))
            else -> newMovieLoadResponse(post.title, pageUrl, TvType.Movie, UhdLink(post.releases.map { it.file }).toJson())
        }
        val related = related(tmdb, post.series, pageUrl)
        return response.apply {
            posterUrl = post.poster
            plot = post.plot
            year = post.year
            recommendations = related
            addTmdb(tmdb, ids = !collection)
            addTrailer(UHDMoviesDetails.trailer(doc))
        }
    }

    private suspend fun findTmdb(type: String, title: String, year: Int?): Int? {
        for (name in UHDMoviesDetails.names(title)) {
            // A collection has no year. A show's post can be dated by a later season, so it is also asked for without.
            val id = if (type == "collection") TmdbDetailsSource.find(type, name, null)
            else TmdbDetailsSource.find(type, name, year)
                ?: if (type == "tv" && year != null) TmdbDetailsSource.find(type, name, null) else null
            if (id != null) return id
        }
        return null
    }

    /** Each film of a collection with its own TMDB backdrop, plot and date. */
    private suspend fun filmEpisodes(films: List<Triple<String, Int?, List<UhdFile>>>): List<Episode> =
        films.withIndex().toList().amap { (index, entry) ->
            val (film, year, files) = entry
            val info = TmdbDetailsSource.find("movie", film, year)?.let { TmdbDetailsSource.details("movie", it) }
            newEpisode(UhdLink(files).toJson()) {
                season = 1
                episode = index + 1
                name = listOfNotNull(film, year?.let { "($it)" }).joinToString(" ")
                posterUrl = TmdbDetailsSource.image(info?.backdropPath, "w300")
                description = info?.overview?.takeIf { it.isNotBlank() }
                runTime = info?.runtime?.takeIf { it > 0 }
                score = info?.voteAverage?.takeIf { it > 0 }?.let { Score.from10(it) }
                addDate(info?.releaseDate)
            }
        }

    /** The posts have no related list of their own: TMDB's recommendations that the site also has. */
    private suspend fun related(tmdb: TmdbDetails?, series: Boolean, pageUrl: String): List<SearchResponse> {
        val hits = tmdb?.recommendations?.results.orEmpty()
        if (hits.isEmpty()) return emptyList()
        // The sitemaps are a slow first read; the page doesn't wait long for them.
        val entries = try {
            withTimeoutOrNull(INDEX_WAIT_MS) { UhdMoviesSource.index() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(name, "recommendations: ${e.message}")
            null
        } ?: return emptyList()
        return UHDMoviesDetails.onSite(hits, series, entries)
            .filter { UhdMoviesParser.onSite(it.url, mainUrl) != pageUrl }
            .map { it.toSearchResponse() }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean = tryParseJson<UhdLink>(data)?.let { UhdMoviesSource.loadLinks(it.files, name, callback) } ?: false

    private companion object {
        const val PAGE_SIZE = 20
        const val INDEX_WAIT_MS = 8_000L
    }
}
