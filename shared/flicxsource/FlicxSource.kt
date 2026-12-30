package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.CancellationException

/**
 * fli.cx's stream API, keyed by IMDb id (movies, shows) or AniList id (anime): one JSON call lists HLS masters proxied
 * by s.fli.cx, up to 4K and without DRM. Shared by the Flicx and OmniStream plugins; [load]'s `label` names the links.
 */
object FlicxSource {
    // Every host answers 403 to a non-browser User-Agent and to another site's Referer, segments included. The app's
    // USER_AGENT (Chrome on Windows) is blocked as well, Chrome on Android is not.
    private const val ANDROID_CHROME =
        "Mozilla/5.0 (Linux; Android 13; Pixel 5 Build/TQ3A.230901.001) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/116.0.0.0 Mobile Safari/537.36"

    val headers = mapOf("User-Agent" to ANDROID_CHROME, "Referer" to "${FlicxParser.SITE}/")

    /**
     * True when a link was emitted. The site's own subtitle files are left out: it proxies OpenSubtitles' Stremio
     * addon and most of its copies are 404s, while the addon itself (which both plugins ask) has them.
     */
    suspend fun load(link: FlicxLink, label: String, callback: (ExtractorLink) -> Unit): Boolean =
        FlicxParser.sourceUrls(link).amap { servers(it, label, callback) }.any { it }

    private suspend fun servers(url: String, label: String, callback: (ExtractorLink) -> Unit): Boolean {
        val tiers = guarded(label, "servers") {
            val response = app.get(url, headers = headers, timeout = 15L)
            if (!response.isSuccessful) Log.w(label, "Servers: HTTP ${response.code}")
            FlicxParser.serverTiers(response.text)
        } ?: return false
        return tiers.any { tier ->
            tier.withIndex().toList().amap { (index, server) -> emit(server, index, label, callback) }.any { it }
        }
    }

    private suspend fun emit(server: FlicxServer, index: Int, label: String, callback: (ExtractorLink) -> Unit): Boolean =
        guarded(label, server.name ?: "server") {
            val url = FlicxParser.absolute(server.src!!)
            val master = app.get(url, headers = headers, timeout = if (server.steady == true) 40L else 15L)
            if (!master.isSuccessful || !FlicxParser.isPlaylist(master.text)) return@guarded false
            val name = LinkName.of(label, FlicxParser.serverLabel(server, index))
            callback(newExtractorLink(label, name, url, ExtractorLinkType.M3U8) {
                referer = "${FlicxParser.SITE}/"
                quality = FlicxParser.topQuality(master.text) ?: Qualities.Unknown.value
                headers = FlicxSource.headers
            })
            true
        } ?: false

    /** One failed request must not take the other servers down with it. */
    private suspend fun <T> guarded(label: String, what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(label, "Flicx $what: ${e.javaClass.simpleName} ${e.message}")
        null
    }
}
