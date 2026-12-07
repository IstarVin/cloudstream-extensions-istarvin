package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

/** Movie or episode `data`: what the BikiniFlix resolver is keyed by (the site lists TMDB titles). */
@JsonIgnoreProperties(ignoreUnknown = true)
data class BikiniFlixLink(
    @JsonProperty("id") val id: Int,
    @JsonProperty("type") val type: String,
    @JsonProperty("title") val title: String? = null,
    @JsonProperty("year") val year: Int? = null,
    @JsonProperty("season") val season: Int? = null,
    @JsonProperty("episode") val episode: Int? = null,
)

/** `/source1/...` answer: a master playlist path, its captions and how its segments are disguised (`none` = not). */
@JsonIgnoreProperties(ignoreUnknown = true)
data class BikiniFlixAnswer(
    @JsonProperty("url") val url: String? = null,
    @JsonProperty("encoded") val encoded: String? = null,
    @JsonProperty("captions") val captions: List<BikiniFlixCaption>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class BikiniFlixCaption(
    @JsonProperty("url") val url: String? = null,
    @JsonProperty("label") val label: String? = null,
    @JsonProperty("language") val language: String? = null,
)
