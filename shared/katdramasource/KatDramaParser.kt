package com.nropvox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.jsoup.Jsoup
import java.net.URLDecoder

/**
 * Pure parsing for dramahq.tv (KatDrama, formerly k-drama.in): a TMDB catalog whose pages embed their data as JSON in
 * `script#dhq-initial-data`, plus a JSON catalog API. Nothing here touches the network or the Cloudstream library.
 */
object KatDramaParser {
    data class Card(
        val url: String,
        val title: String,
        val poster: String?,
        val isMovie: Boolean,
        val year: Int?,
        val animation: Boolean,
    )

    data class CastMember(val name: String, val role: String?, val image: String?)

    data class Episode(val season: Int, val number: Int, val name: String?, val plot: String?, val still: String?, val date: String?)

    data class Details(
        val id: Int,
        val isMovie: Boolean,
        val title: String,
        val plot: String?,
        val poster: String?,
        val backdrop: String?,
        val year: Int?,
        val rating: Double?,
        val genres: List<String>,
        val cast: List<CastMember>,
        /** `(season number, page path)`, specials left out. */
        val seasons: List<Pair<Int, String>>,
        /** Episodes of the one season this page shows, unreleased ones left out. */
        val episodes: List<Episode>,
    )

    /** One HLS playlist; [languages] are the audio groups that list it. */
    data class Stream(val url: String, val server: String, val height: Int?, val languages: List<String>)

    /** What a watch page holds, with the title and episode it is for. */
    data class Watch(
        val id: Int?,
        val season: Int?,
        val episode: Int?,
        val streams: List<Stream>,
        /** `(label, file URL)`. */
        val subtitles: List<Pair<String, String>>,
    )

    // Providers whose playlists the page names by a direct CDN URL that plays without headers. MovieBox's direct
    // files answer 403, and Orbit has none; both are otherwise behind `/api/v1/` paths that refuse plain clients.
    private val playable = setOf("castle", "kisskh")

    private val mapper = ObjectMapper()

    // Saved titles from k-drama.in: `/detail/tv/queen-of-tears-215720`, `/detail/arcane-94605`.
    private val oldPageId = Regex("""k-drama\.in/(?:detail|watch)/(?:(tv|movie)/)?[^?#]*?-(\d+)(?:-episode-\d+)?/?(?:[?#].*)?$""")
    private val episodeTail = Regex("""/season-\d+/episode-\d+$""")

    /** `(type, tmdbId)` of a k-drama.in URL, or null for a dramahq.tv one. */
    fun idOf(url: String): Pair<String, Int>? {
        val match = oldPageId.find(url) ?: return null
        val id = match.groupValues[2].toIntOrNull() ?: return null
        return match.groupValues[1].ifEmpty { "tv" } to id
    }

    fun json(text: String): JsonNode? = runCatching { mapper.readTree(text) }.getOrNull()

    /** The JSON a server-rendered page embeds. */
    fun pageData(html: String): JsonNode? = Jsoup.parse(html).selectFirst("script#dhq-initial-data")?.let { json(it.data()) }

    /** The `results` of `catalog/discover` and `catalog/search`. */
    fun cards(root: JsonNode, base: String): List<Card> = root.path("results").mapNotNull { node ->
        val path = node.text("detailUrl") ?: return@mapNotNull null
        val title = node.text("title") ?: return@mapNotNull null
        val type = node.text("mediaType")
        if (type != "tv" && type != "movie") return@mapNotNull null
        val animation = node.path("genreIds").any { it.asInt() == 16 }
        Card(base + path, title, node.text("poster"), type == "movie", node.text("year")?.toIntOrNull(), animation)
    }

    fun hasNext(root: JsonNode, page: Int): Boolean = page < root.path("totalPages").asInt(0)

    /** `detailUrl` of a `catalog/resolve/<type>/<tmdbId>` answer. */
    fun detailPath(resolved: JsonNode): String? = resolved.text("detailUrl")

