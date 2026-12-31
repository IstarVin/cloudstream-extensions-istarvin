package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities
import com.nropvox.OmniStreamParser.SiteHit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * The sources that are found by searching the site for the title: each matches the TMDB title against the site's
 * hits ([OmniStreamParser.matches]), checks the IMDb or TMDB id where the site's page shows one, then plays the
 * episode through the site's own resolver from `shared/`. What a title resolved to is kept for the session, so the
 * next episode skips the search, and [warm] already looks it up while the title's page is open. The sites rotate
 * their domains, so each search first picks up the current one ([domains]).
 */
internal object OmniStreamSites {
    private const val TAG = "OmniStream"

    /** Posts or pages read per site and title; a show may have one post per season. */
    private const val MAX_PAGES = 3
    private const val CACHE_SIZE = 200
    private const val MKVDRAMA = "https://mkvdrama.net"

    private val cache = ConcurrentHashMap<String, Any>()

    /**
     * Lookups in progress, so playing while [warm] is still at it waits for that one instead of searching again. They
     * run outside the link race, so one that finishes after the race closed is still kept for the next play.
     */
    private val lookups = ConcurrentHashMap<String, Deferred<Any?>>()
    private val lookupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val LOOKUP_MS = 30_000L

    /** StreamPlay's maintained list of these sites' current domains. */
    private const val DOMAINS = "https://raw.githubusercontent.com/phisher98/TVVVV/refs/heads/main/domains.json"
    private const val DOMAINS_TTL_MS = 60 * 60 * 1000L

    private val domainsLock = Mutex()

    @Volatile
    private var domainsRead = 0L

