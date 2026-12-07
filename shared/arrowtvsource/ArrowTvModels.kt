package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

/** Movie or episode `data` of ArrowTV: what the stream backends are queried with (they are keyed by TMDB id). */
data class ArrowTvLink(
    @JsonProperty("id") val id: Int,
    @JsonProperty("type") val type: String,
    @JsonProperty("season") val season: Int? = null,
    @JsonProperty("episode") val episode: Int? = null,
)

/** `https://punkflix.net/movie/<id>.json` and `/tv/<id>/<season>/<episode>.json`. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ArrowTvPunkflix(
    @JsonProperty("direct_playable") val directPlayable: Boolean? = null,
    @JsonProperty("quality") val quality: ArrowTvPunkflixQuality? = null,
    @JsonProperty("stream") val stream: ArrowTvPunkflixStream? = null,
    @JsonProperty("remux_playable") val remuxPlayable: Boolean? = null,
    @JsonProperty("subtitles") val subtitles: List<ArrowTvPunkflixSubtitle>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ArrowTvPunkflixQuality(
    @JsonProperty("resolution") val resolution: String? = null,
    @JsonProperty("video_codec") val videoCodec: String? = null,
    @JsonProperty("hdr") val hdr: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ArrowTvPunkflixStream(
    @JsonProperty("original") val original: String? = null,
    @JsonProperty("remux") val remux: String? = null,
    @JsonProperty("hls") val hls: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ArrowTvPunkflixSubtitle(
    @JsonProperty("language") val language: String? = null,
    @JsonProperty("title") val title: String? = null,
    @JsonProperty("url") val url: String? = null,
)

/** The JSON mode of proxy.yenime.net and proxy1.flikhub.net: `{source: {...}, subtitles: [...]}`. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ArrowTvProxyResponse(
    @JsonProperty("source") val source: ArrowTvProxySource? = null,
    @JsonProperty("subtitles") val subtitles: List<ArrowTvProxySubtitle>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ArrowTvProxySource(
    @JsonProperty("source") val source: String? = null,
    @JsonProperty("label") val label: String? = null,
    @JsonProperty("url") val url: String? = null,
    @JsonProperty("type") val type: String? = null,
    @JsonProperty("qualities") val qualities: List<ArrowTvProxyQuality>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ArrowTvProxyQuality(
    @JsonProperty("quality") val quality: String? = null,
    @JsonProperty("url") val url: String? = null,
    @JsonProperty("type") val type: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ArrowTvProxySubtitle(
    @JsonProperty("label") val label: String? = null,
    @JsonProperty("file") val file: String? = null,
    @JsonProperty("type") val type: String? = null,
)
