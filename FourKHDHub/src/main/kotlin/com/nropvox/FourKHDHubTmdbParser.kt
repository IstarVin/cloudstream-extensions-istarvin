package com.nropvox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

/** Pure reading of TMDB answers and of the domain list, so the JVM tests can reach them. */
object FourKHDHubTmdbParser {
    private val mapper = jacksonObjectMapper()
    private val notWord = Regex("""[^\p{L}\p{N}]+""")
    private val origin = Regex("""https://[a-z0-9-]+(\.[a-z0-9-]+)+""")

    private fun key(title: String) = title.lowercase().replace("&", "and").replace(notWord, "")

    fun <T> parse(json: String, type: Class<T>): T? = runCatching { mapper.readValue(json, type) }.getOrNull()

    /**
     * The result a search by [title] and year means: the first one with that name, else the only one. Several other
     * names mean no match, because wrong artwork and episode names are worse than none.
     */
    fun match(search: TmdbSearch, title: String): Int? {
        val hits = search.results.orEmpty()
        val wanted = key(title)
        val named = hits.firstOrNull { hit ->
            listOfNotNull(hit.title, hit.name, hit.originalTitle, hit.originalName).any { key(it) == wanted }
        }
        return (named ?: hits.singleOrNull())?.id
    }

    /** Episodes of the `season/<n>` blocks appended to a `tv/<id>` answer. */
    fun seasons(json: String, numbers: List<Int>): Map<Int, List<TmdbEpisode>> {
        val tree = runCatching { mapper.readTree(json) }.getOrNull() ?: return emptyMap()
        return numbers.associateWith { number ->
            tree.get("season/$number")?.let { runCatching { mapper.treeToValue(it, TmdbSeason::class.java) }.getOrNull() }
                ?.episodes.orEmpty()
        }
    }

    /** An English logo, else one without a language. The app cannot draw SVG. */
    fun logoPath(details: TmdbDetails): String? {
        val logos = details.images?.logos.orEmpty().filter { it.filePath?.endsWith(".svg", ignoreCase = true) == false }
        return (logos.firstOrNull { it.language == "en" } ?: logos.firstOrNull { it.language == null })?.filePath
    }

    /** US certification of a movie or series (`PG-13`, `TV-MA`), else India's. */
    fun certification(details: TmdbDetails): String? = listOf("US", "IN").firstNotNullOfOrNull { country ->
        val movie = details.releaseDates?.results.orEmpty().filter { it.country == country }
            .flatMap { it.releases.orEmpty() }.mapNotNull { it.certification }
        val series = details.contentRatings?.results.orEmpty().filter { it.country == country }.mapNotNull { it.rating }
        (movie + series).firstOrNull { it.isNotBlank() }
    }

    /** The origin the domain list gives [site], or null when it has no usable one. */
    fun domain(json: String, site: String): String? = runCatching { mapper.readTree(json) }.getOrNull()
        ?.get(site)?.asText()?.trim()?.trimEnd('/')?.lowercase()?.takeIf { origin.matches(it) }
}
