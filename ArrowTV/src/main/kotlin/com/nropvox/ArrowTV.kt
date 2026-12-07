package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.HomePageList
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
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.mapper
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import java.net.URLEncoder

/**
 * arrowtv.net: a TMDB skin. Its same-origin `/api` routes give the rows and search, TMDB (through the keyless mirror
 * Movy uses) the details and episodes, and [ArrowTvSource] (shared with OmniStream) the streams of the player the
 * site embeds.
 */
class ArrowTV : MainAPI() {
    override var mainUrl = ArrowTvParser.SITE
    override var name = "ArrowTV"
    override val hasMainPage = true
    override var lang = "en"
    override val hasQuickSearch = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val tmdbApi = "https://db.wecollege.net/3"
    private val titleUrl = Regex("""/(movie|tv)/(\d+)""")

    /** `data` is a path of the site's API; the row's own type is in it (`type=tv`), trending lists tag each item. */
    override val mainPage = mainPageOf(
        "/api/trending?window=week" to "Trending",
        "/api/platform?platform=netflix&type=tv" to "Netflix series",
        "/api/platform?platform=netflix&type=movie" to "Netflix movies",
        "/api/platform?platform=prime&type=tv" to "Prime Video series",
        "/api/platform?platform=disney&type=tv" to "Disney+ series",
        "/api/platform?platform=hbo&type=tv" to "HBO Max series",
        "/api/platform?platform=apple&type=tv" to "Apple TV+ series",
        "/api/platform?platform=hulu&type=tv" to "Hulu series",
        "/api/platform?platform=paramount&type=tv" to "Paramount+ series",
        "/api/platform?platform=crunchyroll&type=tv" to "Crunchyroll",
        "/api/categories?genre=28&type=movie" to "Action movies",
        "/api/categories?genre=35&type=movie" to "Comedy movies",
        "/api/categories?genre=27&type=movie" to "Horror movies",
        "/api/categories?genre=878&type=movie" to "Sci-Fi movies",
        "/api/categories?genre=10759&type=tv" to "Action & Adventure series",
        "/api/categories?genre=18&type=tv" to "Drama series",
        "/api/categories?genre=16&type=tv" to "Animated series",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val paged = !request.data.startsWith("/api/trending")
        val separator = if ('?' in request.data) '&' else '?'
        val url = "$mainUrl${request.data}" + if (paged) "${separator}page=$page" else ""
        val root = parseTree(app.get(url).text)
        // Trending is a bare array; the others are {page, results, total_pages}.
        val results = if (root?.isArray == true) root else root?.get("results")
        val type = if (request.data.contains("type=tv")) "tv" else "movie"
        val items = results?.mapNotNull { node -> item(node)?.toSearchResponse(type) }.orEmpty()
        val totalPages = root?.get("total_pages")?.asInt() ?: 0
        return newHomePageResponse(HomePageList(request.name, items), hasNext = paged && page < totalPages)
    }

    override suspend fun quickSearch(query: String): List<SearchResponse> = search(query, 1).items

    override suspend fun search(query: String, page: Int): SearchResponseList {
        // The site's search answers one page of ten.
        if (page > 1) return newSearchResponseList(emptyList(), hasNext = false)
        val root = parseTree(app.get("$mainUrl/api/search?q=${URLEncoder.encode(query.trim(), "UTF-8")}").text)
        val items = root?.mapNotNull { node -> item(node)?.toSearchResponse(null) }.orEmpty()
        return newSearchResponseList(items, hasNext = false)
    }

    private fun parseTree(json: String) = try {
        mapper.readTree(json)
    } catch (e: Exception) {
        null
    }

    private fun item(node: com.fasterxml.jackson.databind.JsonNode): ArrowItem? = try {
        mapper.treeToValue(node, ArrowItem::class.java)
    } catch (e: Exception) {
        null
    }

