package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.runAllAsync
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * TungTube (media.tung.download), keyed by TMDB id: `/api/streams` lists releases, `/api/play` turns one the server
 * already holds into a direct file URL. A title costs one list request and at most one play request per quality.
 */
internal object TungTubeSource {
    private val json = "application/json".toMediaType()
    private val headers = mapOf("Referer" to "${TungTubeParser.SITE}/")

    suspend fun load(link: OmniLink, name: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val response = app.get(TungTubeParser.streamsUrl(link.type, link.id, link.season, link.episode), headers = headers, timeout = 15L)
        if (!response.isSuccessful) {
            Log.w(name, "Releases: HTTP ${response.code}")
            return
        }
        val picks = TungTubeParser.picks(TungTubeParser.releases(response.text))
        runAllAsync(*picks.map { release -> suspend { play(release, link, name, subtitleCallback, callback) } }.toTypedArray())
    }

    private suspend fun play(
        release: TungTubeParser.Release, link: OmniLink, name: String,
        subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit
    ) {
        val response = app.post(
            "${TungTubeParser.SITE}/api/play", headers = headers,
            requestBody = TungTubeParser.playBody(release, link).toRequestBody(json), timeout = 25L
        )
        val ready = TungTubeParser.ready(response.text) ?: return Unit.also { Log.i(name, "Not ready: HTTP ${response.code} ${release.title}") }
        ready.subtitles.forEach { (label, url) -> subtitleCallback(newSubtitleFile(label, url) { headers = TungTubeSource.headers }) }
        callback(newExtractorLink(name, TungTubeParser.linkName(name, release, ready), ready.url, ExtractorLinkType.VIDEO) {
            referer = "${TungTubeParser.SITE}/"
            quality = TungTubeParser.heightOf(release, ready) ?: Qualities.Unknown.value
        })
    }
}
