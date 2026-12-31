package com.nropvox

import org.jsoup.nodes.Document

/** Pure reading of what a post's title page is built from, besides its files. */
object UHDMoviesDetails {
    private val youtubeId = Regex("""(?:youtube(?:-nocookie)?\.com/embed/|youtu\.be/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""")
    private val alias = Regex("""\s+AKA\s+""", RegexOption.IGNORE_CASE)
    private val notWord = Regex("""[^\p{L}\p{N}]+""")

    /** The first trailer embedded in the post; a series post has one per season. */
    fun trailer(doc: Document): String? = doc.select("div.entry-content iframe").firstNotNullOfOrNull { frame ->
        sequenceOf("src", "data-src", "data-lazy-src").firstNotNullOfOrNull { youtubeId.find(frame.attr(it)) }
    }?.let { "https://www.youtube.com/watch?v=${it.groupValues[1]}" }

    /** The names to ask TMDB for: `Kırık Hayatlar AKA Broken Lives` is known by either half. */
    fun names(title: String): List<String> = (listOf(title) + title.split(alias)).distinct()

    /** Words stay apart: `Snow Fall` is not `Snowfall`. */
    private fun key(title: String) =
        title.lowercase().replace("&", "and").replace("'", "").replace("’", "").replace(notWord, " ").trim()

    /**
     * The posts among [entries] for TMDB's recommendations, in TMDB's order. A movie must match by year too, since
     * remakes share their names; a show's post can be dated by a later season, but not from before the show.
     */
    fun onSite(hits: List<TmdbHit>, series: Boolean, entries: List<UhdEntry>): List<UhdEntry> {
        val byName = entries.filter { it.series == series && !it.collection }
            .sortedByDescending { it.updated }
            .groupBy { key(it.title) }
        return hits.mapNotNull { hit ->
            val posts = byName[key(hit.title ?: hit.name ?: return@mapNotNull null)] ?: return@mapNotNull null
            val year = (hit.releaseDate ?: hit.firstAirDate)?.take(4)?.toIntOrNull()
            posts.firstOrNull { post ->
                if (!series) post.year == year else post.year == null || year == null || post.year >= year
            }
        }.distinctBy { it.url }
    }
}