    /** People and poster-less entries are skipped, like the site's own cards. */
    private fun ArrowItem.toSearchResponse(defaultType: String?): SearchResponse? {
        val type = mediaType ?: defaultType ?: return null
        val id = id ?: return null
        val title = title ?: name ?: return null
        val poster = image(posterPath, "w342") ?: return null
        val year = (releaseDate ?: firstAirDate)?.take(4)?.toIntOrNull()
        val url = "$mainUrl/$type/$id"
        return when (type) {
            "movie" -> newMovieSearchResponse(title, url, TvType.Movie) {
                posterUrl = poster
                this.year = year
                score = Score.from10(voteAverage)
            }
            "tv" -> newTvSeriesSearchResponse(title, url, TvType.TvSeries) {
                posterUrl = poster
                this.year = year
                score = Score.from10(voteAverage)
            }
            else -> null
        }
    }

    override suspend fun load(url: String): LoadResponse? {
        val (type, id) = titleUrl.find(url)?.destructured ?: return null
        val details = app.get(
            "$tmdbApi/$type/$id?append_to_response=external_ids,credits,recommendations,videos&language=en"
        ).parsedSafe<TmdbDetails>() ?: return null
        val title = details.title ?: details.name ?: return null
        val imdbId = details.imdbId ?: details.externalIds?.imdbId
        val year = (details.releaseDate ?: details.firstAirDate)?.take(4)?.toIntOrNull()
        val actors = details.credits?.cast.orEmpty().take(30).mapNotNull { cast ->
            ActorData(Actor(cast.name ?: return@mapNotNull null, image(cast.profilePath, "w185")), roleString = cast.character)
        }
        val recommendations = details.recommendations?.results.orEmpty().mapNotNull { it.toSearchResponse(type) }
        val trailer = details.videos?.results.orEmpty()
            .firstOrNull { it.site == "YouTube" && it.type == "Trailer" && it.key != null }
            ?.let { "https://www.youtube.com/watch?v=${it.key}" }

        val load: LoadResponse = if (type == "movie") {
            newMovieLoadResponse(title, url, TvType.Movie, ArrowTvLink(details.id, "movie")) {
                duration = details.runtime
            }
        } else {
            newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes(id, details)) {
                duration = details.episodeRunTime?.firstOrNull()
                showStatus = when (details.status) {
                    "Returning Series", "In Production" -> ShowStatus.Ongoing
                    "Ended", "Canceled" -> ShowStatus.Completed
                    else -> null
                }
            }
        }
        return load.apply {
            posterUrl = image(details.posterPath, "w500")
            backgroundPosterUrl = image(details.backdropPath, "original")
            plot = details.overview
            this.year = year
            tags = details.genres?.mapNotNull { it.name }
            score = Score.from10(details.voteAverage)
            this.actors = actors
            this.recommendations = recommendations
            addImdbId(imdbId)
            addTMDbId(id)
            addTrailer(trailer)
        }
    }

    /** Specials (season 0) are skipped: the backends only index regular seasons. */
    private suspend fun episodes(id: String, details: TmdbDetails) =
        details.seasons.orEmpty().mapNotNull { it.seasonNumber?.takeIf { n -> n > 0 } }
            // TMDB allows at most 20 appended sub-requests per call.
            .chunked(20).amap { chunk ->
                val appended = chunk.joinToString(",") { "season/$it" }
                val json = app.get("$tmdbApi/tv/$id?append_to_response=$appended&language=en").text
                val seasons = parseTree(json) ?: return@amap emptyList()
                chunk.flatMap { number ->
                    val seasonData = seasons.get("season/$number")?.let { mapper.treeToValue(it, TmdbSeason::class.java) }
                    seasonData?.episodes.orEmpty().mapNotNull { episode ->
                        val episodeNumber = episode.episodeNumber ?: return@mapNotNull null
                        newEpisode(ArrowTvLink(details.id, "tv", number, episodeNumber)) {
                            name = episode.name
                            season = number
                            this.episode = episodeNumber
                            posterUrl = image(episode.stillPath, "w300")
                            description = episode.overview
                            runTime = episode.runtime
                            score = Score.from10(episode.voteAverage)
                            addDate(episode.airDate)
                        }
                    }
                }
            }.flatten()

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean = ArrowTvSource.load(parseJson<ArrowTvLink>(data), name, subtitleCallback, callback)

    private fun image(path: String?, size: String): String? =
        path?.let { "https://image.tmdb.org/t/p/$size$it" }

    /** A card of the site's API; the TMDB lists in [TmdbPage] have the same fields. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    data class ArrowItem(
        @JsonProperty("id") val id: Int? = null,
        @JsonProperty("media_type") val mediaType: String? = null,
        @JsonProperty("title") val title: String? = null,
        @JsonProperty("name") val name: String? = null,
        @JsonProperty("poster_path") val posterPath: String? = null,
        @JsonProperty("release_date") val releaseDate: String? = null,
        @JsonProperty("first_air_date") val firstAirDate: String? = null,
        @JsonProperty("vote_average") val voteAverage: Double? = null,
    )

    data class TmdbPage(
        @JsonProperty("results") val results: List<ArrowItem>? = null,
    )

    data class TmdbDetails(
        @JsonProperty("id") val id: Int,
        @JsonProperty("title") val title: String? = null,
        @JsonProperty("name") val name: String? = null,
        @JsonProperty("overview") val overview: String? = null,
        @JsonProperty("poster_path") val posterPath: String? = null,
        @JsonProperty("backdrop_path") val backdropPath: String? = null,
        @JsonProperty("release_date") val releaseDate: String? = null,
        @JsonProperty("first_air_date") val firstAirDate: String? = null,
        @JsonProperty("vote_average") val voteAverage: Double? = null,
        @JsonProperty("runtime") val runtime: Int? = null,
        @JsonProperty("episode_run_time") val episodeRunTime: List<Int>? = null,
        @JsonProperty("status") val status: String? = null,
        @JsonProperty("imdb_id") val imdbId: String? = null,
        @JsonProperty("genres") val genres: List<TmdbGenre>? = null,
        @JsonProperty("seasons") val seasons: List<TmdbSeasonSummary>? = null,
        @JsonProperty("external_ids") val externalIds: TmdbExternalIds? = null,
        @JsonProperty("credits") val credits: TmdbCredits? = null,
        @JsonProperty("recommendations") val recommendations: TmdbPage? = null,
        @JsonProperty("videos") val videos: TmdbVideos? = null,
    )

    data class TmdbGenre(@JsonProperty("name") val name: String? = null)

    data class TmdbExternalIds(@JsonProperty("imdb_id") val imdbId: String? = null)

    data class TmdbCredits(@JsonProperty("cast") val cast: List<TmdbCast>? = null)

    data class TmdbCast(
        @JsonProperty("name") val name: String? = null,
        @JsonProperty("character") val character: String? = null,
        @JsonProperty("profile_path") val profilePath: String? = null,
    )

    data class TmdbVideos(@JsonProperty("results") val results: List<TmdbVideo>? = null)

    data class TmdbVideo(
        @JsonProperty("key") val key: String? = null,
        @JsonProperty("site") val site: String? = null,
        @JsonProperty("type") val type: String? = null,
    )

    data class TmdbSeasonSummary(@JsonProperty("season_number") val seasonNumber: Int? = null)

    data class TmdbSeason(@JsonProperty("episodes") val episodes: List<TmdbEpisode>? = null)

    data class TmdbEpisode(
        @JsonProperty("episode_number") val episodeNumber: Int? = null,
        @JsonProperty("name") val name: String? = null,
        @JsonProperty("overview") val overview: String? = null,
        @JsonProperty("still_path") val stillPath: String? = null,
        @JsonProperty("air_date") val airDate: String? = null,
        @JsonProperty("runtime") val runtime: Int? = null,
        @JsonProperty("vote_average") val voteAverage: Double? = null,
    )
}