    /** The watch page of one movie or episode; the resolver names a series' first episode. */
    fun watchPath(resolved: JsonNode, season: Int, episode: Int): String? {
        val path = resolved.text("watchUrl") ?: return null
        return if (resolved.text("mediaType") == "movie") path
        else path.replace(episodeTail, "") + "/season-$season/episode-$episode"
    }

    /** A `/drama/<slug>`, `/drama/<slug>/season-<n>` or `/movie/<slug>` page. */
    fun details(data: JsonNode): Details? {
        val detail = data.path("detail")
        val id = detail.text("tmdbId")?.toIntOrNull() ?: return null
        val title = detail.text("title") ?: return null
        val seasons = detail.path("seasons").mapNotNull { season ->
            val number = season.path("seasonNumber").asInt(0)
            val path = season.text("seasonUrl") ?: return@mapNotNull null
            if (number > 0) number to path else null
        }
        val episodes = data.path("episodes").mapNotNull { node ->
            val number = node.path("episodeNumber").asInt(0)
            if (number <= 0 || node.path("isLocked").asBoolean(false)) return@mapNotNull null
            Episode(
                season = node.path("seasonNumber").asInt(1),
                number = number,
                name = node.text("name"),
                plot = node.text("overview"),
                still = node.text("still"),
                date = node.text("airDate"),
            )
        }
        return Details(
            id = id,
            isMovie = detail.text("mediaType") == "movie",
            title = title,
            plot = detail.text("overview"),
            poster = detail.text("poster"),
            backdrop = detail.text("backdrop"),
            year = detail.text("year")?.toIntOrNull(),
            rating = detail.text("rating")?.toDoubleOrNull()?.takeIf { it > 0 },
            genres = detail.path("genres").mapNotNull { it.text("name") },
            cast = detail.path("cast").mapNotNull { member ->
                val name = member.text("name") ?: return@mapNotNull null
                CastMember(name, member.text("character"), member.text("profile"))
            },
            seasons = seasons,
            episodes = episodes,
        )
    }

    /** A watch page: `warmPayload` is absent for titles the site hasn't extracted streams for yet. */
    fun watch(data: JsonNode): Watch {
        val payload = data.path("warmPayload")
        val streams = payload.path("audioLanguageGroups").flatMap { group ->
            val language = group.text("label")
            group.path("servers").flatMap servers@{ server ->
                val provider = server.text("providerId")
                if (provider !in playable || server.text("format") != "hls") return@servers emptyList()
                val name = server.text("server") ?: provider!!
                // Castle lists one playlist per quality; KissKH's qualities are signed proxy paths.
                val files = if (provider == "castle") {
                    server.path("qualities").mapNotNull { q -> q.text("directUrl")?.let { it to q.path("height").asInt(0) } }
                } else {
                    listOfNotNull(server.text("directCdnUrl")?.let { it to 0 })
                }
                files.filter { it.first.startsWith("https://") }
                    .map { (url, height) -> Stream(url, name, height.takeIf { it > 0 }, listOfNotNull(language)) }
            }
        }.groupBy { it.url }.map { (_, same) -> same.first().copy(languages = same.flatMap { it.languages }.distinct()) }
        val subtitles = payload.path("subtitleTracks").mapNotNull { track ->
            val file = track.text("src")?.let { upstream(it) } ?: return@mapNotNull null
            (track.text("label") ?: track.text("language") ?: "Unknown") to file
        }.distinctBy { it.second }
        return Watch(
            id = data.text("tmdbId")?.toIntOrNull(),
            season = data.text("season")?.toIntOrNull(),
            episode = data.text("episode")?.toIntOrNull(),
            streams = streams,
            subtitles = subtitles,
        )
    }

    /** Subtitle tracks go through `/api/v1/…?url=<file>` (Orbit's says `u=`); the file itself answers plain clients. */
    fun upstream(src: String): String? {
        val file = if (src.startsWith("/")) {
            src.substringAfter('?', "").split('&')
                .firstOrNull { it.startsWith("url=") || it.startsWith("u=") }
                ?.let { URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        } else src
        return file?.takeIf { it.startsWith("https://") }
    }

    private fun JsonNode.text(field: String): String? = get(field)?.takeIf { !it.isNull }?.asText()?.ifBlank { null }
}
