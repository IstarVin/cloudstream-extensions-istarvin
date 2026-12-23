package com.nropvox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

/** A title page, read from its JSON-LD block and the Next.js payload around it. */
data class FlicxPage(
    val title: String,
    val movie: Boolean,
    val imdbId: String?,
    val anilistId: Int?,
    val malId: Int?,
    val japaneseTitle: String?,
    val plot: String?,
    val year: Int?,
    val minutes: Int?,
    val genres: List<String>,
    val actors: List<String>,
    val poster: String?,
    val backdrop: String?,
    val rating: Double?,
    val trailer: String?,
    val seasons: List<Int>,
    val subbed: Int,
    val dubbed: Int,
)

/** Pure parsing for the Flicx catalog: title URLs, title pages and search order. */
object FlicxPageParser {
    private const val IMAGES = "https://s.fli.cx/a"

    private val mapper = jacksonObjectMapper()
    private val jsonLd = Regex("""<script type="application/ld\+json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
    private val redirect = Regex("""NEXT_REDIRECT;replace;(/(?:tv|movie|title|anime)/[^;\\"]+);""")
    private val animeUrl = Regex("""/anime/(\d+)""")
    private val imdb = Regex("""imdb\.com/title/(tt\d+)""")
    private val mal = Regex("""myanimelist\.net/anime/(\d+)""")
    private val runtime = Regex("""^PT(?:(\d+)H)?(?:(\d+)M)?""")

    // The payload is JSON inside a JavaScript string, so its quotes are escaped.
    private val trailerIds = Regex("""\\"ids\\":\[\\"([A-Za-z0-9_-]{11})\\"""")
    private val season = Regex("""\\"n\\":(\d+),\\"name\\":\\"[^"]*\\",\\"year\\":[^,]*,\\"episodes\\":\d+,\\"playing\\":\d+""")

    /** Library titles have their own slug; anything else is addressed by IMDb id, anime by AniList id. */
    fun titleUrl(card: FlicxCard): String? {
        val slug = card.slug ?: card.id ?: return null
        return FlicxParser.SITE + when {
            slug.startsWith("anilist-") -> "/anime/" + slug.removePrefix("anilist-")
            isImdbId(slug) -> "/title/$slug"
            card.kind == "show" -> "/tv/$slug"
            else -> "/movie/$slug"
        }
    }

    fun poster(card: FlicxCard): String? = card.poster ?: card.id?.takeIf(::isImdbId)?.let { "$IMAGES/poster/medium/$it/img" }

    /** The site mixes these into its anime lists and search, and this plugin is for general audiences. */
    fun isAdult(card: FlicxCard) = card.genres.orEmpty().any { it in adultGenres }

    fun isAnime(card: FlicxCard) = card.id.orEmpty().startsWith("anilist-")

    /** The slug the API knows a title page by. */
    fun slug(url: String): String =
        animeUrl.find(url)?.let { "anilist-" + it.groupValues[1] } ?: url.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')

    /** Where a page that only redirects points to, e.g. `/title/tt1375666` to `/movie/inception-2010`. */
    fun redirect(html: String): String? = redirect.find(html)?.groupValues?.get(1)?.let { FlicxParser.SITE + it }

    fun page(html: String, url: String): FlicxPage? {
        val data = jsonLd.findAll(html).firstNotNullOfOrNull { match ->
            runCatching { mapper.readTree(match.groupValues[1]) }.getOrNull()?.takeIf { it.text("@type") in types }
        } ?: return null
        val links = data.path("sameAs").joinToString(" ") { it.asText() }
        val imdbId = imdb.find(links)?.groupValues?.get(1)
        val anilistId = animeUrl.find(url)?.groupValues?.get(1)?.toIntOrNull()
        val images = data.path("image").map { it.asText() }
        val listed = data.path("containsSeason").mapNotNull { it.path("seasonNumber").takeIf(JsonNode::isInt)?.asInt() }
        val (subbed, dubbed) = anilistId?.let { counts(html, it) } ?: (0 to 0)
        return FlicxPage(
            title = data.text("name") ?: return null,
            movie = data.text("@type") == "Movie",
            imdbId = imdbId,
            anilistId = anilistId,
            malId = mal.find(links)?.groupValues?.get(1)?.toIntOrNull(),
            japaneseTitle = data.text("alternateName"),
            plot = data.text("description"),
            year = (data.text("datePublished") ?: data.text("startDate"))?.take(4)?.toIntOrNull(),
            minutes = data.text("duration")?.let(::minutes),
            genres = data.path("genre").map { it.asText() },
            actors = data.path("actor").mapNotNull { it.text("name") },
            // Titles outside the library list no images, but the image host serves them by IMDb id all the same.
            poster = images.firstOrNull { "/poster/" in it } ?: imdbId?.let { "$IMAGES/poster/large/$it/img" },
            backdrop = images.firstOrNull { "/background/" in it } ?: imdbId?.let { "$IMAGES/background/medium/$it/img" },
            rating = rating(html, slug(url)),
            trailer = trailerIds.find(html)?.groupValues?.get(1),
            seasons = listed.ifEmpty { season.findAll(html).mapNotNull { it.groupValues[1].toIntOrNull() }.toList() }
                .filter { it > 0 }.distinct().sorted(),
            subbed = subbed,
            dubbed = dubbed,
        )
    }

    fun minutes(duration: String): Int? {
        val (hours, minutes) = runtime.find(duration)?.destructured ?: return null
        return ((hours.toIntOrNull() ?: 0) * 60 + (minutes.toIntOrNull() ?: 0)).takeIf { it > 0 }
    }

    /** The API gives at most 100 episodes a call. */
    fun episodeRanges(total: Int): List<IntRange> = (1..total step 100).map { it..minOf(it + 99, total) }

    /** Films and shows in the site's order, with titles that contain the query ahead of its fuzzy matches. */
    fun searchOrder(result: FlicxSearch, query: String): List<FlicxCard> {
        val films = result.films.orEmpty()
        val shows = result.shows.orEmpty()
        val all = result.results ?: if (result.showsFirst == true) shows + films else films + shows
        val wanted = plain(query)
        return all.distinctBy { it.id }.sortedBy { wanted !in plain(it.title.orEmpty()) }
    }

    /** Null for anime: its playlists carry their own subtitles, and AniList numbering doesn't fit OpenSubtitles. */
    fun subtitlesUrl(link: FlicxLink): String? {
        val id = link.imdbId?.takeIf { link.anilistId == null && isImdbId(it) } ?: return null
        val path = if (link.season != null && link.episode != null) "series/$id:${link.season}:${link.episode}" else "movie/$id"
        return "https://opensubtitles-v3.strem.io/subtitles/$path.json"
    }

    /** At most [perLanguage] files of each language as `(language code, url)`, in the addon's order. */
    fun subtitles(json: String, perLanguage: Int): List<Pair<String, String>> =
        runCatching { mapper.readTree(json) }.getOrNull()?.path("subtitles")?.toList().orEmpty()
            .mapNotNull { (it.text("lang") ?: return@mapNotNull null) to (it.text("url") ?: return@mapNotNull null) }
            .groupBy { it.first }
            .flatMap { it.value.take(perLanguage) }

    /** OpenSubtitles' own codes for regional variants, which no ISO 639 table knows. */
    fun regionalLanguage(code: String): String? = when (code) {
        "pob" -> "Portuguese (Brazil)"
        "spl" -> "Spanish (Latin America)"
        "spn" -> "Spanish (Spain)"
        "zht" -> "Chinese (Traditional)"
        "zhe" -> "Chinese (Bilingual)"
        "mne" -> "Montenegrin"
        else -> null
    }

    private fun plain(text: String) = text.lowercase().filter { it.isLetterOrDigit() }

    private fun isImdbId(id: String) = id.startsWith("tt") && id.length > 6 && id.drop(2).all { it.isDigit() }

    private fun rating(html: String, slug: String): Double? =
        Regex("""\\"slug\\":\\"${Regex.escape(slug)}\\",\\"title\\":.{0,300}?\\"rating\\":(\d+(?:\.\d+)?)""")
            .find(html)?.groupValues?.get(1)?.toDoubleOrNull()

    /** How many episodes are subbed and dubbed; one of each at most for a film. */
    private fun counts(html: String, anilistId: Int): Pair<Int, Int>? =
        Regex("""\\"anilist\\":$anilistId,\\"title\\":.{0,300}?\\"sub\\":(\d+),\\"dub\\":(\d+)""")
            .find(html)?.destructured?.let { (sub, dub) -> sub.toInt() to dub.toInt() }

    private fun JsonNode.text(key: String): String? = get(key)?.takeIf { it.isTextual }?.asText()?.takeIf { it.isNotBlank() }

    private val adultGenres = setOf("Hentai", "Adult", "Erotica")
    private val types = setOf("Movie", "TVSeries")
}
