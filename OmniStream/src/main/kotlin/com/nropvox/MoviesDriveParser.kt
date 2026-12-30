package com.nropvox

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure parsing for MoviesDrive: a post lists one archive page per quality under a heading that describes the release,
 * and an archive page holds the HubCloud drives, for a show one per episode heading.
 */
internal object MoviesDriveParser {
    /** An archive page and the release heading it was listed under. [season] is null when the post names none. */
    data class Archive(val heading: String, val url: String, val season: Int?)

    /** A drive on an archive page; [heading] is its `Ep01– 1080p [880MB]` line, for a show. */
    data class Drive(val url: String, val episode: Int?, val heading: String?)

    private val archiveUrl = Regex("""^https?://[^/]+/archive/\d+""")
    private val season = Regex("""\bSeason\s*0*(\d{1,2})""", RegexOption.IGNORE_CASE)
    private val seasonShort = Regex("""\bS0*(\d{1,2})(?=E\d|\b)""")
    private val episode = Regex("""\bEp(?:isode)?s?\s*[-.:]?\s*0*(\d{1,4})""", RegexOption.IGNORE_CASE)
    private val episodeRange = Regex("""\bEp(?:isode)?s?\s*[-.:]?\s*\d+\s*(?:-|–|to|&)\s*(?:Ep\s*)?\d+(?!\d*p)""", RegexOption.IGNORE_CASE)
    private val size = Regex("""\d+(?:\.\d+)?\s*[MG]B""", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("""\s+""")

    private fun Element.cleanText() = text().replace('\u00a0', ' ').replace(whitespace, " ").trim()

    private fun seasonOf(text: String): Int? = (season.find(text) ?: seasonShort.find(text))?.groupValues?.get(1)?.toInt()

    /** Whole-season zips are left out. */
    fun archives(doc: Document): List<Archive> {
        var heading = ""
        var current: Int? = null
        val out = mutableListOf<Archive>()
        for (element in doc.select("h3, h4, h5, h6")) {
            val text = element.cleanText()
            val links = element.select("a[href]").filter { archiveUrl.containsMatchIn(it.attr("href")) }
            if (links.isEmpty()) {
                if (element.selectFirst("a[href]") != null || text.isEmpty()) continue
                heading = text
                seasonOf(text)?.let { current = it }
                continue
            }
            links.filterNot { it.text().contains("zip", true) }.forEach { link ->
                out += Archive("$heading ${link.cleanText()}".trim(), link.attr("href"), current)
            }
        }
        return out.distinctBy { it.url }
    }

    fun drives(doc: Document): List<Drive> {
        var heading: String? = null
        var number: Int? = null
        val out = mutableListOf<Drive>()
        for (element in doc.select("h3, h4, h5, h6, a[href]")) {
            if (element.tagName() == "a") {
                val url = element.attr("href")
                if (NexdriveParser.host(url) != NexdriveParser.Host.OTHER) out += Drive(url, number, heading)
                continue
            }
            val text = element.cleanText()
            episode.find(text)?.let {
                heading = text
                // A file with several episodes is not the one asked for.
                number = if (episodeRange.containsMatchIn(text)) -1 else it.groupValues[1].toInt()
            }
        }
        return out.distinctBy { it.url }
    }

    fun quality(heading: String): Int = VegamoviesParser.quality(heading)

    /** The last size named is the file's own: an episode's line comes after its season's `[200MB/E]`. */
    fun size(heading: String): String? = size.findAll(heading).lastOrNull()?.value
}
