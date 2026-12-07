package com.nropvox

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import java.net.URLEncoder
import java.util.Locale

/** Pure parsing for bikiniflix.xyz: the resolver URL, its answer, asset paths and the master playlist. */
object BikiniFlixParser {
    private val mapper = jacksonObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    const val MEDIA = "https://media.bikiniflix.xyz"

    // The same shape the site's own player accepts; a literal `-` last in the class needs no escape in ICU.
    private val playlistPath = Regex("""^/asset/bikini1/[A-Za-z0-9_-]+(?:\.m3u8)?$""")
    private val captionPath = Regex("""^/asset/bikini1/[A-Za-z0-9_-]+$""")
    private val resolution = Regex("""RESOLUTION=(\d+)x(\d+)""")
    private val titleRef = Regex("""/(movie|tv)/(\d+)""")

    /** `(type, tmdbId)` from a title URL such as `https://bikiniflix.xyz/title/tv/1396`. */
    fun titleRef(url: String): Pair<String, Int>? =
        titleRef.find(url)?.destructured?.let { (type, id) -> id.toIntOrNull()?.let { type to it } }

    fun titleUrl(mainUrl: String, type: String, id: Int) = "$mainUrl/title/$type/$id"

    /**
     * `bikini1`'s resolver URL. `title` is required (the answer is an empty 400 without it); `format=png` makes the
     * playlist path end in `.m3u8`.
     */
    fun sourceUrl(link: BikiniFlixLink): String {
        val path = if (link.type == "tv") "tv/${link.id}/${link.season ?: 1}/${link.episode ?: 1}" else "movie/${link.id}"
        val query = listOfNotNull(
            "format=png",
            "title=" + URLEncoder.encode(link.title?.takeIf { it.isNotBlank() } ?: "Unknown", "UTF-8"),
            link.year?.let { "year=$it" },
        ).joinToString("&")
        return "$MEDIA/source1/$path?$query"
    }

    /** Null for a miss (`error code: 502`) or anything that is not JSON. */
    fun answer(body: String): BikiniFlixAnswer? =
        if (body.trimStart().startsWith("{")) runCatching { mapper.readValue<BikiniFlixAnswer>(body) }.getOrNull() else null

    /** Absolute playlist URL of an answer whose segments are plain; the XOR-disguised ones (`bikini4`) can't be played. */
    fun playlistUrl(answer: BikiniFlixAnswer): String? {
        val path = answer.url?.takeIf { playlistPath.matches(it) } ?: return null
        if (answer.encoded != null && answer.encoded != "none") return null
        return MEDIA + path
    }

    /** Captions with a path the site would accept, as `(name, absolute url)`. */
    fun captions(answer: BikiniFlixAnswer): List<Pair<String, String>> =
        answer.captions.orEmpty().mapNotNull { caption ->
            val path = caption.url?.takeIf { captionPath.matches(it) } ?: return@mapNotNull null
            captionName(caption) to MEDIA + path
        }

    private fun captionName(caption: BikiniFlixCaption): String {
        val code = caption.language?.takeIf { it.isNotBlank() } ?: caption.label.orEmpty()
        val language = if (code.length in 2..3 && code.all { it.isLetter() }) Locale(code.lowercase()).getDisplayLanguage(Locale.ENGLISH) else ""
        return language.takeIf { it.isNotBlank() && !it.equals(code, true) } ?: caption.label?.takeIf { it.isNotBlank() } ?: "Unknown"
    }

    fun isPlaylist(body: String) = body.trimStart().startsWith("#EXTM3U")

    /** Height of the tallest variant of a master playlist. */
    fun topHeight(master: String): Int? =
        resolution.findAll(master).mapNotNull { it.groupValues[2].toIntOrNull() }.maxOrNull()

    /** Japanese animation (genre 16 from JP), the way the other TMDB-catalog plugins tell anime apart. */
    fun isAnime(genreIds: List<Int>?, originCountry: List<String>?): Boolean =
        genreIds.orEmpty().contains(16) && originCountry.orEmpty().contains("JP")
}
