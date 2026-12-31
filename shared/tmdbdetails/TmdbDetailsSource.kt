package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.EpisodeResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.addImdbId
import com.lagradost.cloudstream3.LoadResponse.Companion.addTMDbId
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.ShowStatus
import com.lagradost.cloudstream3.addDate
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.CancellationException
import java.net.URLEncoder

/**
 * TMDB metadata for a title page of a site that has none of its own: episode names, stills, logos and cast photos.
 * Shared by 4KHDHub and UHDMovies. Every call answers null on failure, and the page's own details are used instead.
 */
internal object TmdbDetailsSource {
    private const val TAG = "TMDB"
    private const val API = "https://api.themoviedb.org/3"
    private const val IMAGES = "https://image.tmdb.org/t/p"
    /** dulo.mov's TMDB key, from its JS bundle; Dulo and OmniStream use it too. */
    private const val KEY = "1865f43a0549ca50d341dd9ab8b29f49"
    /** TMDB allows 20 appended requests in one call. */
    private const val MAX_APPENDED = 20

    fun image(path: String?, size: String): String? = path?.let { "$IMAGES/$size$it" }

    private suspend fun get(path: String): String? = try {
        val separator = if ('?' in path) '&' else '?'
        app.get("$API/$path${separator}api_key=$KEY", timeout = 10L).takeIf { it.isSuccessful }?.text
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "${path.substringBefore('?')}: ${e.message}")
        null
    }

    /** [type] is `movie`, `tv` or `collection`. */
    suspend fun find(type: String, title: String, year: Int?): Int? {
        val query = URLEncoder.encode(title, "UTF-8")
        val yearFilter = year?.let { "&${if (type == "tv") "first_air_date_year" else "year"}=$it" }.orEmpty()
        val json = get("search/$type?query=$query$yearFilter") ?: return null
        return TmdbParser.parse(json, TmdbSearch::class.java)?.let { TmdbParser.match(it, title) }
    }

    /** [more] names further blocks to append, such as `recommendations`. */
    suspend fun details(type: String, id: Int, more: String? = null): TmdbDetails? {
        val extras = if (type == "tv") "aggregate_credits,content_ratings" else "credits,release_dates"
        val append = listOfNotNull("external_ids,images,$extras", more).joinToString(",")
        val json = get("$type/$id?append_to_response=$append&include_image_language=en,null") ?: return null
        return TmdbParser.parse(json, TmdbDetails::class.java)
    }

    suspend fun seasons(id: Int, numbers: List<Int>): Map<Int, List<TmdbEpisode>> =
        numbers.chunked(MAX_APPENDED).flatMap { chunk ->
            val json = get("tv/$id?append_to_response=${chunk.joinToString(",") { "season/$it" }}")
            json?.let { TmdbParser.seasons(it, chunk).toList() }.orEmpty()
        }.toMap()

    /** Puts TMDB's episode details on an episode; a field TMDB lacks stays as it was. */
    fun Episode.addTmdb(info: TmdbEpisode?) {
        if (info == null) return
        info.name?.takeIf { it.isNotBlank() }?.let { name = it }
        posterUrl = image(info.stillPath, "w300")
        description = info.overview?.takeIf { it.isNotBlank() }
        runTime = info.runtime
        score = info.voteAverage?.takeIf { it > 0 }?.let { Score.from10(it) }
        addDate(info.airDate)
    }

    /**
     * Puts TMDB's title details over the page's own, which stay where TMDB has none. [ids] is false for a
     * collection, whose id is neither a movie's nor a show's.
     */
    fun LoadResponse.addTmdb(tmdb: TmdbDetails?, ids: Boolean = true) {
        if (tmdb == null) return
        image(tmdb.posterPath, "w500")?.let { posterUrl = it }
        backgroundPosterUrl = image(tmdb.backdropPath, "original")
        logoUrl = image(TmdbParser.logoPath(tmdb), "w500")
        tmdb.overview?.takeIf { it.isNotBlank() }?.let { plot = it }
        tmdb.genres?.mapNotNull { it.name }?.takeIf { it.isNotEmpty() }?.let { tags = it }
        score = tmdb.voteAverage?.takeIf { it > 0 }?.let { Score.from10(it) }
        contentRating = TmdbParser.certification(tmdb)
        val cast = (tmdb.aggregateCredits ?: tmdb.credits)?.cast.orEmpty().take(30).mapNotNull { cast ->
            ActorData(
                Actor(cast.name ?: return@mapNotNull null, image(cast.profilePath, "w185")),
                roleString = cast.character ?: cast.roles?.firstOrNull()?.character,
            )
        }
        if (cast.isNotEmpty()) actors = cast
        duration = (tmdb.runtime ?: tmdb.episodeRunTime?.firstOrNull())?.takeIf { it > 0 }
        if (this is EpisodeResponse) {
            showStatus = when (tmdb.status) {
                "Returning Series", "In Production" -> ShowStatus.Ongoing
                "Ended", "Canceled" -> ShowStatus.Completed
                else -> null
            }
        }
        if (ids) {
            addTMDbId(tmdb.id?.toString())
            addImdbId(tmdb.imdbId ?: tmdb.externalIds?.imdbId)
        }
    }
}
