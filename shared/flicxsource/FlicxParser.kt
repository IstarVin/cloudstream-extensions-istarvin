package com.nropvox

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue

/** Pure parsing of fli.cx's stream API: resolver URLs, server lists and master playlists. */
object FlicxParser {
    const val SITE = "https://fli.cx"

    private val mapper = jacksonObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    private val imdbId = Regex("""^tt\d{5,12}$""")
    private val resolution = Regex("""RESOLUTION=(\d+)x(\d+)""")

    // Width decides as well as height: a 2.4:1 film in 4K is only 1600 lines high.
    private val tiers = listOf(3840 to 2160, 2560 to 1440, 1920 to 1080, 1280 to 720, 852 to 480, 640 to 360)

    /** The server list(s) to ask for [link]: one by IMDb id, or one per audio language by AniList id. */
    fun sourceUrls(link: FlicxLink): List<String> {
        if (link.anilistId != null) {
            val base = "$SITE/api/sources/anime/${link.anilistId}?e=${link.episode ?: 1}"
            return when (link.lang) {
                "sub" -> listOf(base)
                "dub" -> listOf("$base&dub=1")
                else -> listOf(base, "$base&dub=1")
            }
        }
        val id = link.imdbId?.takeIf { imdbId.matches(it) } ?: return emptyList()
        val query = if (link.season != null && link.episode != null) "?s=${link.season}&e=${link.episode}" else ""
        return listOf("$SITE/api/sources/$id$query")
    }

    /**
     * The HLS servers in the order to try them, as tiers: the site's own copies, then its external backups (mostly
     * 503), then the `steady` one, which takes about 30 s to answer. A later tier only matters if the earlier ones fail.
     */
    fun serverTiers(body: String): List<List<FlicxServer>> {
        val servers = parse<FlicxSources>(body)?.sources.orEmpty()
            .filter { it.kind == "hls" && !it.src.isNullOrBlank() }
            .distinctBy { it.src }
        val (steady, quick) = servers.partition { it.steady == true }
        val (external, own) = quick.partition { it.group == "external" }
        return listOf(own, external, steady).filter { it.isNotEmpty() }
    }

    /** What tells [server] apart from the others in the player's list; empty for the site's own first copy. */
    fun serverLabel(server: FlicxServer, index: Int): String = when {
        server.lang == "sub" -> "Sub"
        server.lang == "dub" -> "Dub"
        server.group == "external" -> server.name.orEmpty()
        index > 0 -> "Mirror $index"
        else -> ""
    }

    fun absolute(url: String): String = if (url.startsWith("/")) SITE + url else url

    fun isPlaylist(body: String) = body.trimStart().startsWith("#EXTM3U")

    /** Quality tier of the best variant of a master playlist. */
    fun topQuality(master: String): Int? = resolution.findAll(master).mapNotNull { match ->
        val width = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
        val height = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
        tiers.firstOrNull { (w, h) -> width >= w * 9 / 10 || height >= h * 9 / 10 }?.second ?: height
    }.maxOrNull()

    private inline fun <reified T> parse(body: String): T? =
        if (body.trimStart().startsWith("{")) runCatching { mapper.readValue<T>(body) }.getOrNull() else null
}
