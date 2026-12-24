package com.nropvox

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.api.Log
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink

/** Movie or episode `data` of KatDrama; movies use season 1, episode 1 like the site. */
data class KatLink(
    @JsonProperty("id") val id: Int,
    @JsonProperty("type") val type: String,
    @JsonProperty("s") val season: Int,
    @JsonProperty("e") val episode: Int,
    @JsonProperty("title") val title: String,
    @JsonProperty("year") val year: Int? = null,
)

/**
 * dramahq.tv's streams, keyed by TMDB id: the watch page embeds the HLS playlists (Castle and KissKH) and subtitle
 * tracks it has for a title. Shared by the KatDrama and OmniStream plugins.
 */
object KatDramaSource {
    const val SITE = "https://dramahq.tv"
    private const val TIMEOUT_S = 30L

    suspend fun load(
        link: KatLink,
        name: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val movie = link.type == "movie"
        val resolved = resolve(if (movie) "movie" else "tv", link.id) ?: return false
        val path = KatDramaParser.watchPath(resolved, link.season, link.episode) ?: return false
        val data = KatDramaParser.pageData(app.get("$SITE$path", timeout = TIMEOUT_S).text) ?: run {
            Log.w(name, "No page data on $path")
            return false
        }
        val watch = KatDramaParser.watch(data)
        if (watch.id != link.id || (!movie && (watch.season != link.season || watch.episode != link.episode))) {
            Log.w(name, "$path is id ${watch.id} S${watch.season}E${watch.episode}, not the one asked for; skipped")
            return false
        }
        if (watch.streams.isEmpty()) {
            // The site extracts other titles on demand through `/api/v1/extract/`, which refuses plain clients.
            Log.i(name, "No streams on $path")
            return false
        }
        watch.subtitles.forEach { (label, url) -> subtitleCallback(newSubtitleFile(label, url)) }
        watch.streams.forEach { stream ->
            // Castle segments are MPEG-TS named `.jpg`, so the playlist goes to the player as-is.
            val label = listOf("$name ${stream.server}", stream.languages.joinToString()).filter { it.isNotBlank() }
            callback(newExtractorLink(name, label.joinToString(" · "), stream.url, ExtractorLinkType.M3U8) {
                quality = stream.height ?: Qualities.Unknown.value
            })
        }
        return true
    }

    /** The catalog entry of a TMDB id, or null when the site doesn't list it (a 404). Throws on any other error. */
    suspend fun resolve(type: String, id: Int) =
        app.get("$SITE/api/v1/catalog/resolve/$type/$id", timeout = TIMEOUT_S).let { res ->
            when {
                res.isSuccessful -> KatDramaParser.json(res.text)
                res.code == 404 -> null
                else -> throw ErrorLoadingException("KatDrama answered HTTP ${res.code}")
            }
        }
}
