package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.SubtitleHelper
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * MoverNerds and FrameX, keyed by TMDB id: see [StreamApiParser]. Both throw when the API itself fails, so
 * [OmniHealth] can tell a broken source from a title it doesn't have.
 */
internal object StreamApiSource {
    private const val TIMEOUT = 20L

    suspend fun moverNerds(link: OmniLink, name: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val headers = mapOf("Accept" to "application/json", "Referer" to StreamApiParser.MOVERNERDS_SITE)
        val json = get(StreamApiParser.moverNerdsUrl(link.type, link.id, link.season, link.episode), headers) ?: return
        emit(StreamApiParser.moverNerds(json), name, StreamApiParser.MOVERNERDS_SITE, ConcurrentHashMap.newKeySet(), subtitleCallback, callback) { LinkName.of(name, it) }
    }

    suspend fun frameX(link: OmniLink, name: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val headers = mapOf(
            "Accept" to "application/json", "Referer" to "${StreamApiParser.FRAMEX_SITE}/", "Origin" to StreamApiParser.FRAMEX_SITE,
        )
        val slots = Semaphore(4)
        val seen: MutableSet<String> = ConcurrentHashMap.newKeySet()
        val failures = StreamApiParser.FRAMEX_BACKENDS.amap { backend ->
            try {
                val json = slots.withPermit { get(StreamApiParser.frameXUrl(backend, link.type, link.id, link.season, link.episode), headers) }
                if (json != null) emit(StreamApiParser.frameX(json), name, "${StreamApiParser.FRAMEX_SITE}/", seen, subtitleCallback, callback) {
                    LinkName.of(name, host = "• $it")
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(name, "$backend: ${e.javaClass.simpleName} ${e.message}")
                e
            }
        }
        // One backend down is normal; all of them means the API is.
        if (failures.all { it != null }) throw IOException("every backend failed")
    }

    /** Null when the API says it doesn't have the title. */
    private suspend fun get(url: String, headers: Map<String, String>): String? {
        val response = app.get(url, headers = headers, timeout = TIMEOUT)
        if (response.code == 404) return null
        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
        return response.text
    }

    private suspend fun emit(
        answer: StreamApiParser.Answer, name: String, site: String, seen: MutableSet<String>,
        subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit, linkName: (label: String) -> String,
    ) {
        answer.streams.filter { seen.add(StreamApiParser.fileKey(it)) }.forEach { stream ->
            callback(newExtractorLink(linkName(StreamApiParser.server(stream.label)), linkName(stream.label), stream.url, if (stream.hls) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO) {
                referer = stream.headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: site
                quality = stream.height ?: Qualities.Unknown.value
                headers = stream.headers.filterKeys { !it.equals("Referer", true) }
            })
        }
        answer.subtitles.forEach { subtitle ->
            subtitleCallback(newSubtitleFile(language(subtitle.label), subtitle.url) { headers = mapOf("Referer" to site) })
        }
    }

    /** `ar` → Arabic; names pass as they are. */
    @Suppress("DEPRECATION")
    private fun language(label: String): String =
        if (label.length != 2) label
        else runCatching { SubtitleHelper.fromTwoLettersToLanguage(label.lowercase()) }.getOrNull() ?: label
}
