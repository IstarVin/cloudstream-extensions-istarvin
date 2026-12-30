package com.nropvox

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
        val items = found.drop((page - 1) * PAGE_SIZE).take(PAGE_SIZE).map { entry ->
            val title = if (entry.collection) "${entry.title} Collection" else entry.title
            result(title, entry.url, entry.poster, entry.year, entry.series || entry.collection)
        }
        return newSearchResponseList(items, hasNext = page * PAGE_SIZE < found.size)
    }

    override suspend fun load(url: String): LoadResponse {
        val pageUrl = UhdMoviesParser.onSite(url, mainUrl)
        val post = UhdMoviesSource.post(pageUrl) ?: throw ErrorLoadingException("No post on $pageUrl")
        if (post.releases.isEmpty()) throw ErrorLoadingException("No playable files listed on $pageUrl (season packs only?)")

        val films = if (post.collection) UhdMoviesParser.films(post.releases) else emptyList()
        val response: LoadResponse = when {
            post.series -> {
                val episodes = post.releases.groupBy { (it.season ?: 1) to (it.episode ?: 1) }
                    .toSortedMap(compareBy<Pair<Int, Int>> { it.first }.thenBy { it.second })
                    .map { (number, releases) ->
                        newEpisode(UhdLink(releases.map { it.file }).toJson()) {
                            season = number.first
                            episode = number.second
                            name = "Episode ${number.second}"
                        }
                    }
                newTvSeriesLoadResponse(post.title, pageUrl, if (post.anime) TvType.Anime else TvType.TvSeries, episodes)
            }
            // A collection's films are listed like episodes, one entry each.
            films.size > 1 -> newTvSeriesLoadResponse(post.title, pageUrl, TvType.TvSeries, films.mapIndexed { i, (film, year, files) ->
                newEpisode(UhdLink(files).toJson()) {
                    season = 1
                    episode = i + 1
                    name = listOfNotNull(film, year?.let { "($it)" }).joinToString(" ")
                }
            })
            else -> newMovieLoadResponse(post.title, pageUrl, TvType.Movie, UhdLink(post.releases.map { it.file }).toJson())
        }
        return response.apply {
            posterUrl = post.poster
            plot = post.plot
            year = post.year
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean = tryParseJson<UhdLink>(data)?.let { UhdMoviesSource.loadLinks(it.files, name, callback) } ?: false

    private companion object {
        const val PAGE_SIZE = 20
    }
}
