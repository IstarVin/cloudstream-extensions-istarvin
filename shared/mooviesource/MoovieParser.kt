package com.nropvox

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import java.net.URLDecoder
import java.util.Locale

/** Pure parsing for moovie.fun: the resolver URL, its answer, subtitle languages and the master playlist. */
object MoovieParser {
    private val mapper = jacksonObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    const val RESOLVER = "https://lightspeed.moovie.fun"

    private val resolution = Regex("""RESOLUTION=(\d+)x(\d+)""")
    private val titleRef = Regex("""/(movie|tv)/(\d+)""")

    /** The upstream file name: `…/subtitles/sub_ger_6.vtt` → `ger`. */
    private val subtitleFile = Regex("""/sub_([a-z]{3})_\d+\.vtt""")

    /** ISO 639-2/B codes, which Java's `Locale` only knows by their /T spelling. */
    private val bibliographic = mapOf(
        "alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my", "chi" to "zh", "cze" to "cs", "dut" to "nl",
        "fre" to "fr", "geo" to "ka", "ger" to "de", "gre" to "el", "ice" to "is", "mac" to "mk", "mao" to "mi",
        "may" to "ms", "per" to "fa", "rum" to "ro", "slo" to "sk", "tib" to "bo", "wel" to "cy",
    )

    /** `(type, tmdbId)` from a title URL such as `https://moovie.fun/tv/1396`. */
    fun titleRef(url: String): Pair<String, Int>? =
        titleRef.find(url)?.destructured?.let { (type, id) -> id.toIntOrNull()?.let { type to it } }

    fun titleUrl(mainUrl: String, type: String, id: Int) = "$mainUrl/$type/$id"

    /** The resolver's URL; a show is asked for by TMDB season and episode. */
    fun resolveUrl(link: MoovieLink): String {
        val episode = if (link.type == "tv") "&season=${link.season ?: 1}&episode=${link.episode ?: 1}" else ""
        return "$RESOLVER/resolve?id=${link.id}&type=${link.type}$episode"
    }

    /** Null for anything that is not JSON. */
    fun answer(body: String): MoovieAnswer? =
        if (body.trimStart().startsWith("{")) runCatching { mapper.readValue<MoovieAnswer>(body) }.getOrNull() else null

    /** The playlist of a successful answer. */
    fun playlistUrl(answer: MoovieAnswer): String? =
        answer.streamUrl?.takeIf { answer.success == true && it.startsWith("https://") }

    /** Subtitles of an answer, as `(language name, url)`. */
    fun subtitles(answer: MoovieAnswer): List<Pair<String, String>> =
        answer.subtitles.orEmpty().mapNotNull { subtitle ->
            val url = subtitle.url?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            language(subtitle.label, url) to url
        }

    /** The label's language, or for `und` the one the upstream file is named by. */
    private fun language(label: String?, url: String): String {
        val code = label?.takeIf { it.length == 2 && it.all(Char::isLetter) } ?: fileCode(url)
        val name = code?.let { Locale(it.lowercase(Locale.ROOT)).getDisplayLanguage(Locale.ENGLISH) }
        return name?.takeIf { it.isNotBlank() && !it.equals(code, true) }
            ?: label?.takeIf { it.isNotBlank() && it != "und" }
            ?: "Unknown"
    }

    /** Two-letter code of the `sub_xxx_N.vtt` in a proxy URL's `url` parameter. */
    private fun fileCode(url: String): String? {
        val decoded = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
        val three = subtitleFile.find(decoded)?.groupValues?.get(1) ?: return null
        return bibliographic[three]
            ?: Locale.getISOLanguages().firstOrNull { runCatching { Locale(it).isO3Language }.getOrNull() == three }
    }

    fun isPlaylist(body: String) = body.trimStart().startsWith("#EXTM3U")

    /** Height of the tallest variant of a master playlist. */
    fun topHeight(master: String): Int? =
        resolution.findAll(master).mapNotNull { it.groupValues[2].toIntOrNull() }.maxOrNull()

    /** Japanese animation (genre 16 from JP), the way the other TMDB-catalog plugins tell anime apart. */
    fun isAnime(genreIds: List<Int>?, originCountry: List<String>?): Boolean =
        genreIds.orEmpty().contains(16) && originCountry.orEmpty().contains("JP")
}
