package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbSearch(val results: List<TmdbHit>? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbHit(
    val id: Int? = null,
    val title: String? = null,
    val name: String? = null,
    @JsonProperty("original_title") val originalTitle: String? = null,
    @JsonProperty("original_name") val originalName: String? = null,
    @JsonProperty("release_date") val releaseDate: String? = null,
    @JsonProperty("first_air_date") val firstAirDate: String? = null,
)

/** `movie/<id>`, `tv/<id>` or `collection/<id>` with credits, external ids, images and certifications appended. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbDetails(
    val id: Int? = null,
    val overview: String? = null,
    @JsonProperty("poster_path") val posterPath: String? = null,
    @JsonProperty("backdrop_path") val backdropPath: String? = null,
    @JsonProperty("vote_average") val voteAverage: Double? = null,
    val genres: List<TmdbGenre>? = null,
    val runtime: Int? = null,
    /** Movies only. */
    @JsonProperty("release_date") val releaseDate: String? = null,
    @JsonProperty("episode_run_time") val episodeRunTime: List<Int>? = null,
    val status: String? = null,
    @JsonProperty("imdb_id") val imdbId: String? = null,
    @JsonProperty("external_ids") val externalIds: TmdbExternalIds? = null,
    /** Movies only. */
    val credits: TmdbCredits? = null,
    /** Series only: `credits` of a series lists just its latest season's regulars. */
    @JsonProperty("aggregate_credits") val aggregateCredits: TmdbCredits? = null,
    val images: TmdbImages? = null,
    /** Movies only. */
    @JsonProperty("release_dates") val releaseDates: TmdbReleases? = null,
    /** Series only. */
    @JsonProperty("content_ratings") val contentRatings: TmdbRatings? = null,
    /** Only when asked for. */
    val recommendations: TmdbSearch? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbGenre(val name: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbExternalIds(@JsonProperty("imdb_id") val imdbId: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbCredits(val cast: List<TmdbCast>? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbCast(
    val name: String? = null,
    /** In `credits`; `aggregate_credits` lists [roles]. */
    val character: String? = null,
    val roles: List<TmdbRole>? = null,
    @JsonProperty("profile_path") val profilePath: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbRole(val character: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbImages(val logos: List<TmdbLogo>? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbLogo(
    @JsonProperty("file_path") val filePath: String? = null,
    @JsonProperty("iso_639_1") val language: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbReleases(val results: List<TmdbCountryReleases>? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbCountryReleases(
    @JsonProperty("iso_3166_1") val country: String? = null,
    @JsonProperty("release_dates") val releases: List<TmdbRelease>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbRelease(val certification: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbRatings(val results: List<TmdbRating>? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbRating(@JsonProperty("iso_3166_1") val country: String? = null, val rating: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbSeason(val episodes: List<TmdbEpisode>? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TmdbEpisode(
    @JsonProperty("episode_number") val number: Int? = null,
    val name: String? = null,
    val overview: String? = null,
    @JsonProperty("still_path") val stillPath: String? = null,
    @JsonProperty("air_date") val airDate: String? = null,
    val runtime: Int? = null,
    @JsonProperty("vote_average") val voteAverage: Double? = null,
)
