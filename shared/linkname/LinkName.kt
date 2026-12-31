package com.nropvox

import java.util.Locale

/**
 * The one way links are named in this repo, taken from StreamPlay: `Source Host [Server] [SUB|DUB or languages] TAGS [Size]`,
 * e.g. `4KHDHub HubCloud [FSLv2] [Hindi, English] WEB-DL X265 10BIT [2.3 GB]` or `AnimeX [Kiwi] [DUB]`.
 * The player appends the resolution of a link's `quality` itself, so names leave it out.
 */
object LinkName {
    private fun words(pattern: String, vararg options: RegexOption) =
        Regex("(?<![A-Za-z0-9])(?:$pattern)(?![A-Za-z0-9])", options.toSet())

    // In the order they are listed in a name: source, codec, audio, HDR, streaming service, edition.
    private val tagPatterns = listOf(
        words("""WEB[-_. ]?DL|WEB[-_. ]?RIP|UHD|BLU[-_. ]?RAY|BD[-_. ]?RIP|BR[-_. ]?RIP|REMUX|HD[-_. ]?RIP|DVD[-_. ]?RIP|HDTV|HD[-_. ]?T[CS]|H[DQ][-_. ]?CAM|CAM[-_. ]?RIP|DVD[-_. ]?SCR|PRE[-_. ]?DVD|TELESYNC|TELECINE|IMAX""", RegexOption.IGNORE_CASE),
        // Upper case only, like the services below: these are also words or file endings.
        words("""(?<!H[DQ][-_. ])(?:CAM|TS|TC)|(?<!DVD[-_. ])SCR"""),
        words("""[HX][-_. ]?26[45]|HEVC|AVC|AV1|VP9|XVID|(?:8|10|12)[-_. ]?BIT|60[-_. ]?FPS""", RegexOption.IGNORE_CASE),
        words("""(?:DDPA?|DD\+|E-?AC-?3|AC3|AAC|TRUEHD|DTS(?:[-_. ]HD)?|FLAC|OPUS)(?:[-_. ]?[1-7][. ][01])?|DD[-_. ]?[1-7][. ][01]|ATMOS|MP3""", RegexOption.IGNORE_CASE),
        words("""HDR10\+|HDR10|HDR|DV|DOVI|DOLBY[-_. ]?VISION|SDR|HLG""", RegexOption.IGNORE_CASE),
        // Upper case only: `Stan` is also a word of a title.
        words("""NF|AMZN|DSNP|HULU|CRAV|ATVP|HMAX|PCOK|STAN|HS|JC|ZEE5|SONYLIV"""),
        words("""DUAL|MULTI[-_. ]?SUBS?|MULTI|REPACK|PROPER|EXTENDED|UNCUT|REMASTERED""", RegexOption.IGNORE_CASE),
    )
    private val separator = Regex("[-_. ]")
    private val channelsOnly = Regex("""[1-7]\.[01]""")
    private val channels = Regex("""^([A-Z0-9+-]*[A-Z3+])[-_. ]?([1-7])[. ]([01])$""")

    // `English Subs` names a subtitle; `Korean ESubs` still has Korean audio.
    private val language = words(
        "(?:Hindi|English|Tamil|Telugu|Malayalam|Kannada|Bengali|Punjabi|Marathi|Gujarati|Urdu|Korean|Japanese|Chinese|" +
            "Mandarin|Cantonese|Thai|Spanish|French|German|Italian|Russian|Arabic|Portuguese|Turkish|Indonesian|" +
            "Vietnamese|Filipino|Tagalog)(?![-_. ]*Sub)",
        RegexOption.IGNORE_CASE
    )

    // Where a release's title ends: `Dual (2022)` and `The English Patient 1996` have tag words before it.
    private val titleEnd = words("""(?:19|20)\d{2}|S\d{1,2}(?:[-_. ]?E\d{1,4})?|Season[-_. ]?\d{1,2}""", RegexOption.IGNORE_CASE)
    private val bracketedSize = Regex("""\[([^\[\]]*\d\s*(?:MB|GB)[^\[\]]*)\]""", RegexOption.IGNORE_CASE)
    private val plainSize = words("""\d+(?:\.\d+)?\s?(?:MB|GB)""", RegexOption.IGNORE_CASE)
    private val resolution = words("""(\d{3,4})p?""", RegexOption.IGNORE_CASE)

