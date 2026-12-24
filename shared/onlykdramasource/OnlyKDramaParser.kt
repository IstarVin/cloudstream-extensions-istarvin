package com.nropvox

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

/**
 * Pure parsing for the OnlyKDrama (WordPress + DooPlay) pages and the file-host pages its posts link to. Nothing here
 * touches the network or the Cloudstream library, so every selector is covered by a JVM test against a saved page.
 */
object OnlyKDramaParser {
    /** Cloudflare can return challenges with a nonstandard status or omit its Server header. */
    fun challenged(code: Int, server: String?, mitigated: String?, html: String): Boolean =
        mitigated.equals("challenge", ignoreCase = true) ||
            (code in listOf(403, 503) && server.orEmpty().startsWith("cloudflare", ignoreCase = true)) ||
            (html.contains("/cdn-cgi/challenge-platform/", ignoreCase = true) &&
                (html.contains("<title>Just a moment", ignoreCase = true) || html.contains("cf-chl-", ignoreCase = true)))

    fun cookies(header: String): Map<String, String> = header.split(';').mapNotNull { part ->
        val name = part.substringBefore('=').trim()
        val value = part.substringAfter('=', "").trim()
        if (name.isBlank() || value.isBlank()) null else name to value
    }.toMap()

    /** [url] on [host], or as it is when [host] is null. */
    fun onHost(url: String, host: String?): String =
        if (host == null) url else url.replaceFirst("://" + URI(url).host, "://$host")

    /** The host a site moved to: the one [landed] is on, when it is [asked]'s page on another domain. */
    fun movedHost(asked: String, landed: String): String? {
        val host = URI(landed).host ?: return null
        return host.takeIf { it != URI(asked).host && URI(landed).path == URI(asked).path }
    }

    /** A rejected cookie still in WebView storage must never end a fresh verification early. */
    fun freshClearance(header: String, rejected: String?): Boolean =
        cookies(header)["cf_clearance"]?.let { it != rejected } == true

    /** REST has the same download markup, but needs a title header for the standalone provider's load(). */
    fun restDocument(post: OkRestPost, url: String): Document? {
        val body = post.content?.rendered?.takeIf { it.isNotBlank() } ?: return null
        return Jsoup.parse("<div class=\"wp-content\" itemprop=\"description\">$body</div>", url).apply {
            post.title?.rendered?.let { title ->
                val data = body().prependElement("div").addClass("sheader").appendElement("div").addClass("data")
                data.appendElement("h1").text(Jsoup.parse(title).text())
            }
        }
    }

    /** File host of a post link. Hosts rotate subdomains and TLDs (`new11.xcloud.asia`, `hubcloud.one`), so labels are matched. */
    enum class Host { HUBCLOUD, XCLOUD, GDFLIX, DIRECT, PIXELDRAIN, OTHER }

    private val seasonEpisode = Regex("""S(\d{1,2})[ .]?E(\d{1,4})(?![0-9])""", RegexOption.IGNORE_CASE)
    private val episodeOnly = Regex("""(?<![A-Za-z0-9])(?:Episode|EP|E)[ .]?(\d{1,4})(?![0-9])""", RegexOption.IGNORE_CASE)
    private val seasonOnly = Regex("""(?<![A-Za-z0-9])S\d{1,2}(?![0-9])""", RegexOption.IGNORE_CASE)
    private val episodeHeading = Regex("""^Episode\s*(\d{1,4})$""", RegexOption.IGNORE_CASE)
    private val size = Regex("""[\[(]\s*(\d+(?:\.\d+)?\s*[KMGT]i?B)\s*[\])]""", RegexOption.IGNORE_CASE)
    private val height = Regex("""(?<![0-9])(2160|1440|1080|720|576|540|480|360)p""", RegexOption.IGNORE_CASE)
    private val titleYear = Regex("""\((\d{4})\)""")
    private val yearTail = Regex("""\s*\((?:19|20)\d{2}\).*$""")
    private val kindTail = Regex("""\s+(?:(?:Hindi|English|Tamil|Telugu)\s+)?(?:Dubbed\s+)?(?:(?:Korean|Chinese|Japanese|Thai|Taiwanese)\s+)?(?:Drama|Movie)$""", RegexOption.IGNORE_CASE)
    // An ongoing show's post is renamed with each new episode: `Where the Mask Ends EP 25`, `… Episode 3-6`.
    private val episodeTail = Regex("""\s+(?:Episodes?|EP)\s*\d{1,4}(?:\s*[-–]\s*\d{1,4})?$""", RegexOption.IGNORE_CASE)
    private val year = Regex("""\b(19|20)\d{2}\b""")
    private val pageOf = Regex("""Page\s+(\d+)\s+of\s+(\d+)""", RegexOption.IGNORE_CASE)
    private val tmdbSize = Regex("""/t/p/(?:w\d+|original)/""")
    private val youtubeEmbed = Regex("""youtube\.com/embed/([A-Za-z0-9_-]+)""")
    private val siteTag = Regex("""-?\s*\[?OnlyKDrama\.top\]?""", RegexOption.IGNORE_CASE)
    private val dotsBetweenWords = Regex("""(?<=[A-Za-z0-9])\.(?=[A-Za-z])|(?<=\d[pi])\.(?=\d)""")
    private val whitespace = Regex("""\s+""")
    // Genre links that describe the upload, not the show.
    private val fileTags = setOf("zip file", "av1 file", "10bit file", "10-bit file", "2160p", "1080p", "720p", "480p", "index links",
        "stream online", "full hd drama", "bluray remux", "hardcoded subtitle", "old drama gdrive link", "upcoming", "ongoing", "completed")