    /**
     * Points the site sources at the domains the list names, at most once an hour; every source waits for the same
     * request. A source keeps its built-in domain when the list can't be read or has no usable entry for it.
     */
    internal suspend fun domains() {
        if (System.currentTimeMillis() - domainsRead < DOMAINS_TTL_MS) return
        domainsLock.withLock {
            if (System.currentTimeMillis() - domainsRead < DOMAINS_TTL_MS) return
            val json = safely(TAG, "domains") { app.get(DOMAINS, timeout = 6L).takeIf { it.isSuccessful }?.text }
            domainsRead = System.currentTimeMillis()
            if (json == null) return
            OmniStreamParser.domain(json, "vegamovies")?.let { VegamoviesSource.site = it }
            OmniStreamParser.domain(json, "moviesmod")?.let { MoviesModSource.site = it }
            OmniStreamParser.domain(json, "4khdhub")?.let { FourKHDHubSource.site = it }
            OmniStreamParser.domain(json, "uhdmovies")?.let { UhdMoviesSource.site = it }
            OmniStreamParser.domain(json, "moviesdrive")?.let { MoviesDriveSource.site = it }
            OmniStreamParser.domain(json, "hdhub4u")?.let { Hd4uSource.site = it }
            Log.i(TAG, "Domains: ${VegamoviesSource.site}, ${MoviesModSource.site}, ${FourKHDHubSource.site}, ${UhdMoviesSource.site}, " +
                "${MoviesDriveSource.site}, ${Hd4uSource.site}")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> cached(key: String, find: suspend () -> T?): T? {
        cache[key]?.let { return it as T }
        val lookup = lookups.computeIfAbsent(key) {
            lookupScope.async {
                try {
                    withTimeoutOrNull(LOOKUP_MS) { safely(TAG, key) { find() } }?.also { value ->
                        if (cache.size > CACHE_SIZE) cache.clear()
                        cache[key] = value
                    }
                } finally {
                    lookups.remove(key)
                }
            }
        }
        return lookup.await() as T?
    }

    /**
     * Started by `load`: the domains and every lookup that doesn't depend on the episode the user picks (a movie, a
     * show with one season, 4KHDHub's whole-show page), so the slow site sources start playing sooner.
     * Sites that are switched off or paused are left alone.
     */
    fun warm(link: OmniLink) {
        lookupScope.launch {
            domains()
            val single = if (!link.series) link else if (link.totalSeasons == 1) link.copy(season = 1) else null
            val asian = link.kind == OmniStreamParser.KIND_ASIAN
            listOfNotNull<Pair<String, suspend () -> Unit>>(
                "4KHDHub" to { fourKHDHubFiles(link) },
                "NetMirror" to { netMirrorTitles(link) },
                // A show's search names the episode, so only the session is readied for it.
                "MkvBase" to { if (link.series) MkvBaseSource.warm() else mkvBaseResults(link) },
                single?.let { "Vegamovies" to { vegamoviesPages(it) } },
                single?.let { "MoviesDrive" to { moviesDriveArchives(it) } },
                single?.let { "MoviesMod" to { moviesModSources(it) } },
                single?.let { "HDHub4u" to { hdHub4uPosts(it) } },
                // The index is the slow part and is shared by every title.
                "UHDMovies" to { if (single != null) uhdMoviesFiles(single) else UhdMoviesSource.index() },
                single?.takeIf { asian }?.let { "KissKH" to { kissKHEpisodes(it) } },
                single?.takeIf { asian }?.let { "GoPlay" to { goPlayTitle(it) } },
                single?.takeIf { asian }?.let { "MkvDrama" to { mkvDramaTitle(it) } },
                // Kept for the whole show, and its Cloudflare check is best passed before the race starts.
                link.takeIf { asian }?.let { "OnlyKDrama" to { onlyKDramaEntries(it) } },
            ).filter { (site, _) -> OmniSettings.isEnabled(site) && !OmniSettings.isPaused(site) }.forEach { (_, lookup) -> launch { lookup() } }
        }
    }

    private val OmniLink.series get() = type == "tv"
    private val OmniLink.names get() = listOfNotNull(title, originalTitle).distinct()

    /** The title's year and, for an episode, the year it aired: sites date later seasons by their own year. */
    private val OmniLink.years get() = listOfNotNull(year, airDate?.take(4)?.toIntOrNull()).distinct()

    private fun OmniLink.key(site: String) = "$site:$type:$id:${season ?: 0}"

    suspend fun netMirror(link: OmniLink, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val titles = netMirrorTitles(link) ?: return
        for (title in titles) {
            val ref = title.copy(season = link.season ?: 0, episode = link.episode ?: 0)
            val found = safely(TAG, "NetMirror player") { NetMirrorSource.loadLinks(ref, "NetMirror", subtitleCallback, callback) }
            if (found == true) return
        }
    }

    /** Cache catalog IDs for the whole title; details and signed media are renewed at play time. */
    private suspend fun netMirrorTitles(link: OmniLink) =
        cached("netmirror:${link.type}:${link.id}") {
            val titles = mutableListOf<NetMirrorParser.TitleRef>()
            for (query in link.names) {
                val hits = NetMirrorSource.search(query).items.mapNotNull { item ->
                    val type = NetMirrorParser.text(item, "media_type")
                    val id = NetMirrorParser.text(item, "id").takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
                        ?: return@mapNotNull null
                    if (type != link.type) return@mapNotNull null
                    // Series can be dated by their final season (Breaking Bad is listed as 2013).
                    val year = if (link.series) null else NetMirrorParser.year(NetMirrorParser.text(item, "release_date"))
                    SiteHit(NetMirrorParser.TitleRef(type, id), NetMirrorParser.cleanTitle(NetMirrorParser.text(item, "title")), year,
                        series = type == "tv")
                }
                val refs = OmniStreamParser.matches(hits, link.names, link.years, null, link.series, null)
                for (ref in refs.distinct().take(MAX_PAGES)) {
                    val item = safely(TAG, "NetMirror title") { NetMirrorSource.details(ref) } ?: continue
                    val tmdb = NetMirrorParser.text(item, "tm_id").toIntOrNull()?.takeIf { it > 0 }
                    if (tmdb != null && tmdb != link.id) continue
                    titles.add(ref)
                }
                if (titles.isNotEmpty()) break
            }
            titles.distinct().ifEmpty { null }
        }

    suspend fun vegamovies(link: OmniLink, name: String, callback: (ExtractorLink) -> Unit) {
        val pages = vegamoviesPages(link) ?: return
        VegamoviesSource.loadLinks(VgLink(pages, link.episode.takeIf { link.series }), name, callback)
    }

    private suspend fun vegamoviesPages(link: OmniLink) =
        cached(link.key("vegamovies")) {
            domains()
            val hits = VegamoviesSource.search(link.title)?.hits.orEmpty().mapNotNull { hit ->
                val doc = hit.document ?: return@mapNotNull null
                val raw = doc.title ?: return@mapNotNull null
                val permalink = doc.permalink ?: return@mapNotNull null
                SiteHit(VegamoviesSource.site + permalink, VegamoviesParser.cleanTitle(raw), VegamoviesParser.year(raw),
                    doc.imdbId, VegamoviesParser.isSeries(raw), raw)
            }
            val urls = OmniStreamParser.matches(hits, link.names, link.years, link.imdbId, link.series, link.season)
            urls.take(MAX_PAGES).amap { url -> safely(TAG, "Vegamovies post") { VegamoviesSource.post(url) } }.filterNotNull()
                .filter { post -> link.imdbId == null || post.imdbId == null || post.imdbId.equals(link.imdbId, true) }
                .flatMap { post ->
                    // A heading without a season is the season the post title names, or the only one.
                    val groups = if (!link.series) post.groups else post.groups.filter { group ->
                        (group.season ?: VegamoviesParser.part(post.rawTitle)?.first ?: 1) == link.season
                    }
                    groups.flatMap(VegamoviesSource::pagesOf)
                }.ifEmpty { null }
        }

    /**
     * Instant links are Google's copy, which ignores Range: the player reads the whole file before the first frame.
     * MoviesMod keeps their height when nothing else plays, but here the other sources nearly always have a seekable
     * link, so they rank as Unknown and stay a fallback.
     */
    suspend fun moviesMod(link: OmniLink, name: String, callback: (ExtractorLink) -> Unit) {
        val sources = moviesModSources(link) ?: return
        MoviesModSource.loadLinks(MmLink(sources, link.episode.takeIf { link.series }), name) { found ->
            if (found.source == "$name Instant") found.quality = Qualities.Unknown.value
            callback(found)
        }
    }

    private suspend fun moviesModSources(link: OmniLink) =
        cached(link.key("moviesmod")) {
            domains()
            val doc = MoviesModSource.search(link.title) ?: return@cached null
            val hits = MoviesModParser.cards(doc).map { card ->
                SiteHit(card.url, MoviesModParser.cleanTitle(card.title), MoviesModParser.year(card.title),
                    series = MoviesModParser.isSeries(card.title), label = card.title)
            }
            // Cards carry no id; the post's IMDb link is checked below.
            val urls = OmniStreamParser.matches(hits, link.names, link.years, null, link.series, link.season)
            urls.take(MAX_PAGES).amap { url ->
                safely(TAG, "MoviesMod post") {
                    val post = app.get(url, timeout = 30L).document
                    val imdbId = MoviesModParser.details(post).imdbId
                    if (link.imdbId != null && imdbId != null && !imdbId.equals(link.imdbId, true)) return@safely null
                    MoviesModSource.sources(post).filter { source ->
                        if (link.series) MoviesModParser.isEpisodeList(source.url) && MoviesModParser.season(source.heading) == link.season
                        else !MoviesModParser.isEpisodeList(source.url)
                    }
                }
            }.filterNotNull().flatten().ifEmpty { null }
        }

    suspend fun uhdMovies(link: OmniLink, name: String, callback: (ExtractorLink) -> Unit) {
        val files = uhdMoviesFiles(link) ?: return
        val wanted = if (link.series) files.filter { it.season == link.season && it.episode == link.episode } else files
        if (wanted.isNotEmpty()) UhdMoviesSource.loadLinks(UhdMoviesParser.pick(wanted.map { it.file }), name, callback)
    }

    /**
     * A season's or movie's files. Posts carry no ids, so they are matched by name and year in the sitemap index; a
     * movie is also looked for inside collection posts named after it or its first film.
     */
    private suspend fun uhdMoviesFiles(link: OmniLink) =
        cached(link.key("uhdmovies")) {
            domains()
            val index = UhdMoviesSource.index()
            val hits = index.filterNot { it.collection }
                .map { SiteHit(it.url, it.title, it.year, series = it.series, label = it.label) }
            val urls = OmniStreamParser.matches(hits, link.names, link.years, null, link.series, link.season)
            val collections = if (link.series) emptyList() else {
                val wanted = link.names.map(OmniStreamParser::normalizeTitle)
                index.filter { entry ->
                    val title = OmniStreamParser.normalizeTitle(entry.title)
                    entry.collection && title.isNotEmpty() && wanted.any { it.startsWith(title) }
                }.map { it.url }
            }
            (urls.take(MAX_PAGES) + collections.take(MAX_PAGES)).amap { url ->
                safely(TAG, "UHDMovies post") {
                    val post = UhdMoviesSource.post(url) ?: return@safely null
                    when {
                        link.series -> post.releases.filter { it.season == link.season }
                        post.collection -> post.releases.filter { release ->
                            release.movie?.let { OmniStreamParser.sameTitle(it, link.names) } == true &&
                                OmniStreamParser.yearMatches(release.year, link.years)
                        }
                        else -> post.releases
                    }
                }
            }.filterNotNull().flatten().distinctBy { it.file.url }.ifEmpty { null }
        }

    suspend fun fourKHDHub(link: OmniLink, name: String, callback: (ExtractorLink) -> Unit) {
        val files = fourKHDHubFiles(link) ?: return
        val wanted = if (link.series) files.filter { it.season == link.season && it.episode == link.episode } else files
        if (wanted.isNotEmpty()) FourKHDHubSource.loadLinks(FkLink(wanted.map { it.file }), name, callback)
    }

    /** A series page lists every season, so the whole show is kept, not one season. */
    private suspend fun fourKHDHubFiles(link: OmniLink) =
        cached("4khdhub:${link.type}:${link.id}") {
            domains()
            val (cards, _) = FourKHDHubSource.search(link.title)
            val hits = cards.map { SiteHit(it.url, it.title, it.year, series = it.series) }
            val urls = OmniStreamParser.matches(hits, link.names, link.years, null, link.series, null)
            urls.take(MAX_PAGES).amap { url ->
                safely(TAG, "4KHDHub page") {
                    val response = app.get(url, timeout = 30L)
                    val doc = response.document
                    if (link.series) return@safely FourKHDHubParser.episodes(doc)
                    // Movie pages name their TMDB id in the player script.
                    val tmdbId = FourKHDHubParser.tmdbId(response.text)
                    if (tmdbId != null && tmdbId != link.id) return@safely null
                    FourKHDHubParser.movieFiles(doc).map { FkEpisode(0, 0, it) }
                }
            }.filterNotNull().flatten().ifEmpty { null }
        }

    suspend fun moviesDrive(link: OmniLink, name: String, callback: (ExtractorLink) -> Unit) {
        val archives = moviesDriveArchives(link) ?: return
        MoviesDriveSource.loadLinks(archives, link.episode.takeIf { link.series }, name, callback)
    }

    /** Older posts carry no IMDb id in the search index, so those are matched by name and year. */
    private suspend fun moviesDriveArchives(link: OmniLink) =
        cached(link.key("moviesdrive")) {
            domains()
            val hits = MoviesDriveSource.search(link.title)?.hits.orEmpty().mapNotNull { hit ->
                val doc = hit.document ?: return@mapNotNull null
                val raw = doc.title ?: return@mapNotNull null
                val permalink = doc.permalink?.takeIf { it.startsWith("/") } ?: return@mapNotNull null
                SiteHit(MoviesDriveSource.site + permalink to raw, VegamoviesParser.cleanTitle(raw), VegamoviesParser.year(raw),
                    doc.imdbId, VegamoviesParser.isSeries(raw), raw)
            }
            val posts = OmniStreamParser.matches(hits, link.names, link.years, link.imdbId, link.series, link.season)
            posts.take(MAX_PAGES).amap { (url, raw) ->
                safely(TAG, "MoviesDrive post") {
                    val archives = MoviesDriveSource.archives(url)
                    // A heading without a season is the season the post title names, or the only one.
                    if (!link.series) archives
                    else archives.filter { (it.season ?: VegamoviesParser.part(raw)?.first ?: 1) == link.season }
                }
            }.filterNotNull().flatten().distinctBy { it.url }.ifEmpty { null }
        }

    suspend fun hdHub4u(link: OmniLink, name: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val posts = hdHub4uPosts(link) ?: return
        // Two posts of one season share its player page, which is resolved once.
        val seen = HashSet<String>()
        posts.map { post ->
            val files = if (link.series) post.episodes[link.episode].orEmpty() else post.files
            post.raw to files.filter { seen.add(it.url) }
        }.filter { it.second.isNotEmpty() }.amap { (title, files) ->
            safely(TAG, "HDHub4u links") { Hd4uSource.loadLinks(Hd4uLinks(title, files), name, subtitleCallback, callback) }
        }
    }

    /**
     * A movie's or a season's posts. The search index knows the IMDb id of most; posts without one are matched by
     * name and year.
     */
    private suspend fun hdHub4uPosts(link: OmniLink) =
        cached(link.key("hdhub4u")) {
            domains()
            val byId = link.imdbId?.let { Hd4uSource.search(null, imdbId = it).first }.orEmpty()
            val cards = byId.ifEmpty { Hd4uSource.search(link.title).first }
            val hits = cards.map { SiteHit(it.path, it.name, it.year, it.imdbId, it.series, it.raw) }
            val paths = OmniStreamParser.matches(hits, link.names, link.years, link.imdbId, link.series, link.season)
            paths.take(MAX_PAGES).amap { path -> safely(TAG, "HDHub4u post") { Hd4uSource.post(path) } }.filterNotNull()
                .filter { post -> link.imdbId == null || post.imdbId == null || post.imdbId.equals(link.imdbId, true) }
                .filter { post -> !link.series || (post.season ?: 1) == link.season }
                .ifEmpty { null }
        }

    suspend fun mkvBase(link: OmniLink, name: String, callback: (ExtractorLink) -> Unit) {
        val results = mkvBaseResults(link) ?: return
        MkvBaseSource.loadLinks(results, name, callback)
    }

    /**
     * The site's full-text search needs every word: a movie is asked with its year (results stop at 50), an episode
     * by both of its release spellings (`S02E04`, and `S01 E03` under the season's name).
     */
    private suspend fun mkvBaseResults(link: OmniLink) =
        cached("${link.key("mkvbase")}:${link.episode ?: 0}") {
            val title = MkvBaseParser.query(link.title)
            val queries = if (link.series) listOf("$title S%02dE%02d".format(link.season, link.episode), "$title S%02d".format(link.season))
            else listOfNotNull(link.year?.let { "$title $it" }, title)
            val season = link.season.takeIf { link.series }
            val episode = link.episode.takeIf { link.series }
            var found = emptyList<MkvBaseResult>()
            for (query in queries) {
                found = (found + MkvBaseParser.matches(MkvBaseSource.search(query), link.names, link.years, season, episode)).distinctBy { it.url }
                // A movie's year query is the narrower one; the bare title is only asked when it found nothing.
                if (!link.series && found.isNotEmpty()) break
            }
            found.ifEmpty { null }
        }

    suspend fun kissKH(link: OmniLink, name: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val episodes = kissKHEpisodes(link) ?: return
        val episodeId = (if (link.series) episodes[link.episode] else episodes[1] ?: episodes.values.singleOrNull()) ?: return
        KissKHSource.loadEpisode(episodeId, name, subtitleCallback, callback)
    }

    private suspend fun kissKHEpisodes(link: OmniLink) =
        cached(link.key("kisskh")) {
            val hits = KissKHSource.search(link.title).mapNotNull { card ->
                val id = card.id ?: return@mapNotNull null
                val (title, year) = OmniStreamParser.splitYear(card.title ?: return@mapNotNull null)
                SiteHit(id, title, year)
            }
            val names = OmniStreamParser.seasonNames(link.names, link.season.takeIf { link.series })
            OmniStreamParser.matches(hits, names, link.years, null, link.series, null).take(MAX_PAGES)
                .firstNotNullOfOrNull { id ->
                    val drama = safely(TAG, "KissKH drama") { KissKHSource.drama(id) } ?: return@firstNotNullOfOrNull null
                    if ((drama.type == "Movie") == link.series) return@firstNotNullOfOrNull null
                    // KissKH names most shows without a year and dates them by when it added them, never before they
                    // aired: a date well before the title's year is an older show of the same name.
                    val added = drama.releaseDate?.take(4)?.toIntOrNull()
                    if (added != null && link.years.isNotEmpty() && added < link.years.min() - 1) return@firstNotNullOfOrNull null
                    drama.episodes.mapNotNull { episode ->
                        val number = episode.number?.takeIf { it % 1.0 == 0.0 }?.toInt() ?: return@mapNotNull null
                        episode.id?.let { number to it }
                    }.toMap().ifEmpty { null }
                }
        }

    /** [source] is OmniStream's API name: GoPlay's single-use URLs are renewed by its video interceptor. */
    suspend fun goPlay(link: OmniLink, source: String, name: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val title = goPlayTitle(link) ?: return
        val data = (if (link.series) title.episodes[link.episode] else title.url) ?: return
        GoPlaySource.loadLinks(data, source, name, subtitleCallback, callback)
    }

    private suspend fun goPlayTitle(link: OmniLink) =
        cached(link.key("goplay")) {
            val hits = GoPlaySource.search(link.title).map { SiteHit(it.url, GoPlaySource.stripOriginalTitle(it.title), null) }
            val names = OmniStreamParser.seasonNames(link.names, link.season.takeIf { link.series })
            OmniStreamParser.matches(hits, names, link.years, null, link.series, null).take(MAX_PAGES)
                .firstNotNullOfOrNull { url ->
                    val page = safely(TAG, "GoPlay title") { GoPlaySource.title(url) } ?: return@firstNotNullOfOrNull null
                    // GoPlay puts the original name after the English one; where both sides have it, it must agree.
                    val original = page.originalTitle
                    val sameOriginal = original == null || link.originalTitle == null ||
                        OmniStreamParser.sameTitle(original, listOf(link.originalTitle))
                    page.takeIf { it.isMovie != link.series && sameOriginal }
                }
        }

    suspend fun onlyKDrama(link: OmniLink, name: String, callback: (ExtractorLink) -> Unit) {
        val entries = onlyKDramaEntries(link) ?: return
        val wanted = if (link.series) entries.filter { it.season == link.season && it.episode == link.episode } else entries
        if (wanted.isNotEmpty()) OnlyKDramaSource.loadLinks(OkLinks(wanted.map { it.file }.distinctBy { it.url }), name, callback)
    }

    /**
     * Every episode file of the posts that are this title, for the whole show: the site posts the original and each
     * dubbed version separately, and every request crosses its Cloudflare check, so it is searched once per title.
     * Posts name their TMDB id.
     */
    private suspend fun onlyKDramaEntries(link: OmniLink) =
        cached("onlykdrama:${link.type}:${link.id}") {
            val doc = OnlyKDramaSource.search(link.title) ?: return@cached null
            val hits = OnlyKDramaParser.cards(doc, OnlyKDramaSource.home).map { card ->
                SiteHit(card.url, OnlyKDramaParser.cleanTitle(card.title), card.year, series = !card.movie, label = card.title)
            }
            val urls = OmniStreamParser.matches(hits, link.names, link.years, null, link.series, null)
            urls.take(MAX_PAGES).amap { url ->
                safely(TAG, "OnlyKDrama post") {
                    val post = OnlyKDramaSource.post(url)
                    val tmdbId = OnlyKDramaParser.tmdbId(post)
                    if (tmdbId != null && tmdbId != link.id) return@safely null
                    // Season packs carry neither number and are left out; a movie's files carry no episode.
                    OnlyKDramaParser.entries(post).filter { (it.episode != null) == link.series }
                }
            }.filterNotNull().flatten().ifEmpty { null }
        }

    /** MkvDrama's page for the title; the season's own page when the site lists seasons as separate titles. */
    suspend fun mkvDrama(link: OmniLink, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val page = mkvDramaTitle(link) ?: return
        val target = MkvEpisodeData(page, link.episode.takeIf { link.series })
        safely(TAG, "MkvDrama links") { MkvDramaLinks(MkvDramaCache(), target, OmniSettings.pixeldrainKey, subtitleCallback, callback).play() }
    }

    private suspend fun mkvDramaTitle(link: OmniLink) =
        cached(link.key("mkvdrama")) {
            val session = MkvDramaSession()
            val query = URLEncoder.encode(link.title.trim(), "UTF-8")
            val response = session.get("$MKVDRAMA/search?q=$query&page=1")
            val hits = MkvDramaParser.catalog(response.text, response.url).items.map { card ->
                SiteHit(card.url, card.title, null, series = !card.movie)
            }
            val names = OmniStreamParser.seasonNames(link.names, link.season.takeIf { link.series })
            OmniStreamParser.matches(hits, names, link.years, null, link.series, null).take(MAX_PAGES).firstNotNullOfOrNull { url ->
                safely(TAG, "MkvDrama title") {
                    val canonical = URI(MKVDRAMA).resolve(URI(url).path).toString()
                    val page = session.get(canonical)
                    val details = MkvDramaParser.details(page.text, page.url)
                    canonical.takeIf { details.movie != link.series && OmniStreamParser.yearMatches(details.year, link.years) }
                }
            }
        }
}
