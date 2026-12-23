package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

/** `/api/browse` and `/api/similar` list [films] (shows too), `/api/anime` lists [cards]. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FlicxList(
    @JsonProperty("films") val films: List<FlicxCard>? = null,
    @JsonProperty("cards") val cards: List<FlicxCard>? = null,
    @JsonProperty("total") val total: Int? = null,
) {
    val items get() = films ?: cards.orEmpty()
}

/** `/api/search`: [results] without `full=1`, otherwise [films] and [shows]. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FlicxSearch(
    @JsonProperty("results") val results: List<FlicxCard>? = null,
    @JsonProperty("films") val films: List<FlicxCard>? = null,
    @JsonProperty("shows") val shows: List<FlicxCard>? = null,
    @JsonProperty("showsFirst") val showsFirst: Boolean? = null,
)

/** [id] is `tt…` or `anilist-…`; [slug] equals it for titles outside the site's own library. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FlicxCard(
    @JsonProperty("id") val id: String? = null,
    @JsonProperty("slug") val slug: String? = null,
    @JsonProperty("title") val title: String? = null,
    @JsonProperty("year") val year: Int? = null,
    @JsonProperty("rating") val rating: Double? = null,
    @JsonProperty("kind") val kind: String? = null,
    @JsonProperty("poster") val poster: String? = null,
    @JsonProperty("genres") val genres: List<String>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class FlicxEpisodes(@JsonProperty("episodes") val episodes: List<FlicxEpisode>? = null)

/** [plays] and [dub] say whether a (subbed) stream and a dub exist; `dub` only appears for anime. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FlicxEpisode(
    @JsonProperty("n") val number: Int? = null,
    @JsonProperty("title") val title: String? = null,
    @JsonProperty("overview") val overview: String? = null,
    @JsonProperty("still") val still: FlicxStill? = null,
    @JsonProperty("runtime") val runtime: Int? = null,
    @JsonProperty("aired") val aired: String? = null,
    @JsonProperty("rating") val rating: Double? = null,
    @JsonProperty("plays") val plays: Boolean? = null,
    @JsonProperty("dub") val dub: Boolean? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class FlicxStill(@JsonProperty("src") val src: String? = null)
