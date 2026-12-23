package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Movie or episode `data`: an IMDb id (with season and episode for shows), or for the site's anime section an AniList
 * id with an absolute episode. [lang] is `sub` or `dub` for anime; null asks for both.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FlicxLink(
    @JsonProperty("imdbId") val imdbId: String? = null,
    @JsonProperty("season") val season: Int? = null,
    @JsonProperty("episode") val episode: Int? = null,
    @JsonProperty("anilistId") val anilistId: Int? = null,
    @JsonProperty("lang") val lang: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class FlicxSources(@JsonProperty("sources") val sources: List<FlicxServer>? = null)

/** `group` is `dedicated` for the site's own copies, `external` for its backups and absent for anime servers. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class FlicxServer(
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("kind") val kind: String? = null,
    @JsonProperty("src") val src: String? = null,
    @JsonProperty("group") val group: String? = null,
    @JsonProperty("lang") val lang: String? = null,
    @JsonProperty("steady") val steady: Boolean? = null,
)