    // The site's file names carry a double-encoded no-break space (`~Â r00t`).
    private val mojibake = Regex("\u00C2(?= )")

    private fun Element.cleanText() = text().replace('\u00A0', ' ').replace(mojibake, "").replace(whitespace, " ").trim()

    private fun absolute(href: String, base: String): String = when {
        href.startsWith("http") -> href
        href.startsWith("//") -> "https:$href"
        href.startsWith("/") -> base.substringBefore("://") + "://" + base.substringAfter("://").substringBefore('/') + href
        else -> "${base.trimEnd('/')}/$href"
    }

    fun host(url: String): Host {
        val host = url.substringAfter("://").substringBefore('/').lowercase()
        val path = url.substringAfter("://").substringAfter('/', "")
        return when {
            host.startsWith("hubcloud.") -> Host.HUBCLOUD
            host.startsWith("xcloud.") || ".xcloud." in host -> Host.XCLOUD
            // `/pack/` links are whole seasons.
            host.startsWith("gdflix.") || ".gdflix." in host -> if (path.startsWith("file/")) Host.GDFLIX else Host.OTHER
            host.endsWith(".workers.dev") && path.startsWith("download.aspx") -> Host.DIRECT
            host.startsWith("pixeldrain.") -> Host.PIXELDRAIN
            else -> Host.OTHER
        }
    }

    /** The show's name in a card or post title: `100 Days My Prince (2018) Hindi Korean Drama` → `100 Days My Prince`. */
    fun cleanTitle(title: String): String =
        title.replace(yearTail, "").replace(kindTail, "").replace(episodeTail, "").trim()

    fun isMovie(url: String): Boolean = "/movies/" in url.substringAfter("://")

    /** TMDB poster at another width: cards ship `w92`/`w185`, too small for the app. */
    fun resize(poster: String?, width: String): String? = poster?.replace(tmdbSize, "/t/p/$width/")

    /** The lazy-load plugin swaps most `<img src>` for an inline SVG placeholder and moves the real URL to `data-lazy-src`. */
    private fun Element?.imageUrl(): String? = this?.let { img ->
        listOf("data-lazy-src", "data-src", "src").map { img.attr(it).trim() }.firstOrNull { it.isNotBlank() && !it.startsWith("data:") }
    }

    /** `article.item` of archive pages and home modules; the sidebar's `article.w_item_b` is skipped. */
    fun cards(doc: Document, base: String): List<OkCard> {
        val archive = doc.select("article.item").mapNotNull { article ->
            val link = article.selectFirst(".data h3 a[href]") ?: article.selectFirst(".poster a[href]") ?: return@mapNotNull null
            val title = article.selectFirst(".data h3")?.cleanText()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val url = absolute(link.attr("href"), base)
            OkCard(
                url = url,
                title = title,
                poster = resize(article.selectFirst(".poster img").imageUrl(), "w342"),
                year = titleYear.find(title)?.groupValues?.get(1)?.toIntOrNull()
                    ?: article.selectFirst(".data span")?.cleanText()?.let { year.find(it)?.value?.toIntOrNull() },
                movie = article.hasClass("movies") || isMovie(url),
            )
        }
        val search = doc.select("div.result-item").mapNotNull { item ->
            val link = item.selectFirst(".title a[href]") ?: return@mapNotNull null
            val title = link.cleanText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val url = absolute(link.attr("href"), base)
            OkCard(
                url = url,
                title = title,
                poster = resize(item.selectFirst(".thumbnail img").imageUrl(), "w342"),
                year = item.selectFirst(".meta .year")?.cleanText()?.toIntOrNull() ?: titleYear.find(title)?.groupValues?.get(1)?.toIntOrNull(),
                movie = item.selectFirst(".thumbnail span.movies") != null || isMovie(url),
            )
        }
        // Search results since 2026-12: `article.doo-rcard`, with the poster's real URL in `src`.
        val advanced = doc.select("article.doo-rcard").mapNotNull { article ->
            val link = article.selectFirst(".doo-rtitle a[href]") ?: article.selectFirst("a.doo-rposter[href]") ?: return@mapNotNull null
            val title = (article.selectFirst(".doo-rtitle")?.cleanText() ?: link.attr("aria-label")).takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val url = absolute(link.attr("href"), base)
            OkCard(
                url = url,
                title = title,
                poster = resize(article.selectFirst(".doo-rposter img").imageUrl(), "w342"),
                year = article.selectFirst(".doo-rb--yr")?.cleanText()?.toIntOrNull() ?: titleYear.find(title)?.groupValues?.get(1)?.toIntOrNull(),
                movie = article.hasClass("movies") || isMovie(url),
            )
        }
        return (archive + search + advanced).distinctBy { it.url }
    }

