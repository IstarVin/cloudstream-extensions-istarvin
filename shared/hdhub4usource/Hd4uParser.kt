package com.nropvox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder

/** A search or home row entry. [path] is the page's path, to be put on the current domain. */
data class Hd4uCard(
    val path: String,
    val raw: String,
    /** The title without the release description, for matching. */
    val name: String,
    val year: Int?,
    val season: Int?,
    val series: Boolean,
    val imdbId: String?,
    val poster: String?,
    /** `CAM`, `BluRay` or `WEB-DL`, or null. */
    val quality: String?,
)

/**
 * A title page. A movie plays from [files]; a series has its files per episode number in [episodes], may offer [packs]
 * (HubDrive pages listing one file per episode) and a [seasonPlayer] that plays every episode of the season.
 */
data class Hd4uPost(
    val raw: String,
    val name: String,
    val year: Int?,
    val season: Int?,
    val series: Boolean,
    val imdbId: String?,
    val poster: String?,
    val plot: String?,
    val genres: List<String>,
    val actors: List<String>,
    val files: List<Hd4uFile>,
    val episodes: Map<Int, List<Hd4uFile>>,
    val packs: List<Hd4uFile>,
    val seasonPlayer: String?,
)

/** The copies of one file on an `hblinks` page. */
data class Hd4uRelease(val label: String?, val urls: List<String>)

data class Hd4uPackFile(val file: Hd4uFile, val season: Int, val episode: Int)

/** Pure reading of HDHub4u's search index, title pages and link pages. Nothing here touches the network. */
object Hd4uParser {
    /** How a link of this site is followed. */
    enum class Kind { REDIRECT, HBLINKS, HUBDRIVE, HUBCLOUD, HUBCDN, PACK, VIDHIDE, VIDARA, PLAYER, STREAMTAPE, OTHER }

    private const val SEARCH = "https://search.pingora.fyi/collections/post/documents/search"
    /** The site's 18+ section, its trailer posts and its test posts. */
    private const val HIDDEN = "category:!=[`18+ [Adult]`,`TRAiLER's`,`Test`]"
    /** Injected entries are dated far ahead, to sit first in a date-sorted list. */
    private const val SANE_DATE = "sort_by_date:<1999999999"

    private val mapper = jacksonObjectMapper()

