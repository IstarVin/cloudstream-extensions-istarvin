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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * arrowtv.net only embeds player.cinezo.live, whose backends are keyed by TMDB id and need that player's Referer
 * ([ArrowTvParser.PLAYER_REFERER]): punkflix (a library of 4K/1080p HLS with subtitles), proxy.yenime.net's Zendaya
 * (HEVC DASH) and proxy1.flikhub.net's Sadie and Berlin (HLS). Shared by the ArrowTV and OmniStream plugins; [load]'s
 * name labels the links and log lines. The player's other two backends (Anne, Scarlet) answer nothing and are left out.
 */
object ArrowTvSource {
    // The backends (yenime, flikhub) refuse the okhttp default User-Agent and some desktop Chrome ones, which the app's
    // USER_AGENT can be, so an Android Chrome one goes with every request.
    private const val ANDROID_CHROME =
        "Mozilla/5.0 (Linux; Android 13; Pixel 5 Build/TQ3A.230901.001) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private val playerHeaders get() = mapOf("Referer" to ArrowTvParser.PLAYER_REFERER, "User-Agent" to ANDROID_CHROME)

    suspend fun load(
        link: ArrowTvLink,
        name: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val found = AtomicBoolean(false)
        val emit: (ExtractorLink) -> Unit = { found.set(true); callback(it) }
        val tasks = buildList<suspend () -> Unit> {
            add { punkflix(link, name, subtitleCallback, emit) }
            add { zendaya(link, name, emit) }
            ArrowTvParser.FLIKHUB_SOURCES.forEach { source -> add { flikhub(link, source, name, subtitleCallback, emit) } }
        }
        runAllAsync(*tasks.toTypedArray())
        return found.get()
    }

    private suspend fun punkflix(link: ArrowTvLink, name: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val label = "$name Punkflix"
        val response = guarded(label, 10_000) { app.get(ArrowTvParser.punkflixUrl(link), headers = playerHeaders, timeout = 10L) }
            ?.takeIf { it.isSuccessful }?.parsedSafe<ArrowTvPunkflix>() ?: return
        val quality = ArrowTvParser.qualityFromResolution(response.quality?.resolution)
        val stream = response.stream

        response.subtitles.orEmpty().forEach { subtitle ->
            val url = subtitle.url ?: return@forEach
            // The VTT files 403 without the player's Referer too.
            subtitleCallback(newSubtitleFile(ArrowTvParser.punkflixSubtitleName(subtitle), url) { this.headers = playerHeaders })
        }

        // Like the player: the HLS master first; the MKV remux (DTS audio, often not decodable on a phone) is a last resort.
        val hls = stream?.hls ?: stream?.original
        val (url, type) = when {
            hls != null -> hls to ExtractorLinkType.M3U8
            stream?.remux != null && response.remuxPlayable == true -> stream.remux to ExtractorLinkType.VIDEO
            else -> return
        }
        val title = listOfNotNull(label, quality?.let { qualityName(it) }).joinToString(" ")
        callback(newExtractorLink(label, title, url, type) {
            referer = ArrowTvParser.PLAYER_REFERER
            this.quality = quality ?: Qualities.Unknown.value
            this.headers = playerHeaders
        })
    }

    private suspend fun zendaya(link: ArrowTvLink, name: String, callback: (ExtractorLink) -> Unit) {
        val label = "$name Zendaya"
        val source = guarded(label, 20_000) { app.get(ArrowTvParser.yenimeUrl(link, "zendaya"), headers = playerHeaders, timeout = 20L) }
            ?.takeIf { it.isSuccessful }?.parsedSafe<ArrowTvProxyResponse>()?.source ?: return
        val url = source.url?.takeIf { it.isNotBlank() } ?: return
        val quality = ArrowTvParser.dashQuality(url)
        val type = when (ArrowTvParser.mediaOf(url, source.type)) {
            ArrowTvParser.Media.DASH -> ExtractorLinkType.DASH
            ArrowTvParser.Media.HLS -> ExtractorLinkType.M3U8
            ArrowTvParser.Media.FILE -> ExtractorLinkType.VIDEO
        }
        val title = listOfNotNull(label, quality?.let { qualityName(it) }, "HEVC").joinToString(" ")
        callback(newExtractorLink(label, title, url, type) {
            referer = ArrowTvParser.PLAYER_REFERER
            this.quality = quality ?: Qualities.Unknown.value
            this.headers = playerHeaders
        })
    }

    private suspend fun flikhub(
        link: ArrowTvLink, source: String, name: String,
        subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit
    ) {
        val label = "$name ${source.replaceFirstChar { it.uppercase() }}"
        val response = guarded(label, 15_000) { app.get(ArrowTvParser.flikhubUrl(link, source), headers = playerHeaders, timeout = 15L) }
            ?.takeIf { it.isSuccessful }?.parsedSafe<ArrowTvProxyResponse>() ?: return
        val stream = response.source ?: return

        // The vdrk.site tracks are public; there are dozens, so only one per language goes on.
        ArrowTvParser.distinctSubtitles(response.subtitles).forEach { subtitle ->
            subtitleCallback(newSubtitleFile(ArrowTvParser.subtitleName(subtitle), subtitle.file!!))
        }

        val variants = ArrowTvParser.distinctQualities(stream.qualities)
            .ifEmpty { listOfNotNull(stream.url?.let { ArrowTvProxyQuality(null, it, stream.type) }) }
        for (variant in variants) {
            val url = variant.url ?: continue
            val quality = ArrowTvParser.qualityFromLabel(variant.quality)
            val title = listOfNotNull(label, quality?.let { qualityName(it) }).joinToString(" ")
            // Sadie's segments are MPEG-TS under .jpg names; M3u8Helper would drop them, so the playlist goes out as it is.
            callback(newExtractorLink(label, title, url, ExtractorLinkType.M3U8) {
                referer = ArrowTvParser.PLAYER_REFERER
                this.quality = quality ?: Qualities.Unknown.value
                this.headers = playerHeaders
            })
        }
    }

    private fun qualityName(quality: Int) = if (quality >= 2160) "4K" else "${quality}p"

    /** A hard cap per backend (NiceHttp's timeout doesn't cover a slow connect), and one backend's failure never stops the rest. */
    private suspend fun <T> guarded(label: String, limitMs: Long, block: suspend () -> T): T? = try {
        withTimeoutOrNull(limitMs) { block() }.also { if (it == null) Log.w(label, "no answer in ${limitMs / 1000} s") }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(label, e.message ?: e.javaClass.simpleName)
        null
    }
}
