package com.nropvox

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Pure parsing for UHDMovies: its category cards, the Yoast sitemaps that serve as the search index (the site's own
 * search is behind a Cloudflare challenge) and the download blocks of a post. The gate and file host behind the
 * buttons are MoviesMod's, parsed by [MoviesModParser].
 */
object UhdMoviesParser {
    private val leadingNoise = Regex("""^\s*Download\s+""", RegexOption.IGNORE_CASE)
    private val titleTail = Regex(
        """\s*\(\s*(\d{4}|Season|S\d)|\s*[\[{]|\s+(Season\s*\d|S\d{2}(?!\d)|Dual Audio|Multi Audio|English Audio|Hindi Audio|\d{3,4}p\b|4K\b|WEB-?DL|Blu-?Ray)""",
        RegexOption.IGNORE_CASE
    )
    private val trailingYear = Regex("""(?<=\S)\s+(19|20)\d{2}$""")
    private val parenYear = Regex("""\((19\d{2}|20\d{2})\b""")
    private val seriesTitle = Regex("""\bSeason\s*\d|\bS\d{2}(?!\d)""", RegexOption.IGNORE_CASE)
    private val collectionWord = Regex("""\b(Collection|Duology|Trilogy|Quadrilogy|Anthology)\b""", RegexOption.IGNORE_CASE)

    fun cleanTitle(raw: String): String {
        var title = raw.replace(leadingNoise, "")
        val tail = titleTail.find(title)
        tail?.let { title = title.substring(0, it.range.first) }
        title = title.replace(Regex("""\s+"""), " ").trim(' ', '-', '–', ':', '|')
        // `Name 2021 1080p` dates itself bare; `Blade Runner 2049 (2017)` keeps its number.
        return if (tail?.value?.contains('(') == true) title else title.replace(trailingYear, "")
    }

    fun year(raw: String): Int? = parenYear.find(raw)?.groupValues?.get(1)?.toIntOrNull()

    fun isSeries(raw: String): Boolean = seriesTitle.containsMatchIn(raw)

    fun cards(doc: Document): List<UhdCard> = doc.select("article.gridlove-post").mapNotNull { article ->
        val a = article.selectFirst(".entry-image a[href]") ?: article.selectFirst("a[href][title]") ?: return@mapNotNull null
        val url = a.attr("abs:href").ifBlank { return@mapNotNull null }
        val title = a.attr("title").ifBlank { article.selectFirst("h1, h2")?.text().orEmpty() }.trim()
        if (title.isEmpty()) return@mapNotNull null
        UhdCard(url, title, article.selectFirst(".entry-image img")?.attr("abs:src")?.ifBlank { null })
    }

    fun hasNext(doc: Document) = doc.selectFirst("a.next.page-numbers") != null

    /** [url]'s path on [site]: bookmarks keep the domain the site had when they were saved. */
    fun onSite(url: String, site: String): String = url.replaceFirst(Regex("""^https?://[^/?#]+"""), site)

    // --- Sitemaps ---

    private val postSitemap = Regex("""<loc>\s*([^<\s]*/post-sitemap\d*\.xml)\s*</loc>""")
    private val urlBlock = Regex("""<url>(.*?)</url>""", RegexOption.DOT_MATCHES_ALL)
    private val loc = Regex("""<loc>\s*([^<\s]+)\s*</loc>""")
    private val lastmod = Regex("""<lastmod>\s*([^<\s]+)\s*</lastmod>""")
    private val image = Regex("""<image:loc>\s*([^<\s]+)\s*</image:loc>""")

    fun postSitemaps(index: String): List<String> = postSitemap.findAll(index).map { it.groupValues[1] }.toList()

    fun sitemapEntries(xml: String): List<UhdEntry> = urlBlock.findAll(xml).mapNotNull { match ->
        val block = match.groupValues[1]
        val url = loc.find(block)?.groupValues?.get(1) ?: return@mapNotNull null
        entry(url, image.find(block)?.groupValues?.get(1), lastmod.find(block)?.groupValues?.get(1).orEmpty())
    }.toList()