    private val postId = Regex("""^\d+$""")
    private val imdb = Regex("""^tt\d{6,10}$""")
    private val posterUrl = Regex("""^https?://[^\s"'<>]+$""")
    private val leadingTags = Regex("""^\s*(\[[^\]]*\]\s*)+""")
    // Where a post title stops naming the work and starts describing the release.
    private val titleEnd = Regex(
        """\s*(\((19|20)\d{2}\)|\((Season|S)\s*\d+[^)]*\)|\bSeason\s+\d+|\[|\b(WEB-?DL|WEB-?Rip|BluRay|BDRip|HD-?Rip|HDTC|HDTS|HDCAM|DVDRip|DS4K|UNCUT)\b)""",
        RegexOption.IGNORE_CASE
    )
    private val titleYear = Regex("""\(((19|20)\d{2})\)""")
    private val titleSeason = Regex("""\bSeason\s*(\d{1,2})\b""", RegexOption.IGNORE_CASE)
    private val camRip = Regex("""\b(HDTC|HDTS|HDCAM|CAMRip|HQ-?CAM|TELESYNC|PreDVD)\b""", RegexOption.IGNORE_CASE)
    private val blurayRip = Regex("""\bBlu-?Ray\b""", RegexOption.IGNORE_CASE)
    private val webRip = Regex("""\bWEB-?(DL|Rip)\b""", RegexOption.IGNORE_CASE)
    private val episodeHeading = Regex("""^\W*(?:EPiSODE|EP|E(?=\d))\s*[-.:#]?\s*(\d{1,3})(?![\dp])""", RegexOption.IGNORE_CASE)
    private val packName = Regex("""\bS(\d{1,2})[ ._-]?E(\d{1,3})\b""", RegexOption.IGNORE_CASE)
    private val imdbLink = Regex("""tt\d{6,10}""")
    private val height = Regex("""(?<![A-Za-z0-9])(480|720|1080|1440|2160)p""", RegexOption.IGNORE_CASE)
    private val fourK = Regex("""\b4K\b""", RegexOption.IGNORE_CASE)
    private val playerPath = Regex("""/series/tt\d+/s-\d+/?$""")
    private val hubcdnRedirect = Regex("""var reurl = "[^"]*[?&]r=([A-Za-z0-9+/_=-]+)""")
    private val language = Regex(
        """\b(Hindi|English|Tamil|Telugu|Malayalam|Kannada|Bengali|Punjabi|Marathi|Gujarati|Urdu|Korean|Japanese|Chinese|Spanish|French|German)\b""",
        RegexOption.IGNORE_CASE
    )
    private val hlsLink = Regex(""""(hls[2-4])"\s*:\s*"([^"]+)"""")
    private val track = Regex("""\{file:"([^"]+)",label:"([^"]+)",kind:"captions"""")
    private val resolution = Regex("""RESOLUTION=(\d+)x(\d+)""")
    private val audioName = Regex("""#EXT-X-MEDIA:TYPE=AUDIO[^\n]*?NAME="([^"]+)"""")
    private val domain = Regex("""^https://[a-z0-9-]+(\.[a-z0-9-]+)+$""")

    // --- Search index ---

    /**
     * One page of the index, newest first. [query] matches titles, people and IMDb ids; [category] narrows to one of the
     * site's categories; [imdbId] asks for the posts of exactly that title.
     */
    fun searchUrl(query: String?, page: Int, perPage: Int, category: String? = null, imdbId: String? = null): String {
        val filters = listOfNotNull(HIDDEN, SANE_DATE, category?.let { "category:=`$it`" }, imdbId?.let { "imdb_id:=$it" })
        val q = query?.trim()?.ifEmpty { null }
        val params = buildList {
            add("q" to (q ?: "*"))
            add("query_by" to if (q == null) "post_title" else "post_title,category,stars,director,imdb_id")
            if (q != null) add("query_by_weights" to "4,2,2,2,4")
            add("sort_by" to "sort_by_date:desc")
            add("filter_by" to filters.joinToString(" && "))
            add("per_page" to perPage.toString())
            add("page" to page.toString())
        }
        return SEARCH + "?" + params.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, "UTF-8")}" }
    }

    /** The real posts of a search response, and how many the query matches in all. */
    fun cards(json: String): Pair<List<Hd4uCard>, Int> {
        val search = runCatching { mapper.treeToValue(mapper.readTree(json), Hd4uSearch::class.java) }.getOrNull()
            ?: return emptyList<Hd4uCard>() to 0
        val cards = search.hits.orEmpty().mapNotNull { hit -> hit.document?.let(::card) }
        return cards.distinctBy { it.path } to (search.found ?: 0)
    }

    private fun card(doc: Hd4uDocument): Hd4uCard? {
        if (doc.id?.matches(postId) != true) return null
        val raw = doc.title?.let(::unescape)?.trim()?.ifEmpty { null } ?: return null
        val path = doc.permalink?.let(::path) ?: return null
        val season = season(raw)
        val categories = doc.category.orEmpty()
        return Hd4uCard(
            path = path,
            raw = raw,
            name = name(raw).ifEmpty { return null },
            year = year(raw),
            season = season,
            series = season != null || categories.any { it == "WEB-Series" || it == "TV-Shows" },
            imdbId = doc.imdbId?.takeIf { it.matches(imdb) },
            poster = doc.poster?.trim()?.takeIf { it.matches(posterUrl) },
            quality = quality(raw),
        )
    }

    /** `https://old.domain/slug/` → `/slug/`; null for anything that isn't a page of the site. */
    fun path(permalink: String): String? {
        val value = permalink.trim()
        val path = if (value.startsWith("/")) value else runCatching { URI(value) }.getOrNull()
            ?.takeIf { it.host?.contains("hdhub4u", ignoreCase = true) == true }?.rawPath ?: return null
        return path.takeIf { it.length > 1 && !it.startsWith("//") && it.none(Char::isWhitespace) }
    }

    private fun unescape(text: String): String = org.jsoup.parser.Parser.unescapeEntities(text, false)

    // --- Post titles ---

    fun name(raw: String): String {
        val text = raw.replace(leadingTags, "")
        val end = titleEnd.find(text)?.range?.first ?: text.indexOf('|').takeIf { it >= 0 } ?: text.length
        return text.substring(0, end).trim().trimEnd('-', ':', '–', '|').trim()
    }

    fun year(raw: String): Int? = titleYear.find(raw)?.groupValues?.get(1)?.toIntOrNull()

    fun season(raw: String): Int? = titleSeason.find(raw)?.groupValues?.get(1)?.toIntOrNull()

    fun quality(raw: String): String? = when {
        camRip.containsMatchIn(raw) -> "CAM"
        blurayRip.containsMatchIn(raw) -> "BluRay"
        webRip.containsMatchIn(raw) -> "WEB-DL"
        else -> null
    }

    /** What a post title says about every file under it: its audio languages and where the rip is from, for [LinkName]. */
    fun releaseBase(raw: String?): String {
        if (raw == null) return ""
        val languages = language.findAll(raw.substringAfter('[', "").substringBefore('|'))
            .map { match -> match.value.lowercase().replaceFirstChar { it.uppercase() } }.distinct().toList()
        val source = camRip.find(raw)?.value ?: blurayRip.find(raw)?.value ?: webRip.find(raw)?.value
        return (languages + listOfNotNull(source)).joinToString(" ")
    }

    /** Pixel height a label names, or 0. */
    fun height(label: String?): Int {
        if (label == null) return 0
        return height.find(label)?.groupValues?.get(1)?.toIntOrNull() ?: if (fourK.containsMatchIn(label)) 2160 else 0
    }

    // --- Links ---

    fun kind(url: String): Kind {
        val uri = runCatching { URI(url.trim()) }.getOrNull()
        val host = uri?.host?.lowercase()
            // HubStream and pack links carry names URI rejects; the host is still plain.
            ?: url.substringAfter("://", "").substringBefore('/').lowercase()
        val path = uri?.path ?: ("/" + url.substringAfter("://", "").substringAfter('/', ""))
        return when {
            // The shortener in front of most links rotates its domain (greenmotors, gadgetsweb, …).
            url.contains("/?id=") -> Kind.REDIRECT
            host.startsWith("hblinks.") -> Kind.HBLINKS
            host.startsWith("hubdrive.") && path.startsWith("/packs/") -> Kind.PACK
            host.startsWith("hubdrive.") && path.startsWith("/file/") -> Kind.HUBDRIVE
            // The `search-recover` pages of moved files are a file search, not a file.
            host.startsWith("hubcloud.") && (path.startsWith("/drive/") || path.startsWith("/video/")) &&
                "search-recover" !in url -> Kind.HUBCLOUD
            host.startsWith("hubcdn.") && path.startsWith("/file/") -> Kind.HUBCDN
            host.startsWith("hdstream4u.") -> Kind.VIDHIDE
            host.startsWith("vidara") -> Kind.VIDARA
            host.startsWith("hdplay4u.") || host.startsWith("playdrive.") -> Kind.PLAYER
            host.startsWith("advtpe.") || host.startsWith("streamtape.") -> Kind.STREAMTAPE
            else -> Kind.OTHER
        }
    }

    // --- Title page ---

    fun post(doc: Document): Hd4uPost? {
        val body = doc.selectFirst(".page-body") ?: return null
        val raw = (doc.selectFirst("h1 .material-text")?.text()
            ?: doc.selectFirst("meta[property=og:title]")?.attr("content")
            ?: doc.title()).trim().ifEmpty { return null }

        val files = ArrayList<Hd4uFile>()
        val episodes = sortedMapOf<Int, MutableList<Hd4uFile>>()
        val packs = ArrayList<Hd4uFile>()
        var seasonPlayer: String? = null
        var episode: Int? = null
        // Headings and links in reading order: an `EPiSODE n` or `E01` line owns the links that follow it.
        for (element in body.select("h1, h2, h3, h4, h5, h6, p, a[href]")) {
            val text = element.text().replace('\u00a0', ' ').trim()
            episodeHeading.find(text)?.let { episode = it.groupValues[1].toInt() }
            if (element.tagName() != "a") continue
            val url = element.attr("href").trim()
            val kind = kind(url)
            if (kind == Kind.OTHER || !url.startsWith("http")) continue
            // `EPiSODE 3`, `WATCH` and `Drive` say nothing about the file.
            val label = text.takeIf { height(it) > 0 || '[' in it }
            when {
                kind == Kind.PACK -> packs.add(Hd4uFile(url, label))
                kind == Kind.PLAYER && playerPath.containsMatchIn(url) -> seasonPlayer = seasonPlayer ?: url.trimEnd('/')
                episode != null -> episodes.getOrPut(episode!!) { ArrayList() }.add(Hd4uFile(url, label))
                else -> files.add(Hd4uFile(url, label))
            }
        }

        val season = season(raw)
        val series = season != null || episodes.isNotEmpty()
        val info = body.select("span, div").filter { it.childrenSize() > 0 }
        fun field(name: String): List<String> = info
            .firstOrNull { it.child(0).tagName() == "strong" && it.child(0).text().startsWith(name, ignoreCase = true) }
            ?.let { it.text().substringAfter(':').split('|', ',') }
            ?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()

        return Hd4uPost(
            raw = raw,
            name = name(raw),
            year = year(raw),
            season = if (series) season ?: 1 else null,
            series = series,
            imdbId = body.select("a[href*=imdb.com/title/]").firstNotNullOfOrNull { imdbLink.find(it.attr("href"))?.value }
                ?: (files + episodes.values.flatten()).firstNotNullOfOrNull { imdbLink.find(it.url)?.value }
                ?: seasonPlayer?.let { imdbLink.find(it)?.value },
            poster = doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.matches(posterUrl) },
            plot = plot(body, name(raw)),
            genres = field("Genre"),
            actors = field("Stars"),
            files = files.distinctBy { it.url },
            episodes = episodes.mapValues { (_, list) -> list.distinctBy { it.url } },
            packs = packs.distinctBy { it.url },
            seasonPlayer = seasonPlayer,
        )
    }

