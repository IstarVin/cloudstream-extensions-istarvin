package com.nropvox

import java.net.URLDecoder
import java.util.Locale

/** Pure helpers of the ArrowTV stream chain, kept apart from [ArrowTvSource] so they can be unit tested. */
object ArrowTvParser {
    const val SITE = "https://arrowtv.net"

    /**
     * Every backend 403s without this Referer (the site's own origin and a bare Origin are rejected too): ArrowTV
     * only embeds the player at player.cinezo.live, which is what calls them.
     */
    const val PLAYER_REFERER = "https://player.cinezo.live/"

    const val PUNKFLIX = "https://punkflix.net"
    const val YENIME = "https://proxy.yenime.net"
    const val FLIKHUB = "https://proxy1.flikhub.net"

    /** Flikhub resolvers that returned playable HLS (the player lists more, but they answered nothing). */
    val FLIKHUB_SOURCES = listOf("sadie", "berlin")

    enum class Media { HLS, DASH, FILE }

    fun punkflixUrl(link: ArrowTvLink): String =
        if (link.type == "tv" && link.season != null && link.episode != null) "$PUNKFLIX/tv/${link.id}/${link.season}/${link.episode}.json"
        else "$PUNKFLIX/movie/${link.id}.json"

    fun yenimeUrl(link: ArrowTvLink, source: String): String = "$YENIME/${proxyPath(link)}&mode=json&sources=$source&hevc=1"

    fun flikhubUrl(link: ArrowTvLink, source: String): String = "$FLIKHUB/${proxyPath(link)}&mode=json&sources=$source&hevc=1"

    private fun proxyPath(link: ArrowTvLink): String =
        if (link.type == "tv" && link.season != null && link.episode != null) "tv?id=${link.id}&season=${link.season}&episode=${link.episode}"
        else "movie?id=${link.id}"

    /**
     * Height by the frame's *width*: a 2.39:1 film in 4K is `3840x1600`, which its height would call 1440p
     * (and a letterboxed 1080p film `1920x800` would fall to 720p).
     */
    fun qualityFromResolution(resolution: String?): Int? {
        val width = resolution?.substringBefore('x')?.trim()?.toIntOrNull() ?: return null
        return when {
            width >= 3000 -> 2160
            width >= 1800 -> 1080
            width >= 1200 -> 720
            width >= 800 -> 480
            else -> 360
        }
    }

    /** `1080P` / `720p` to the number; `Auto` and anything else to null. */
    fun qualityFromLabel(label: String?): Int? = label?.let { Regex("""(\d{3,4})\s*[pP]""").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /** Zendaya's manifest URL wraps the CDN's path (`.../dash/<id>_0_0_480_h265_876/index_web.mpd`); 480 is the height. */
    fun dashQuality(url: String): Int? {
        val inner = Regex("""[?&]url=([^&]+)""").find(url)?.groupValues?.get(1)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() } ?: url
        return Regex("""_(\d{3,4})_h26[45]""").find(inner)?.groupValues?.get(1)?.toIntOrNull()
    }

    fun mediaOf(url: String, type: String? = null): Media {
        val path = url.substringBefore('?').lowercase()
        return when {
            type.equals("dash", true) || path.endsWith(".mpd") -> Media.DASH
            type.equals("hls", true) || path.endsWith(".m3u8") -> Media.HLS
            // Flikhub proxy URLs (`/api?url=<playlist>`) carry no extension.
            "/api?url=" in url -> Media.HLS
            else -> Media.FILE
        }
    }

    /** The height in the playlist's own path (`.../720/index_287.m3u8`); Sadie lists that one file as 1080P and 480P too. */
    fun flikhubQuality(variant: ArrowTvProxyQuality): Int? {
        val inner = variant.url?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }.orEmpty()
        return Regex("""/(\d{3,4})/index[^/]*\.m3u8""").find(inner)?.groupValues?.get(1)?.toIntOrNull() ?: qualityFromLabel(variant.quality)
    }

    /** Flikhub repeats each quality once per upstream mirror; one link per label and file is enough. */
    fun distinctQualities(qualities: List<ArrowTvProxyQuality>?): List<ArrowTvProxyQuality> =
        qualities.orEmpty().filter { !it.url.isNullOrBlank() }.distinctBy { it.quality?.lowercase() }.distinctBy { it.url }

    private val iso3 by lazy {
        Locale.getISOLanguages().associateBy({ Locale(it).isO3Language }, { Locale(it).getDisplayLanguage(Locale.ENGLISH) })
    }

    /** `eng` to `English`; unknown codes are shown as they are. */
    fun languageName(code: String?): String = code?.takeIf { it.isNotBlank() }?.let { iso3[it.lowercase()] ?: it } ?: "Unknown"

    fun punkflixSubtitleName(subtitle: ArrowTvPunkflixSubtitle): String {
        val language = languageName(subtitle.language)
        return subtitle.title?.takeIf { it.isNotBlank() }?.let { "$language ($it)" } ?: language
    }

    /**
     * The vdrk.site list has a dozen variants per language (`English Hi3`, `Czech2`...). They are cut to the first of
     * each language, the numbered variants being alternative cuts of the same track.
     */
    fun distinctSubtitles(subtitles: List<ArrowTvProxySubtitle>?): List<ArrowTvProxySubtitle> =
        // A track carried inline as a data: URI (an ad stub, "Thanks for using ...") is something the player can't open.
        subtitles.orEmpty().filter { it.file?.startsWith("http") == true && !it.label.isNullOrBlank() }
            .distinctBy { it.label!!.trim().trimEnd { c -> c.isDigit() }.lowercase() }

    fun subtitleName(subtitle: ArrowTvProxySubtitle): String = subtitle.label!!.trim().trimEnd { it.isDigit() }.trim()
}
