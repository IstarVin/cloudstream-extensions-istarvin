package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.CancellationException

/**
 * moovie.fun's "Giratina" server, keyed by TMDB id: one JSON call to `lightspeed.moovie.fun` returns an HLS master
 * (up to 1080p) and subtitles. It and its playlist proxy answer 403 to a client that doesn't look like a browser.
 * The site's other servers sit behind its Anubis bot check and are not asked. Shared by the Moovie and OmniStream
 * plugins; [label] names the link and log lines.
 */
object MoovieSource {
    const val SITE = "https://moovie.fun"

    private const val SERVER = "Giratina"
    private const val BROWSER =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

    val headers = mapOf("Referer" to "$SITE/", "User-Agent" to BROWSER)

    suspend fun load(
        link: MoovieLink,
        label: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        try {
            // A title the resolver doesn't have answers `{"success":false}`.
            val answer = MoovieParser.answer(app.get(MoovieParser.resolveUrl(link), headers = headers, timeout = 20L).text)
                ?: return false
            val playlist = MoovieParser.playlistUrl(answer) ?: return false
            val master = app.get(playlist, headers = headers, timeout = 15L)
            if (!master.isSuccessful || !MoovieParser.isPlaylist(master.text)) {
                Log.w(label, "Master: HTTP ${master.code}")
                return false
            }
            MoovieParser.subtitles(answer).forEach { (name, url) ->
                subtitleCallback(newSubtitleFile(name, url) { headers = MoovieSource.headers })
            }
            // The segments are named .jpg but are plain fMP4, so the master goes to the player as it is (M3u8Helper
            // drops such playlists).
            callback(newExtractorLink(
                LinkName.source(label, SERVER), LinkName.of(label, SERVER), playlist, ExtractorLinkType.M3U8
            ) {
                referer = "$SITE/"
                quality = MoovieParser.topHeight(master.text) ?: Qualities.Unknown.value
                headers = MoovieSource.headers
            })
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(label, "Moovie: ${e.message}")
            return false
        }
    }
}