    /** `div.pagination` opens with `Page 2 of 57`; pages past the last answer 404. */
    fun hasNext(doc: Document): Boolean {
        if (doc.selectFirst("div.pagination a.next") != null) return true
        val match = doc.selectFirst("div.pagination span")?.cleanText()?.let { pageOf.find(it) } ?: return false
        return match.groupValues[1].toInt() < match.groupValues[2].toInt()
    }

    /** The current template has the title in `.cb-hero-right`; the older `.sheader` one is what the REST fallback rebuilds. */
    fun title(doc: Document): String? =
        (doc.selectFirst(".sheader .data h1") ?: doc.selectFirst(".cb-hero-right h1"))?.cleanText()?.takeIf { it.isNotBlank() }

    fun poster(doc: Document): String? =
        resize((doc.selectFirst(".sheader .poster img") ?: doc.selectFirst("img[itemprop=image]")).imageUrl(), "w500")

    fun year(doc: Document): Int? = title(doc)?.let { titleYear.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        ?: doc.selectFirst(".sheader .extra span.date")?.cleanText()?.let { year.find(it)?.value?.toIntOrNull() }

    /** Synopsis paragraphs open the post body; the first block after them is the download section. */
    fun plot(doc: Document): String? {
        val body = doc.selectFirst("div[itemprop=description]") ?: return null
        return body.children().takeWhile { it.tagName() == "p" }.map { it.cleanText() }.filter { it.isNotBlank() }
            .joinToString("\n\n").takeIf { it.isNotBlank() }
    }

    private const val GENRE_LINKS = ".sgeneros a, .cb-genres a"

    /** Upload tags (`10bit File`, `1080p`) and the site's `Koren Drama` typo are cleaned out of the genre links. */
    fun genres(doc: Document): List<String> =
        doc.select(GENRE_LINKS).map { it.cleanText() }
            .filter { it.isNotBlank() && it.lowercase() !in fileTags }
            .map { if (it.equals("Koren Drama", ignoreCase = true)) "Korean Drama" else it }
            .distinct()

    /** `Ongoing` / `Completed` are genre links; null when neither is set. */
    fun ongoing(doc: Document): Boolean? {
        val all = doc.select(GENRE_LINKS).map { it.cleanText().lowercase() }
        return when {
            "ongoing" in all -> true
            "completed" in all -> false
            else -> null
        }
    }

    fun rating(doc: Document): Double? = doc.selectFirst(".dt_rating_vgs")?.cleanText()?.toDoubleOrNull()?.takeIf { it > 0 }

    fun trailer(doc: Document): String? = doc.selectFirst("#trailer iframe[src]")?.attr("src")
        ?.let { youtubeEmbed.find(it)?.groupValues?.get(1) }?.let { "https://www.youtube.com/watch?v=$it" }

    fun tmdbId(doc: Document): Int? = doc.selectFirst("div.svs[data-tmdb]")?.attr("data-tmdb")?.toIntOrNull()

    /**
     * Every resolvable link of the post body, in page order. Episode numbers come from the file name (`S01E05`,
     * `E05`), else from the `Episode N` accordion heading older posts group links under. Season packs (`S01` with no
     * episode, `COMPLETE`, `/pack/`) and links to captcha hosts are dropped.
     */
    fun entries(doc: Document): List<OkEntry> {
        val rows = doc.select(".kdl-trow")
        if (rows.isNotEmpty()) return rows.flatMap { directoryEntries(it) }
        return legacyEntries(doc)
    }

    /**
     * The current download directory: one `.kdl-trow` per release with its file name (`.kdl-fn`), the episode it
     * belongs to (`data-sp-ep`, `mv` for a movie) and a `.kdl-host` link per file host. Rows of the `Packs & ZIPs`
     * pane (`is-bnd`) are whole seasons and are dropped.
     */
    private fun directoryEntries(row: Element): List<OkEntry> {
        if (row.hasClass("is-bnd")) return emptyList()
        val label = row.selectFirst(".kdl-fn")?.cleanText().orEmpty()
        val name = label.replace(size, "").trim().trimEnd('–', '-').trim()
        val fileSize = size.find(label)?.groupValues?.get(1) ?: row.selectFirst(".kdl-sz")?.cleanText()?.takeIf { it.isNotBlank() }
        val tag = row.attr("data-sp-ep").trim()
        val se = seasonEpisode.find(name)
        val (season, episode) = when {
            tag.equals("mv", ignoreCase = true) -> null to null
            tag.toIntOrNull() != null -> (se?.groupValues?.get(1)?.toInt() ?: 1) to tag.toInt()
            se != null -> se.groupValues[1].toInt() to se.groupValues[2].toInt()
            else -> return emptyList()
        }
        return row.select("a.kdl-host[href]").map { it.attr("href").trim() }
            .filter { host(it) != Host.OTHER }
            .map { OkEntry(season, episode, OkFile(name = name, size = fileSize, url = it)) }
    }

    /** Posts from before the directory: links labelled with their file name, episodes from the name or an `Episode N` heading. */
    private fun legacyEntries(doc: Document): List<OkEntry> {
        val body = doc.selectFirst("div[itemprop=description]") ?: doc.selectFirst("div.wp-content") ?: return emptyList()
        var heading: Int? = null
        val entries = mutableListOf<OkEntry>()
        for (element in body.select("a[href], p, h1, h2, h3, h4, h5, h6, strong")) {
            if (element.tagName() != "a") {
                episodeHeading.find(element.ownText().trim())?.let { heading = it.groupValues[1].toInt() }
                continue
            }
            val url = element.attr("href").trim()
            if (host(url) == Host.OTHER) continue
            val text = element.cleanText()
            val name = text.replace(size, "").trim().trimEnd('–', '-').trim()
            val file = OkFile(name = name, size = size.find(text)?.groupValues?.get(1), url = url)
            val se = seasonEpisode.find(name)
            val entry = when {
                se != null -> OkEntry(se.groupValues[1].toInt(), se.groupValues[2].toInt(), file)
                seasonOnly.containsMatchIn(name) || name.contains("COMPLETE", ignoreCase = true) -> OkEntry(null, null, file)
                else -> episodeOnly.find(name)?.let { OkEntry(1, it.groupValues[1].toInt(), file) }
                    ?: OkEntry(heading?.let { 1 }, heading, file)
            }
            entries += entry
        }
        return entries
    }

    fun quality(name: String): Int = height.find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /** `100.Days.My.Prince.S01E01.1080p.AMZN.WEB-DL.Hindi.DDP2.0-…-[OnlyKDrama.top].mkv` → `1080p AMZN WEB-DL Hindi DDP2.0-…`. */
    fun release(name: String): String {
        val clean = name.replace(siteTag, "").removeSuffix(".mkv").removeSuffix(".mp4").trim().trimEnd('.', '-', ' ')
        val tail = seasonEpisode.find(clean)?.let { clean.substring(it.range.last + 1) }
            ?: height.find(clean)?.let { clean.substring(it.range.first) }
            ?: clean
        return tail.replace(dotsBetweenWords, " ").replace(whitespace, " ").trim().trim('.', '-', ' ').ifBlank { clean }
    }

    /** GDFlix file page: only its PixelDrain button works without login or captcha. */
    fun gdflixPixeldrain(doc: Document): String? =
        doc.select("a[href]").map { it.attr("href") }.firstOrNull { host(it) == Host.PIXELDRAIN }

    /** XCloud landing page: "Generate Direct Download Link" opens the server list on a Cloudflare-challenged host. */
    fun xcloudServers(doc: Document): String? = doc.select("a[href]").firstOrNull {
        it.cleanText().contains("Generate Direct Download", ignoreCase = true) && it.attr("href").startsWith("http")
    }?.attr("href")

    /**
     * XCloud server list: `Download [Cloud]` (`/redirect/cloud/…`; `/apis/cloud/redirect/…` and `[20GBPS]` `/apis/cloud2/…` before
     * 2026-12) 302s to a presigned R2 file that serves ranges. The others go to Telegram, a Google Photos page (`10Gbps`) or a
     * worker that answers 403 (`Server`).
     */
    fun xcloudMirrors(doc: Document, base: String): List<Pair<String, String>> = doc.select("a[href]").mapNotNull { a ->
        val text = a.cleanText()
        val href = a.attr("href")
        if (!text.startsWith("Download [") || ("/apis/cloud" !in href && "/redirect/cloud/" !in href)) return@mapNotNull null
        text.substringAfter('[').substringBefore(']').trim() to absolute(href, base)
    }
}
