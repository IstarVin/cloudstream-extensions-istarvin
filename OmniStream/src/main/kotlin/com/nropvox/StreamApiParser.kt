package com.nropvox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper

/**
 * Pure parsing for the two JSON APIs that answer with ready HLS playlists of several backends each: MoverNerds
 * (one request) and FrameX (one request per backend). Read as a tree, because the field types vary by backend.
 */
internal object StreamApiParser {
    const val MOVERNERDS = "https://api.movenerds.space/api"
    const val MOVERNERDS_SITE = "https://movenerds.space/"
    const val FRAMEX = "https://api.framextv.app/api"
    const val FRAMEX_SITE = "https://framextv.app"

    /** FrameX's backends that had streams when last checked (2026-12-31); `nebula` never did. */
    val FRAMEX_BACKENDS = listOf("polaris", "vexa", "cobalt", "light", "chorus", "vega", "cygnus", "drift")

    private const val SUBTITLES_PER_LANGUAGE = 2

    /** [height] is null when only the playlist itself can tell. [headers] are the ones the API asks for. */
    data class Stream(val label: String, val url: String, val height: Int?, val hls: Boolean, val headers: Map<String, String> = emptyMap())
    data class Subtitle(val label: String, val url: String)
    data class Answer(val streams: List<Stream>, val subtitles: List<Subtitle>)

    private val mapper = ObjectMapper()
    private val heightLabel = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE)
    private val endingHeight = Regex("""(?: ·)? (?:\d{3,4}p|4K)$""", RegexOption.IGNORE_CASE)
    // `…/hls/<id>/720/index.m3u8`: these are labelled "1080p / Auto", but the path is what is served.
    private val heightPath = Regex("""/hls(?:_\w+)?/[^/]+/(\d{3,4})/""")

    fun moverNerdsUrl(type: String, id: Int, season: Int?, episode: Int?): String =
        "$MOVERNERDS/stream?tmdbId=$id&type=$type" + (if (type == "tv") "&season=$season&episode=$episode" else "") + "&language=en"

    fun frameXUrl(backend: String, type: String, id: Int, season: Int?, episode: Int?): String =
        "$FRAMEX/stream?type=$type&id=$id" + (if (type == "tv") "&season=$season&episode=$episode" else "") + "&provider=$backend"

    /** `primarySources` holds the backends' best, `allProviders` every one by backend. */
    fun moverNerds(json: String): Answer {
        val root = read(json) ?: return Answer(emptyList(), emptyList())
        val nodes = root.path("primarySources").toList() + root.path("allProviders").flatMap { it.toList() }
        val streams = nodes.mapNotNull { node ->
            // `VidNest • FlixHQ (1080p Ultra FHD (Master)) (4K Ultra HD)`: the quality has its own field.
            val server = node.text("name")?.substringBefore(" (")?.trim() ?: "Server"
            val language = node.text("language")?.takeUnless { it.lowercase() in setOf("en", "english") }
            stream(node, listOfNotNull(server, language?.replaceFirstChar(Char::uppercase)).joinToString(" · "))
        }
        return Answer(distinct(streams), subtitles(root))
    }

    fun frameX(json: String): Answer {
        val root = read(json) ?: return Answer(emptyList(), emptyList())
        val streams = root.path("sources").mapNotNull { node ->
            // `Prism · English · 1080p`: the player shows a known height itself.
            stream(node, node.text("server") ?: "Server")?.let { if (it.height == null) it else it.copy(label = server(it.label)) }
        }
        return Answer(distinct(streams), subtitles(root))
    }

    /** [label] without a resolution at its end, so that a server is one entry in the source priorities. */
    fun server(label: String): String = label.replace(endingHeight, "")

    /** The same file comes back from several backends, signed differently each time, so the query doesn't count. */
    fun distinct(streams: List<Stream>): List<Stream> = streams.distinctBy(::fileKey)

    /** A proxy URL names its file in the query, so there the whole URL is the key. */
    fun fileKey(stream: Stream): String =
        if ("/proxy" in stream.url.substringBefore('?')) stream.url else stream.url.substringBefore('?')

    private fun stream(node: JsonNode, label: String): Stream? {
        val url = node.text("url")?.takeIf { it.startsWith("http") } ?: return null
        val type = node.text("type")?.lowercase()
        // DASH would need its own link type, and none of the backends serves it.
        if (type == "dash" || type == "embed" || type == "iframe" || ".mpd" in url) return null
        // The headers are the ones the file's own host wants. The API's proxy sends those itself and answers 403 to
        // any Referer but its site's, which the source falls back to when a stream has none.
        val proxied = url.startsWith("$MOVERNERDS/") || url.startsWith("$FRAMEX/")
        val headers = if (proxied) emptyMap() else node.path("headers").fields().asSequence().mapNotNull { (key, value) ->
            value.takeIf { it.isTextual }?.let { key to it.asText() }
        }.toMap()
        return Stream(label, url, height(node.text("quality"), url), type != "mp4", headers)
    }

    fun height(quality: String?, url: String): Int? {
        heightPath.find(url)?.let { return it.groupValues[1].toInt() }
        if (quality == null || quality.contains("auto", true)) return null
        if (quality.contains("4K", true)) return 2160
        return heightLabel.find(quality)?.groupValues?.get(1)?.toInt()
    }

    private fun subtitles(root: JsonNode): List<Subtitle> = root.path("subtitles").mapNotNull { node ->
        val url = node.text("url")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
        // `English - Citadel` names the backend after the language.
        val label = (node.text("language")?.takeIf { it.length > 3 } ?: node.text("label") ?: node.text("language"))
            ?.substringBefore(" - ")?.trim() ?: return@mapNotNull null
        Subtitle(label, url)
    }.distinctBy { it.url }.groupBy { it.label.lowercase() }.flatMap { it.value.take(SUBTITLES_PER_LANGUAGE) }

    private fun read(json: String): JsonNode? = runCatching { mapper.readTree(json) }.getOrNull()?.takeIf { it.isObject }

    private fun JsonNode.text(field: String): String? = get(field)?.takeIf { it.isValueNode && !it.isNull }?.asText()?.takeIf { it.isNotBlank() }
}
