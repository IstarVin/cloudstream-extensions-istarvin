package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

/** A Typesense page of the site's search index. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class Hd4uSearch(val found: Int? = null, val hits: List<Hd4uHit>? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class Hd4uHit(val document: Hd4uDocument? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class Hd4uDocument(
    /** The WordPress post id. Entries injected into the index have other shapes. */
    val id: String? = null,
    @JsonProperty("post_title") val title: String? = null,
    /** Often on an older domain of the site: only the path is used. */
    val permalink: String? = null,
    @JsonProperty("post_thumbnail") val poster: String? = null,
    @JsonProperty("imdb_id") val imdbId: String? = null,
    val category: List<String>? = null,
)

/** One link of a title page, with the text that tells it apart (`720p HEVC [1GB]`, a pack's file name). */
data class Hd4uFile(val url: String, val label: String? = null)

/** What a movie or an episode plays from. [title] is the post title, read for the languages and the source of the rip. */
data class Hd4uLinks(val title: String? = null, val files: List<Hd4uFile> = emptyList())

/** Vidara `POST /api/stream`. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class Hd4uVidara(
    @JsonProperty("streaming_url") val url: String? = null,
    val subtitles: List<Hd4uVidaraSubtitle>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class Hd4uVidaraSubtitle(@JsonProperty("file_path") val file: String? = null, val language: String? = null)
