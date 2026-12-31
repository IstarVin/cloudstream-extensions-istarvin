package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.base64Decode
import com.lagradost.cloudstream3.network.WebViewResolver
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.getAndUnpack
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * HDHub4u's search, title pages and link resolver, shared by the HDHub4u and OmniStream plugins. The WordPress site has
 * no REST API, but its search runs on a public Typesense index. A file link leads through a shortener to an `hblinks`
 * page, HubDrive, HubCloud or HubCDN; "Watch" links go to the site's own player or a video host.
 */
object Hd4uSource {
    private const val TAG = "HDHub4u"
    const val SITE = "https://new19.hdhub4u.cl"

    /** Where pages come from: [SITE], unless a plugin learned the current domain at runtime. */
    @Volatile
    var site = SITE

    private const val DOMAINS = "https://raw.githubusercontent.com/phisher98/TVVVV/refs/heads/main/domains.json"
    private const val DOMAIN_TTL_MS = 60 * 60 * 1000L

    /** A dead host or a long chain must not hold playback: the player waits for every link. */
    private const val LINK_MS = 30_000L
    private const val PLAYER_MS = 30_000L

    private val hosts = NexdriveResolver(TAG)

    @Volatile
    private var domainRead = 0L

    /** Follows the site to a new domain, asking the list at most once an hour. */
    suspend fun syncDomain() {
        if (System.currentTimeMillis() - domainRead < DOMAIN_TTL_MS) return
        domainRead = System.currentTimeMillis()
        safely(TAG, "domains") { app.get(DOMAINS, timeout = 6L).takeIf { it.isSuccessful }?.text }
            ?.let { Hd4uParser.domain(it) }?.let { site = it }
    }

    /** One page of the search index and whether more follow. The index only answers the site's own referer. */
    suspend fun search(query: String?, page: Int = 1, perPage: Int = 30, category: String? = null, imdbId: String? = null): Pair<List<Hd4uCard>, Boolean> {
        val url = Hd4uParser.searchUrl(query, page, perPage, category, imdbId)
        val response = app.get(url, referer = "$site/", timeout = 30L)
        if (!response.isSuccessful) throw IllegalStateException("Search answered ${response.code}")
        val (cards, found) = Hd4uParser.cards(response.text)
        return cards to (page * perPage < found)
    }

    /**
     * The page at [path] with its episodes complete: packs give per-episode files, and a season-wide player adds its
     * episode pages (and names the episodes when the post lists none).
     */
    suspend fun post(path: String): Hd4uPost? {
        val post = Hd4uParser.post(app.get(site + path, timeout = 30L).document) ?: return null
        if (!post.series) return post
        val season = post.season ?: 1
        val episodes = post.episodes.mapValues { it.value.toMutableList() }.toSortedMap()

        post.packs.amap { pack ->
            safely(TAG, "pack") { Hd4uParser.packFiles(app.get(pack.url, timeout = 30L).document) }.orEmpty()
        }.flatten().filter { it.season == season }.forEach { episodes.getOrPut(it.episode) { ArrayList() }.add(it.file) }

        post.seasonPlayer?.let { player ->
            if (episodes.isEmpty()) {
                safely(TAG, "player page") { app.get(player, referer = "$site/", timeout = 30L).text }
                    ?.let { Hd4uParser.playerEpisodes(it, season) }.orEmpty()
                    .forEach { episodes[it] = ArrayList() }
            }
            episodes.forEach { (number, files) ->
                if (files.none { Hd4uParser.kind(it.url) == Hd4uParser.Kind.PLAYER }) {
                    files.add(Hd4uFile(Hd4uParser.episodePlayer(player, number)))
                }
            }
        }
        return post.copy(episodes = episodes)
    }

    suspend fun loadLinks(
        links: Hd4uLinks,
        name: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val session = Session(links.title, name, subtitleCallback, callback)
        links.files.distinctBy { it.url }.amap { file ->
            safely(TAG, "link ${Hd4uParser.kind(file.url)}") {
                withTimeoutOrNull(LINK_MS) { session.follow(file.url, file.label, depth = 0) }
            }
        }
        return session.emitted.get() > 0
    }

