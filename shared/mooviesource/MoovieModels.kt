package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

/** Movie or episode `data`: what moovie.fun's resolver is keyed by (the site lists TMDB titles). */
@JsonIgnoreProperties(ignoreUnknown = true)
data class MoovieLink(
    @JsonProperty("id") val id: Int,
    @JsonProperty("type") val type: String,
    @JsonProperty("season") val season: Int? = null,
    @JsonProperty("episode") val episode: Int? = null,
)

/** `lightspeed.moovie.fun/resolve` answer: a master playlist behind its own proxy, with subtitles. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class MoovieAnswer(
    @JsonProperty("success") val success: Boolean? = null,
    @JsonProperty("streamUrl") val streamUrl: String? = null,
    @JsonProperty("subtitles") val subtitles: List<MoovieSubtitle>? = null,
    @JsonProperty("error") val error: String? = null,
)

/** [label] is a two-letter code or `und`; [lang] is `en` whatever the language, so it is not read. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class MoovieSubtitle(
    @JsonProperty("label") val label: String? = null,
    @JsonProperty("url") val url: String? = null,
)
