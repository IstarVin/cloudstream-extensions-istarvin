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
 * bikiniflix.xyz's `bikini1` resolver, keyed by TMDB id: one JSON call returns an HLS master (360p to 1080p, extra
 * audio tracks) and captions. Everything on `media.bikiniflix.xyz` 403s without the site as Origin or Referer.
 * Shared by the BikiniFlix and OmniStream plugins; [label] names the link and log lines.
 */
object BikiniFlixSource {
    const val SITE = "https://bikiniflix.xyz"

    val headers = mapOf("Origin" to SITE, "Referer" to "$SITE/")

    suspend fun load(
        link: BikiniFlixLink,
        label: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        try {
            // A title the source doesn't have answers 502 with a plain-text body, which parses to null.
            val answer = BikiniFlixParser.answer(app.get(BikiniFlixParser.sourceUrl(link), headers = headers, timeout = 20L).text)
                ?: return false
            val playlist = BikiniFlixParser.playlistUrl(answer) ?: return false.also { Log.w(label, "Unplayable answer: ${answer.encoded}") }
            val master = app.get(playlist, headers = headers, timeout = 15L)
            if (!master.isSuccessful || !BikiniFlixParser.isPlaylist(master.text)) {
                Log.w(label, "Master: HTTP ${master.code}")
                return false
            }
            BikiniFlixParser.captions(answer).forEach { (name, url) ->
                subtitleCallback(newSubtitleFile(name, url) { headers = BikiniFlixSource.headers })
            }
            // The segments are named .png but are plain fMP4, so the master goes to the player as it is (M3u8Helper
            // drops such playlists).
            callback(newExtractorLink(label, label, playlist, ExtractorLinkType.M3U8) {
                referer = "$SITE/"
                quality = BikiniFlixParser.topHeight(master.text) ?: Qualities.Unknown.value
                headers = BikiniFlixSource.headers
            })
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(label, "BikiniFlix: ${e.message}")
            return false
        }
    }
}