    private val slugYear = Regex("""(19|20)\d{2}""")
    private val slugSeason = Regex("""season|s\d{2}(e\d+)?|\d+s\d{2}""")
    private val slugQuality = Regex("""\d{3,4}p|4k|web|bluray|hdrip|remux|x26[45]|hevc""")
    private val minorWords = setOf("a", "an", "and", "at", "for", "from", "in", "of", "on", "or", "the", "to", "with")
    private val platforms = setOf("appletv", "netflix", "anime")
    private val languages = setOf("english", "hindi", "korean", "japanese", "tamil", "telugu", "chinese", "french", "spanish")

    /** `download-breaking-bad-season-01-05-2008-2013-english-audio-…` → Breaking Bad, 2008, a series. */
    fun entry(url: String, poster: String?, updated: String): UhdEntry? {
        var words = url.trimEnd('/').substringAfterLast('/').lowercase().split('-').filter { it.isNotEmpty() }
        if (words.firstOrNull() == "download") words = words.drop(1)
        if (words.size > 1 && words.first() in platforms) words = words.drop(1)
        if (words.isEmpty()) return null

        // Where the title ends: the first season, audio or quality word. A language alone can be part of a title, so
        // it only counts before `audio` or another language (`hindi english`).
        val cut = words.indices.firstOrNull { i ->
            val word = words[i]
            val next = words.getOrNull(i + 1)
            i > 0 && (slugSeason.matches(word) || slugQuality.matches(word) ||
                (next == "audio" && (word in languages || word == "dual" || word == "multi")) ||
                (word in languages && next in languages))
        } ?: words.size
        val series = words.any { slugSeason.matches(it) }
        var head = words.subList(0, cut)
        val collection = head.any { collectionWord.matches(it) }
        head = head.filterNot { collectionWord.matches(it) }
        // A show or collection can end in a span of years (`2013 2021`), dated by the first; a movie only in its own,
        // so `Blade Runner 2049` keeps its number.
        var year: Int? = null
        while (head.size > 1 && slugYear.matches(head.last())) {
            year = head.last().toInt()
            head = head.dropLast(1)
            if (!series && !collection) break
        }
        if (head.isEmpty()) return null
        // `dune 2021 extended edition`: a year followed by more words still ends the title.
        if (year == null) {
            val inside = head.indexOfLast { slugYear.matches(it) }
            if (inside > 0) {
                year = head[inside].toInt()
                head = head.subList(0, inside)
            }
        }
        if (year == null) year = words.drop(cut).firstOrNull { slugYear.matches(it) }?.toInt()

        val title = head.mapIndexed { i, word ->
            if (i > 0 && word in minorWords) word else word.replaceFirstChar { it.uppercaseChar() }
        }.joinToString(" ")
        // `season 01 05` and `s01 s03` are ranges; the hyphen the slug lost is put back for season matching.
        val label = words.joinToString(" ")
            .replace(Regex("""\bseason (\d{1,2}) (\d{1,2})\b"""), "season $1-$2")
            .replace(Regex("""\bs(\d{2}) s(\d{2})\b"""), "s$1-s$2")
        return UhdEntry(url, title, year, series, collection && !series, label, poster, updated)
    }

    /** Posts for [query], best name first and newest among equals. Every word must be in the title or be the year. */
    fun search(entries: List<UhdEntry>, query: String): List<UhdEntry> {
        val words = words(query)
        if (words.isEmpty()) return emptyList()
        val whole = words.joinToString("")
        return entries.mapNotNull { entry ->
            val title = words(entry.title)
            val joined = title.joinToString("")
            val haystack = title + listOfNotNull(entry.year?.toString())
            val score = when {
                joined == whole -> 3
                joined.startsWith(whole) -> 2
                words.all { word -> haystack.any { it.startsWith(word) } } -> 1
                // `spiderman` for Spider Man.
                whole.length >= 5 && joined.contains(whole) -> 1
                else -> return@mapNotNull null
            }
            entry to score
        }.sortedWith(compareByDescending<Pair<UhdEntry, Int>> { it.second }.thenByDescending { it.first.updated })
            .map { it.first }
    }