    /** One `loadLinks` call: a file reached by two routes is resolved once. */
    private class Session(
        private val title: String?,
        private val name: String,
        private val subtitleCallback: (SubtitleFile) -> Unit,
        private val callback: (ExtractorLink) -> Unit,
    ) {
        val emitted = AtomicInteger()
        private val seen = ConcurrentHashMap.newKeySet<String>()

        private fun once(url: String) = seen.add(url)

        suspend fun follow(url: String, label: String?, depth: Int) {
            if (depth > 4 || !once(url)) return
            when (Hd4uParser.kind(url)) {
                Hd4uParser.Kind.REDIRECT -> {
                    val page = app.get(url, referer = "$site/", timeout = 20L).text
                    FourKHDHubParser.redirectTarget(page) { base64Decode(it) }?.let { follow(it, label, depth + 1) }
                }
                Hd4uParser.Kind.HBLINKS -> Hd4uParser.releases(app.get(url, timeout = 20L).document).amap { release ->
                    safely(TAG, "release") { release(release.urls, release.label ?: label) }
                }
                Hd4uParser.Kind.HUBDRIVE -> drive(url)?.let { hubcloud(it, label) }
                Hd4uParser.Kind.HUBCLOUD -> hubcloud(url, label)
                Hd4uParser.Kind.HUBCDN -> hubcdn(url, label)
                Hd4uParser.Kind.VIDHIDE -> vidhide(url)
                Hd4uParser.Kind.VIDARA -> vidara(url)
                Hd4uParser.Kind.PLAYER -> player(url)
                Hd4uParser.Kind.STREAMTAPE -> streamtape(url)
                // Packs are expanded into files by [post]; other hosts have no resolver.
                Hd4uParser.Kind.PACK, Hd4uParser.Kind.OTHER -> Unit
            }
        }

        /** The copies of one file: one HubCloud drive (linked, or behind HubDrive) and the HubCDN download. */
        private suspend fun release(urls: List<String>, label: String?) {
            val cloud = urls.firstOrNull { Hd4uParser.kind(it) == Hd4uParser.Kind.HUBCLOUD }
                ?: urls.filter { Hd4uParser.kind(it) == Hd4uParser.Kind.HUBDRIVE }
                    .firstNotNullOfOrNull { safely(TAG, "HubDrive") { drive(it) } }
            listOf<suspend () -> Unit>(
                { cloud?.takeIf(::once)?.let { hubcloud(it, label) } },
                { urls.firstOrNull { Hd4uParser.kind(it) == Hd4uParser.Kind.HUBCDN }?.takeIf(::once)?.let { hubcdn(it, label) } },
            ).amap { safely(TAG, "copy") { it() } }
        }

        /** HubDrive file page → the HubCloud drive of the same file. */
        private suspend fun drive(url: String): String? =
            FourKHDHubParser.hubdriveTarget(app.get(url, timeout = 20L).document)

        private suspend fun hubcloud(url: String, label: String?) {
            hosts.resolve(url) { host, file, streamable, _ -> add(host, file, streamable, label) }
        }

        private suspend fun hubcdn(url: String, label: String?) {
            val page = app.get(url, timeout = 20L).text
            // Google's copy ignores Range requests: it plays from the start but can't seek.
            Hd4uParser.hubcdnTarget(page) { base64Decode(it) }?.let { add("HubCDN", it, streamable = false, label = label) }
        }

        /** A file from a file host. Download-only files rank as Unknown quality so every stream is picked first. */
        private suspend fun add(host: String, url: String, streamable: Boolean, label: String?) {
            if (!once(url)) return
            val kind = "Download".takeUnless { streamable }
            val source = LinkName.source(name, kind, host = host)
            val height = Hd4uParser.height(label).takeIf { it > 0 }
            val linkName = LinkName.of(
                name, kind, host = host, release = listOf(label, Hd4uParser.releaseBase(title)),
                height = height.takeUnless { streamable }, size = Hd4uParser.size(label),
            )
            emit(newExtractorLink(source, linkName, url, ExtractorLinkType.VIDEO) {
                quality = height?.takeIf { streamable } ?: Qualities.Unknown.value
            })
        }

        /** An HLS stream of a player: quality and audio languages are read from the master playlist. */
        private suspend fun hls(host: String, url: String, headers: Map<String, String>) {
            if (!once(url)) return
            val master = safely(TAG, "$host playlist") { app.get(url, headers = headers, timeout = 15L).takeIf { it.isSuccessful }?.text }
            if (master?.trimStart()?.startsWith("#EXTM3U") != true) {
                Log.i(TAG, "$host gave no playlist")
                return
            }
            val languages = Hd4uParser.masterLanguages(master).ifEmpty { Hd4uParser.releaseBase(title) }
            emit(
                newExtractorLink(LinkName.source(name, host = host), LinkName.of(name, host = host, release = listOf(languages)), url, ExtractorLinkType.M3U8) {
                    this.headers = headers
                    referer = headers["Referer"].orEmpty()
                    quality = Hd4uParser.masterHeight(master).takeIf { it > 0 } ?: Qualities.Unknown.value
                }
            )
        }

        private suspend fun vidhide(url: String) {
            val script = getAndUnpack(app.get(url, referer = "$site/", timeout = 20L).text)
            val (playlist, subtitles) = Hd4uParser.vidhide(script, url)
            if (playlist == null) return
            subtitles.forEach { (language, file) -> subtitleCallback(newSubtitleFile(language, file)) }
            val origin = origin(url)
            hls("VidHide", playlist, mapOf("Referer" to "$origin/", "Origin" to origin, "User-Agent" to USER_AGENT))
        }

        private suspend fun vidara(url: String) {
            val code = URI(url).path.trimEnd('/').substringAfterLast('/')
            val stream = app.post(
                "${origin(url)}/api/stream", json = mapOf("filecode" to code, "device" to "android"), referer = url, timeout = 20L,
            ).parsedSafe<Hd4uVidara>() ?: return
            val playlist = stream.url ?: return
            stream.subtitles.orEmpty().forEach { sub ->
                if (sub.file != null && sub.language != null) subtitleCallback(newSubtitleFile(sub.language, sub.file))
            }
            hls("Vidara", playlist, mapOf("User-Agent" to USER_AGENT))
        }

        /**
         * The site's own player seals its stream address behind obfuscated scripts, so the page runs in a WebView and
         * the first playlist it asks for is taken.
         */
        private suspend fun player(url: String) {
            val request = withTimeoutOrNull(PLAYER_MS) {
                WebViewResolver(interceptUrl = PLAYLIST, userAgent = null, useOkhttp = false, timeout = PLAYER_MS - 2_000L)
                    .resolveUsingWebView(url, referer = "$site/").first
            }
            if (request == null) {
                Log.i(TAG, "Player asked for no playlist")
                return
            }
            // The CDN answers only with the player's own Referer and Origin.
            val origin = origin(request.header("Referer") ?: url)
            val agent = request.header("User-Agent") ?: WebViewResolver.webViewUserAgent ?: USER_AGENT
            hls("HDPlay", request.url.toString(), mapOf("Referer" to "$origin/", "Origin" to origin, "User-Agent" to agent))
        }

        private suspend fun streamtape(url: String) {
            // The site links a mirror domain (`advtpe.com/v/<id>/<name>`) the app's extractor doesn't know.
            val id = URI(url.substringBeforeLast('/')).path.trimEnd('/').substringAfterLast('/')
            if (id.isEmpty()) return
            val found = ArrayList<ExtractorLink>()
            loadExtractor("https://streamtape.com/e/$id", "$site/", subtitleCallback) { found.add(it) }
            found.forEach { emit(it.named(name)) }
        }

        private fun emit(link: ExtractorLink) {
            emitted.incrementAndGet()
            callback(link)
        }

        private fun origin(url: String): String = URI(url).let { "${it.scheme}://${it.host}" }
    }

    /**
     * The HLS master of the site's player: its CDN hides playlists under `/range/` behind any file type (`.css`,
     * `.jpg`), and the first such request is the master.
     */
    private val PLAYLIST = Regex("""^https://[^/?#]+/range/[^?#]+|/master\.m3u8(\?|$)""")
}