    private fun plot(body: Element, name: String): String? {
        val block = body.select("h2, h3, h4, p, div").filter { "Storyline" in it.text() }.minByOrNull { it.text().length }
            ?: return null
        fun after(text: String) = text.substringAfter("Storyline").trimStart(' ', ':', '–', '-')
        // Usually the heading only says `… Storyline :` and the text is in the next element.
        var text = after(block.text()).ifEmpty { block.nextElementSibling()?.text().orEmpty() }
        // `Dune (2021) Hindi Dubbed : Paul Atreides, …` repeats the title first.
        val lead = text.substringBefore(':')
        if (lead.length in 1..90 && lead.contains(name, ignoreCase = true)) text = text.substringAfter(':')
        return text.substringBefore(" Review :").trim().takeIf { it.length > 40 }
    }

    /** Season-wide player `…/series/tt…/s-01` → the page of one episode. */
    fun episodePlayer(seasonPlayer: String, episode: Int): String = "${seasonPlayer.trimEnd('/')}/ep-${episode.toString().padStart(2, '0')}"

    /** Episode numbers of [season] that the player's series page lists in `window.__PA_SERIES__`. */
    fun playerEpisodes(html: String, season: Int): List<Int> {
        val start = html.indexOf("window.__PA_SERIES__ = ").takeIf { it >= 0 } ?: return emptyList()
        // Only the first JSON value is read; the script goes on after it.
        val tree = runCatching {
            mapper.factory.createParser(html.substring(start + "window.__PA_SERIES__ = ".length)).use { mapper.readTree<JsonNode>(it) }
        }.getOrNull() ?: return emptyList()
        return tree.path("seasons").path(season.toString()).path("episodes").fieldNames().asSequence()
            .mapNotNull { it.toIntOrNull() }.filter { it > 0 }.sorted().toList()
    }