    private fun words(text: String): List<String> = text.lowercase().replace("'", "").replace("’", "")
        .split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }

    // --- Posts ---

    private val blockTags = setOf("p", "div", "br", "hr", "li", "h1", "h2", "h3", "h4", "h5", "h6")
    private val seasonRange = Regex("""\b(Seasons?\s*\d{1,2}\s*([-–&]|to|and)\s*\d{1,2}|S\d{2}\s*[-–]\s*S?\d{2})\b""", RegexOption.IGNORE_CASE)
    private val seasonMention = Regex("""\bSeason[\s._]*0*(\d{1,2})\b|(?<![A-Za-z])S(\d{2})(?!\d)""", RegexOption.IGNORE_CASE)
    private val sizeValue = Regex("""(\d+(?:\.\d+)?)\s*(GB|MB)""", RegexOption.IGNORE_CASE)
    private val sizeTail = Regex("""\s*\[[^\[\]]*\d\s*[GM]B[^\[\]]*\].*$""", RegexOption.IGNORE_CASE)
    private val releaseMark = Regex("""\d{3,4}p\b|\b4K\b|(?<![A-Za-z])S\d{2}(?!\d)|Blu-?Ray|WEB-?DL|WEBRip|REMUX""", RegexOption.IGNORE_CASE)
    private val archive = Regex("""\.(rar|zip)\b""", RegexOption.IGNORE_CASE)
    private val packLabel = Regex("""\b(Zip|Pack|Rar|Batch)\b""", RegexOption.IGNORE_CASE)
    private val episodeLabel = Regex("""\bEpisode\s*0*(\d+)""", RegexOption.IGNORE_CASE)
    private val episodeInName = Regex("""(?<![A-Za-z])S\d{2}[\s._]?E0*(\d{1,3})(?!\d)""", RegexOption.IGNORE_CASE)
    private val releaseYear = Regex("""(?<![\dA-Za-z])(19\d{2}|20\d{2})(?![\dA-Za-z])""")
    private val nameEnd = Regex("""[\[({]|(?<![A-Za-z0-9])(\d{3,4}p|4K|IMAX|Blu-?Ray|WEB-?DL|WEBRip|REMUX|UHD)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
    private val listNumber = Regex("""^\s*\d{1,2}\.\s+""")
    private val plotLead = Regex("""^.*?\b(?:Plot|Story ?line|Synopsis)\s*[-–:]\s*""", RegexOption.IGNORE_CASE)

    private class Button(val label: String, val zip: Boolean, val url: String)

    /** The post's text lines and gate buttons in page order: a [String] per line, a [Button] per button. */
    private fun tokens(content: Element): List<Any> {
        val tokens = ArrayList<Any>()
        val line = StringBuilder()
        fun flush() {
            val text = line.toString().replace(Regex("""[\s\u00a0]+"""), " ").trim()
            if (text.isNotEmpty()) tokens.add(text)
            line.clear()
        }
        fun walk(node: Node) {
            if (node is TextNode) {
                line.append(node.wholeText)
                return
            }
            val element = node as? Element ?: return
            val tag = element.normalName()
            if (tag == "script" || tag == "style") return
            if (tag == "a" && element.hasClass("maxbutton")) {
                flush()
                val url = element.attr("abs:href")
                if ("sid=" in url) {
                    val zip = element.classNames().any { it.contains("zip", true) }
                    tokens.add(Button(element.text().trim(), zip, url))
                }
                return
            }
            if (tag in blockTags) flush()
            element.childNodes().forEach(::walk)
            if (tag in blockTags) flush()
        }
        walk(content)
        flush()
        return tokens
    }

    /**
     * Each run of buttons belongs to the lines above it: the latest season mentioned, the latest release line and its
     * size. A run without its own release line (`EP 51-100`) keeps the one before.
     */
    fun releases(content: Element, series: Boolean, titleSeason: Int? = null): List<UhdRelease> =
        releases(tokens(content), series, titleSeason)

    private fun releases(tokens: List<Any>, series: Boolean, titleSeason: Int?): List<UhdRelease> {
        val isSeries = series || tokens.any { it is Button && episodeLabel.containsMatchIn(it.label) }
        val releases = ArrayList<UhdRelease>()
        val pending = ArrayList<String>()
        var season = titleSeason
        var release = ""
        var size: String? = null
        for (token in tokens) {
            if (token is String) {
                pending.add(token)
                continue
            }
            val button = token as Button
            pending.forEach { text ->
                if (!seasonRange.containsMatchIn(text)) seasonMention.findAll(text).lastOrNull()?.let {
                    season = it.groupValues[1].ifEmpty { it.groupValues[2] }.toInt()
                }
                val named = text.replace(sizeTail, "").trim()
                if (releaseMark.containsMatchIn(named)) {
                    release = named
                    size = null
                }
                // Only a bracketed size or a size line: prose mentions sizes too.
                if (sizeTail.containsMatchIn(text) || text.length < 40) {
                    sizeValue.find(text)?.let { size = "${it.groupValues[1]} ${it.groupValues[2].uppercase()}" }
                }
            }
            pending.clear()
            if (button.zip || packLabel.containsMatchIn(button.label) || archive.containsMatchIn(release)) continue
            val file = UhdFile(release, size, button.url)
            if (isSeries) {
                val episode = (episodeLabel.find(button.label) ?: episodeInName.find(release))?.groupValues?.get(1)?.toIntOrNull()
                    ?: continue
                releases.add(UhdRelease(file, season ?: 1, episode))
            } else {
                val (movie, year) = movieOf(release)
                releases.add(UhdRelease(file, movie = movie, year = year))
            }
        }
        return releases
    }

    /** `The Conjuring (2013) 2160p …` and `King.Kong.1976.1080p.…` → the film a release line is of. */
    fun movieOf(release: String): Pair<String?, Int?> {
        var text = release.replace(listNumber, "")
        if (text.count { it == ' ' } < 2) text = text.replace('.', ' ').replace('_', ' ')
        val end = nameEnd.find(text)?.range?.first ?: text.length
        // The last year before the quality, so `Blade Runner 2049 2017` is the 2017 film; `(2013)` follows the bracket.
        val year = releaseYear.findAll(text.substring(0, end)).lastOrNull { it.range.first > 0 }
            ?: releaseYear.find(text, end)?.takeIf { it.range.first <= end + 1 }
        val name = text.substring(0, minOf(end, year?.range?.first ?: end)).trim(' ', '-', ':', '(', '[', '.')
        return name.ifEmpty { null } to year?.value?.toInt()
    }

    fun post(doc: Document): UhdPost? {
        val raw = doc.selectFirst("h1.entry-title")?.text()?.trim()?.ifEmpty { null } ?: return null
        val content = doc.selectFirst("div.entry-content") ?: return null
        val series = isSeries(raw)
        // A title naming one season dates the releases that don't name it.
        val titleSeason = if (seasonRange.containsMatchIn(raw)) null
        else seasonMention.find(raw)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.toInt()
        val tokens = tokens(content)
        val releases = releases(tokens, series, titleSeason)
        val isSeries = series || releases.any { it.episode != null }
        val plot = tokens.filterIsInstance<String>().firstOrNull { it.length > 60 && plotLead.containsMatchIn(it) }
            ?.replace(plotLead, "")?.trim()
        return UhdPost(
            title = cleanTitle(raw).ifEmpty { raw },
            year = year(raw),
            series = isSeries,
            collection = !isSeries && collectionWord.containsMatchIn(raw),
            anime = doc.selectFirst("article.category-anime, a[rel~=category][href*=/anime/]") != null,
            poster = doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null },
            plot = plot,
            releases = releases,
        )
    }

    /** A collection's films, oldest first, each with all its files. Lines naming no film stay with the one before. */
    fun films(releases: List<UhdRelease>): List<Triple<String, Int?, List<UhdFile>>> {
        val films = LinkedHashMap<String, Triple<String, Int?, MutableList<UhdFile>>>()
        var last: String? = null
        for (release in releases) {
            val name = release.movie
            val key = if (name != null && release.year != null) {
                name.lowercase().filter { it.isLetterOrDigit() } + release.year
            } else last ?: continue
            films.getOrPut(key) { Triple(name.orEmpty(), release.year, mutableListOf()) }.third.add(release.file)
            last = key
        }
        return films.values.sortedBy { it.second ?: Int.MAX_VALUE }
    }

    // --- Links ---

    private val contentRangeHeader = Regex("""bytes\s+(\d+)-(\d+)/(\d+)""")

    /** `bytes 0-1023/4112503732` → first, last, total. */
    fun contentRange(header: String?): Triple<Long, Long, Long>? = header?.let { contentRangeHeader.find(it) }?.let {
        val (first, last, total) = it.destructured
        Triple(first.toLong(), last.toLong(), total.toLong())
    }

    private val tag = Regex(
        """(?<![A-Za-z0-9])(2160p|1080p|720p|480p|4K|IMAX|REMUX|Blu-?Ray|WEB-?DL|DoVi|DV|HDR10\+?|HDR|SDR|10bit|60FPS|HEVC|x265|x264)(?![A-Za-z0-9])""",
        RegexOption.IGNORE_CASE
    )
    private val language = Regex("""(?<![A-Za-z])(Hindi|English|Japanese|Korean|Tamil|Telugu|Chinese|Spanish|French)(?![A-Za-z])""", RegexOption.IGNORE_CASE)
    private val height = Regex("""(?<![A-Za-z0-9])(2160|1080|720|480)p""", RegexOption.IGNORE_CASE)

    /** Quality words, audio languages and size of a file, for the link name. */
    fun label(file: UhdFile): String = listOfNotNull(
        tag.findAll(file.release).map { it.value }.distinctBy { it.lowercase() }.joinToString(" ").ifEmpty { null },
        language.findAll(file.release).map { it.value.lowercase().replaceFirstChar(Char::uppercaseChar) }.distinct()
            .joinToString("+").ifEmpty { null },
        file.size?.let { "[$it]" },
    ).joinToString(" ")

    fun height(release: String): Int = height.find(release)?.groupValues?.get(1)?.toInt()
        ?: if (Regex("""\b4K\b""", RegexOption.IGNORE_CASE).containsMatchIn(release)) 2160 else 0

    private fun megabytes(size: String?): Double {
        val (number, unit) = size?.let { sizeValue.find(it) }?.destructured ?: return Double.MAX_VALUE
        return number.toDouble() * if (unit.equals("GB", true)) 1024 else 1
    }

    /** Smallest first, so the files that start fastest are asked first. */
    fun bySize(files: List<UhdFile>): List<UhdFile> = files.sortedBy { megabytes(it.size) }

    /**
     * At most [perHeight] files of each resolution and [max] in all, best resolution first and smallest within it.
     * A movie post can list a dozen encodes and each costs five requests; many have no mirror left, hence the spares.
     */
    fun pick(files: List<UhdFile>, perHeight: Int = 3, max: Int = 8): List<UhdFile> = files.groupBy { height(it.release) }
        .toSortedMap(compareByDescending { it })
        .flatMap { (_, group) -> bySize(group).take(perHeight) }
        .take(max)
}
