package com.nropvox

import com.lagradost.cloudstream3.app
import java.net.URLEncoder

/**
 * TMDB metadata for a title page: the site itself has no episode names, stills, logos or cast photos. Every call
 * answers null on failure, and the page's own details are used instead.
 */
internal object FourKHDHubTmdb {
    private const val TAG = "4KHDHub"
    private const val API = "https://api.themoviedb.org/3"
    private const val IMAGES = "https://image.tmdb.org/t/p"
    /** dulo.mov's TMDB key, from its JS bundle; Dulo and OmniStream use it too. */
    private const val KEY = "1865f43a0549ca50d341dd9ab8b29f49"
    /** TMDB allows 20 appended requests in one call. */
    private const val MAX_APPENDED = 20

    fun image(path: String?, size: String): String? = path?.let { "$IMAGES/$size$it" }

    private suspend fun get(path: String): String? = safely(TAG, "TMDB") {
        val separator = if ('?' in path) '&' else '?'
        app.get("$API/$path${separator}api_key=$KEY", timeout = 10L).takeIf { it.isSuccessful }?.text
    }

    /** [type] is `movie` or `tv`. */
    suspend fun find(type: String, title: String, year: Int?): Int? {
        val query = URLEncoder.encode(title, "UTF-8")
        val yearFilter = year?.let { "&${if (type == "tv") "first_air_date_year" else "year"}=$it" }.orEmpty()
        val json = get("search/$type?query=$query$yearFilter") ?: return null
        return FourKHDHubTmdbParser.parse(json, TmdbSearch::class.java)?.let { FourKHDHubTmdbParser.match(it, title) }
    }

    suspend fun details(type: String, id: Int): TmdbDetails? {
        val extras = if (type == "tv") "aggregate_credits,content_ratings" else "credits,release_dates"
        val json = get("$type/$id?append_to_response=external_ids,images,$extras&include_image_language=en,null")
            ?: return null
        return FourKHDHubTmdbParser.parse(json, TmdbDetails::class.java)
    }

    suspend fun seasons(id: Int, numbers: List<Int>): Map<Int, List<TmdbEpisode>> =
        numbers.chunked(MAX_APPENDED).flatMap { chunk ->
            val json = get("tv/$id?append_to_response=${chunk.joinToString(",") { "season/$it" }}")
            json?.let { FourKHDHubTmdbParser.seasons(it, chunk).toList() }.orEmpty()
        }.toMap()
}