    // --- Link pages ---

    private val fileSize = Regex("""\d+(?:\.\d+)?\s?[MG]B""", RegexOption.IGNORE_CASE)

    /** `[2160p SDR WEB-DL GD 18.9GB]` → `18.9GB`: the site brackets more than the size. */
    fun size(label: String?): String? = label?.let { fileSize.findAll(it).lastOrNull()?.value }

    /**
     * An `hblinks` page. Each heading names one file and links its copies (HubDrive, HubCDN, HubCloud); links in plain
     * paragraphs are the copies of the single file the whole page is about.
     */
    fun releases(doc: Document): List<Hd4uRelease> {
        val content = doc.selectFirst("div.entry-content") ?: return emptyList()
        val releases = ArrayList<Hd4uRelease>()
        val unnamed = ArrayList<String>()
        for (block in content.select("h1, h2, h3, h4, h5, h6, p")) {
            val urls = block.select("a[href]").map { it.attr("href") }.filter { kind(it) != Kind.OTHER && kind(it) != Kind.HBLINKS }
            if (urls.isEmpty()) continue
            if (block.tagName() == "p") unnamed.addAll(urls)
            else releases.add(Hd4uRelease(block.text().substringBefore('–').substringBefore("Drive").trim().ifEmpty { null }, urls))
        }
        if (unnamed.isNotEmpty()) releases.add(Hd4uRelease(null, unnamed.distinct()))
        return releases
    }

