package com.nropvox

/** A post card of the home and category pages; [title] is the raw post title. */
data class UhdCard(val url: String, val title: String, val poster: String?)

/**
 * A post as its sitemap entry shows it. [title], [year] and [series] come from the URL slug, [label] is the slug as
 * words for reading season mentions, and [updated] is the `lastmod` date.
 */
data class UhdEntry(
    val url: String,
    val title: String,
    val year: Int?,
    val series: Boolean,
    val collection: Boolean,
    val label: String,
    val poster: String?,
    val updated: String,
)

/** One download button: the release line above it, its size, and the gate [url] behind it. */
data class UhdFile(val release: String, val size: String?, val url: String)

/** A [file] with what it holds: a series episode, or a movie (named for collection posts). */
data class UhdRelease(
    val file: UhdFile,
    val season: Int? = null,
    val episode: Int? = null,
    val movie: String? = null,
    val year: Int? = null,
)

data class UhdPost(
    val title: String,
    val year: Int?,
    val series: Boolean,
    val collection: Boolean,
    val anime: Boolean,
    val poster: String?,
    val plot: String?,
    val releases: List<UhdRelease>,
)

/** Episode or movie data: every quality of it. */
data class UhdLink(val files: List<UhdFile>)