    /**
     * [host] is the file host or player the link comes from, put behind the source as it is: `HubCloud [FSLv2]`, `VidHide`.
     * [labels] are what else tells the link apart (server, `SUB`, `Download`, …), each in its own brackets; blank ones, a
     * player's `Auto` and those [host] already has are left out. Languages, tags and, without [size], the size are read from the [release] texts (file
     * name, quality heading). Pass [height] only when the link's `quality` stays Unknown: it is shown as a tag then.
     */
    fun of(source: String, vararg labels: String?, host: String? = null, release: List<String?> = emptyList(), size: String? = null, height: Int? = null): String {
        val texts = release.filterNotNull()
        val shownSize = size?.trim()?.ifEmpty { null } ?: texts.firstNotNullOfOrNull(::size)
        val brackets = labels.mapNotNull { it?.trim()?.removeSurrounding("[", "]")?.trim() }
            .filter { it.isNotEmpty() && !it.equals("auto", ignoreCase = true) && host?.contains("[$it]", ignoreCase = true) != true } +
            listOf(languages(texts).joinToString()).filter { it.isNotEmpty() }
        return (listOfNotNull(source.trim(), host?.trim()?.ifEmpty { null }) + brackets.distinctBy { it.lowercase() }.map { "[$it]" } +
            listOfNotNull(height?.takeIf { it > 0 }?.let { if (it >= 2160) "4K" else "${it}p" }) +
            tags(texts) + listOfNotNull(shownSize?.let { "[$it]" })).joinToString(" ")
    }

    /**
     * The `source` of a link, which the app saves source priorities by: its name without what differs per file, so each
     * server of a site is one entry (`4KHDHub HubCloud [FSLv2]`). Pass only [labels] that are the same for every title.
     * A plugin whose links need its own `getVideoInterceptor` must keep its plain name instead: the app finds it by that.
     */
    fun source(source: String, vararg labels: String?, host: String? = null): String =
        of(source, *labels, host = host?.replace(R2_NOTE, ""))

    /** Where a HubCloud FSL server keeps the file; the same server has both kinds. */
    const val R2_NOTE = " (Cloudflare R2)"

    /** `WEB-DL`, `H265`, `DDP5.1`, … of [texts], each once. */
    fun tags(texts: List<String>): List<String> {
        val tails = texts.map { text -> tail(text).takeIf { tail -> tagPatterns.any { it.containsMatchIn(tail) } } ?: text }
        val found = tagPatterns.flatMap { pattern -> tails.flatMap { text -> pattern.findAll(text).map { normalize(it.value) } } }.distinct()
        // `DDP5.1` says it all when another track is just `DDP`.
        return found.filterNot { tag -> found.any { it.startsWith(tag) && channelsOnly.matches(it.removePrefix(tag)) } }
    }

    /** Audio languages named after the title of [texts], in order. */
    fun languages(texts: List<String>): List<String> = texts.flatMap { text ->
        language.findAll(tail(text)).map { match -> match.value.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() } }
    }.distinct()

    /** `… [1.7GB]` → `1.7GB`, `… 180MB` → `180MB`. */
    fun size(text: String): String? =
        bracketedSize.find(text)?.groupValues?.get(1)?.trim() ?: plainSize.find(text)?.value

    /** Height of a label that is nothing but a resolution (`1080p`, `720`, `4K`), else null. */
    fun height(label: String?): Int? = label?.trim()?.let {
        if (it.equals("4K", ignoreCase = true)) 2160 else resolution.matchEntire(it)?.groupValues?.get(1)?.toInt()
    }

    private fun tail(text: String): String = titleEnd.findAll(text).lastOrNull()?.let { text.substring(it.range.last + 1) } ?: text

    private fun normalize(tag: String): String {
        val upper = tag.uppercase(Locale.ROOT)
        channels.find(upper)?.let { match ->
            val (codec, front, sub) = match.destructured
            return "${normalize(codec)}$front.$sub"
        }
        return when (val compact = upper.replace(separator, "")) {
            "WEBDL" -> "WEB-DL"
            "DTSHD" -> "DTS-HD"
            "DOVI", "DOLBYVISION" -> "DV"
            "MULTISUB", "MULTISUBS" -> "MULTI SUBS"
            else -> compact
        }
    }
}