    /** The per-episode files of a HubDrive pack page; the zip of the whole season has no episode number. */
    fun packFiles(doc: Document): List<Hd4uPackFile> = doc.select(".pack-clean-file").mapNotNull { row ->
        val title = row.selectFirst(".pack-clean-title")?.text()?.trim() ?: return@mapNotNull null
        if (title.endsWith(".zip", ignoreCase = true)) return@mapNotNull null
        val match = packName.find(title) ?: return@mapNotNull null
        val link = row.selectFirst("a[href*=/file/]")?.absUrl("href")?.ifEmpty { null } ?: return@mapNotNull null
        val size = row.selectFirst(".pack-clean-size")?.text()?.trim()?.ifEmpty { null }
        Hd4uPackFile(
            Hd4uFile(link, listOfNotNull(title, size?.let { "[$it]" }).joinToString(" ")),
            match.groupValues[1].toInt(), match.groupValues[2].toInt()
        )
    }

    /** HubCDN file page: the redirect it builds wraps `…/dl/?link=<Google download URL>` in base64. [decode] is base64 to text. */
    fun hubcdnTarget(html: String, decode: (String) -> String): String? {
        val encoded = hubcdnRedirect.find(html)?.groupValues?.get(1) ?: return null
        val target = runCatching { decode(encoded) }.getOrNull() ?: return null
        return target.substringAfter("link=", "").takeIf { it.startsWith("https://") }
    }

    /** The player script of a VidHide page, unpacked: its best playlist (the order the player tries) and captions. */
    fun vidhide(script: String, page: String): Pair<String?, List<Pair<String, String>>> {
        val links = hlsLink.findAll(script).associate { it.groupValues[1] to it.groupValues[2] }
        val playlist = (links["hls4"] ?: links["hls3"] ?: links["hls2"])?.let { URI(page).resolve(it).toString() }
        val subtitles = track.findAll(script).map { it.groupValues[2] to URI(page).resolve(it.groupValues[1]).toString() }.toList()
        return playlist to subtitles
    }

    /** Best variant of a master playlist as the quality it is sold as: a 1920x960 film is 1080p. 0 when it names none. */
    fun masterHeight(playlist: String): Int = resolution.findAll(playlist).maxOfOrNull { match ->
        val width = match.groupValues[1].toInt()
        val rows = match.groupValues[2].toInt()
        when {
            width >= 3800 -> 2160
            width >= 1900 -> 1080
            width >= 1260 -> 720
            width >= 840 -> 480
            else -> rows
        }
    } ?: 0

    /** Languages of a master playlist's audio renditions (`Hindi (5.1)` → `Hindi`). */
    fun masterLanguages(playlist: String): String = audioName.findAll(playlist)
        .mapNotNull { language.find(it.groupValues[1])?.value }.distinct().joinToString(" ")

    /** The origin the domain list gives this site, or null when it has no usable one. */
    fun domain(json: String): String? = runCatching { mapper.readTree(json) }.getOrNull()
        ?.fields()?.asSequence()?.firstOrNull { it.key.equals("hdhub4u", ignoreCase = true) }?.value?.asText()
        ?.trim()?.trimEnd('/')?.lowercase()?.takeIf { it.matches(domain) }
}
