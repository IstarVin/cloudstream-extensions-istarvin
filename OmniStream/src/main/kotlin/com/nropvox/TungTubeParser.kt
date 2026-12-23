package com.nropvox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/**
 * Pure parsing for TungTube (media.tung.download): the release list, the play request and its answer. The shapes are
 * the ones the site's own `app.js` (v126) reads and sends.
 */
internal object TungTubeParser {
    private val mapper = jacksonObjectMapper()

    const val SITE = "https://media.tung.download"

    /** At most this many play requests per title: one per quality. */
    private const val MAX_PICKS = 3

    private val hash = Regex("""^[A-Za-z0-9]{32,64}$""")
    private val height = Regex("""(?i)\b(2160|1440|1080|720|576|480|360)p\b""")
    private val fourK = Regex("""(?i)\b(4k|uhd)\b""")

    data class Release(
        val infoHash: String,
        val magnet: String?,
        val title: String?,
        val height: Int?,
        val size: Long?,
        val source: String?,
        val cached: Boolean,
    )

    /** A file that is ready to play. [raced] = the server answered with another release than the one asked for. */
    data class Ready(val url: String, val file: String?, val raced: Boolean, val subtitles: List<Pair<String, String>>)

    fun streamsUrl(type: String, id: Int, season: Int?, episode: Int?): String {
        val query = if (type == "tv") "season=${season ?: 1}&episode=${episode ?: 1}&" else ""
        return "$SITE/api/streams/$type/$id?${query}hevc=1"
    }

    fun releases(json: String): List<Release> = node(json)?.get("items")?.mapNotNull { item ->
        val infoHash = item.text("info_hash")?.takeIf { hash.matches(it) } ?: return@mapNotNull null
        val title = item.text("title")
        Release(
            infoHash = infoHash,
            magnet = item.text("magnet"),
            title = title,
            height = quality(item.text("quality")) ?: quality(title),
            size = item.get("size")?.asLong()?.takeIf { it > 0 },
            source = item.text("source"),
            cached = item.get("cached")?.asBoolean() == true,
        )
    }.orEmpty()

    /**
     * The first (the server's best) release of each quality, highest first. Only cached ones: asking for any other makes
     * the server start downloading the torrent, which can't play in time and costs it bandwidth.
     */
    fun picks(releases: List<Release>): List<Release> =
        releases.filter { it.cached }.distinctBy { it.height }.sortedByDescending { it.height ?: 0 }.take(MAX_PICKS)

    fun playBody(release: Release, link: OmniLink): String = mapper.writeValueAsString(
        linkedMapOf<String, Any?>(
            "info_hash" to release.infoHash,
            "magnet" to release.magnet,
            "season" to link.season,
            "episode" to link.episode,
            "label" to label(link),
            "direct" to true,
            "tmdb" to link.id,
            "media" to link.type,
            "hevc" to 1,
            "avoid" to emptyList<String>(),
        ).filterValues { it != null }
    )

    private fun label(link: OmniLink) =
        if (link.type == "tv") "${link.title} S${link.season}:E${link.episode}" else listOfNotNull(link.title, link.year).joinToString(" ")

    /** Null unless the answer is `ready`; `preparing` and `error` have nothing to play. */
    fun ready(json: String): Ready? {
        val answer = node(json) ?: return null
        if (answer.text("state") != "ready") return null
        val url = answer.text("url")?.let { runCatching { URI(SITE).resolve(it).toString() }.getOrNull() }
            ?.takeIf { it.startsWith("https://") } ?: return null
        val torrent = answer.text("torrent_id")
        val subtitles = if (torrent == null) emptyList() else answer.get("subtitles")?.mapNotNull { subtitle ->
            val id = subtitle.text("id") ?: return@mapNotNull null
            (subtitle.text("name") ?: "English") to "$SITE/api/subtitle/$torrent/$id"
        }.orEmpty()
        return Ready(url, answer.text("file") ?: fileName(url), answer.text("raced") != null, subtitles)
    }

    private fun fileName(url: String): String? =
        runCatching { URLDecoder.decode(url.substringBefore('?').substringAfterLast('/'), "UTF-8") }.getOrNull()?.takeIf { it.isNotBlank() }

    fun quality(text: String?): Int? {
        if (text == null) return null
        return height.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: if (fourK.containsMatchIn(text)) 2160 else null
    }

    /** `TungTube 1080p WEB-DL 4.2 GB`; size and source are left out when the server swapped the release. */
    fun linkName(name: String, release: Release, ready: Ready): String {
        val height = heightOf(release, ready)
        val details = if (ready.raced) emptyList() else listOfNotNull(release.source, release.size?.let(::gigabytes))
        return (listOfNotNull(name, height?.let { if (it >= 2160) "4K" else "${it}p" }) + details).joinToString(" ")
    }

    fun heightOf(release: Release, ready: Ready): Int? =
        if (ready.raced) quality(ready.file) else release.height ?: quality(ready.file)

    private fun gigabytes(bytes: Long) = String.format(Locale.ROOT, "%.1f GB", bytes / 1e9)

    private fun node(json: String): JsonNode? =
        if (json.trimStart().startsWith("{")) runCatching { mapper.readTree(json) }.getOrNull() else null

    private fun JsonNode.text(key: String): String? =
        get(key)?.takeIf { it.isValueNode && !it.isNull }?.asText()?.takeIf { it.isNotBlank() }
}
