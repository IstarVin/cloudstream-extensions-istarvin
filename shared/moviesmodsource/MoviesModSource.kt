package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.nicehttp.NiceResponse
import okhttp3.ConnectionPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.Request
import org.jsoup.nodes.Document
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * MoviesMod's search and stream resolver: modpro.blog link pages, then a SafeLink ad gate, then DriveSeed, which hosts
 * each file on R2 and behind a Google "Instant" mirror. Shared by the MoviesMod and OmniStream plugins; UHDMovies uses
 * the same gate and file host, so it resolves through [resolveGate] too.
 */
object MoviesModSource {
    // The site rotates its domain (.tw, .fi, .free and now .ceo, each redirecting to the next); the modpro, gate and
    // DriveSeed hosts are always read from the page links.
    const val SITE = "https://moviesmod.ceo"

    /** Where search goes: [SITE], unless a plugin learned the current domain at runtime. */
    @Volatile
    var site = SITE
    private const val TAG = "MoviesMod"
    private const val PROBE_TTL_MS = 10 * 60 * 1000L
    private const val HOP_ATTEMPTS = 3
    private const val SOLVE_RETRY_MS = 30_000L

    // Search and the gate's last hop can be Cloudflare-challenged; only a challenged request goes to the solver.
    private val cloudflare by lazy { CloudflareKiller() }
    private val solveLock = Mutex()
    private val solvedSlots = Semaphore(2)
    private val solveFailed = ConcurrentHashMap<String, Long>()

    /** One page of `/search/<q>/`, or null past the last page (a 404). Throws when the site refuses the search. */
    suspend fun search(query: String, page: Int = 1): Document? {
        val q = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        val url = if (page <= 1) "$site/search/$q/" else "$site/search/$q/page/$page/"
        val res = pastChallenge { app.get(url, interceptor = it, timeout = 60L) }
        if (res.code == 404) return null
        if (!res.isSuccessful) {
            Log.w(TAG, "search: HTTP ${res.code} from $url")
            throw ErrorLoadingException("MoviesMod refused the search (HTTP ${res.code})")
        }
        return res.document
    }

    /**
     * [request] as is, and again through CloudflareKiller if that was challenged. The first solve of a host runs alone
     * and the rest share its cookie two at a time: five requests inside the interceptor deadlock OkHttp.
     */
    private suspend fun pastChallenge(request: suspend (Interceptor?) -> NiceResponse): NiceResponse {
        val plain = request(null)
        if (!challenged(plain)) return plain
        val host = plain.okhttpResponse.request.url.host
        var refused: Map<String, String>? = null
        repeat(2) {
            solveLock.withLock {
                val saved = cloudflare.savedCookies[host]
                // CloudflareKiller replays a saved cookie without checking it, so a refused one is dropped here, unless
                // another request has replaced it since.
                if (saved == null || saved == refused) {
                    // Don't open a WebView for every queued gate right after one failed.
                    if (System.currentTimeMillis() - (solveFailed[host] ?: 0L) < SOLVE_RETRY_MS) return plain
                    cloudflare.savedCookies.remove(host)
                    return solve(host, request)
                }
                refused = saved
            }
            val replayed = solvedSlots.withPermit { request(cloudflare) }
            if (!challenged(replayed)) return replayed
        }
        return plain
    }

    /** [request] through a fresh solve; one that fails or throws holds off the next for [SOLVE_RETRY_MS]. */
    private suspend fun solve(host: String, request: suspend (Interceptor?) -> NiceResponse): NiceResponse {
        try {
            val solved = request(cloudflare)
            if (challenged(solved)) solveFailed[host] = System.currentTimeMillis()
            return solved
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            solveFailed[host] = System.currentTimeMillis()
            throw e
        }
    }

    private fun challenged(response: NiceResponse) = response.headers["cf-mitigated"] == "challenge"

    /** The quality pages of a post, batch zips left out. */
    fun sources(doc: Document): List<MmSource> = MoviesModParser.groups(doc).flatMap { group ->
        group.buttons.filterNot { MoviesModParser.isBatch(it.label) }.map { MmSource(group.heading, it.url) }
    }

    suspend fun loadLinks(link: MmLink, name: String, callback: (ExtractorLink) -> Unit): Boolean {
        val emitted = Collections.synchronizedSet(HashSet<String>())
        val emit: (ExtractorLink) -> Unit = { if (emitted.add(it.url)) callback(it) }
        link.sources.amap { source ->
            safely("source ${source.heading}") {
                val doc = page(source.url).document
                if (link.episode != null) {
                    val gate = MoviesModParser.episodes(doc).firstOrNull { it.first == link.episode }?.second ?: return@safely
                    resolveGate(name, MmSource(source.heading, gate), emit)
                } else {
                    // A movie's links page offers several servers that usually end at the same file; stop at the first that plays.
                    for (server in MoviesModParser.servers(doc)) {
                        if (resolveGate(name, MmSource(source.heading, server), emit)) break
                    }
                }
            }
        }
        return emitted.isNotEmpty()
    }

    /** A modpro.blog page. Those hosts answer 429 with a Retry-After of ~9 s to bursts, so wait it out a few times. */
    suspend fun page(url: String): NiceResponse {
        repeat(3) {
            val res = app.get(url, timeout = 30L)
            if (res.code != 429) return res
            val wait = res.headers["retry-after"]?.toLongOrNull()?.coerceIn(1L, 10L) ?: 5L
            Log.i(TAG, "429 from $url, retrying in ${wait}s")
            delay(wait * 1000)
        }
        return app.get(url, timeout = 30L)
    }

    /**
     * Gate → DriveSeed file page → its mirrors. Cloud (R2) and Direct (Cloudflare Worker) honour Range and seek;
     * Instant (Google) does not, so the player has to read the whole MKV before the first frame. True when anything
     * was emitted. [size] names the file's when the heading doesn't; [direct] turns the `/wfile/` page into its link.
     */
    suspend fun resolveGate(
        name: String,
        source: MmSource,
        emit: (ExtractorLink) -> Unit,
        size: String? = null,
        direct: suspend (String) -> String? = ::directLink,
    ): Boolean {
        val target = bypass(source.url) ?: return false
        val origin = originOf(target)
        // DriveSeed's /r?key= page only redirects to /file/<code> with a relative location.replace.
        val first = hop(target)
        val filePage = (MoviesModParser.redirect(first.body) ?: first.location)?.let { hop(absolute(origin, it)) } ?: first
        val file = MoviesModParser.driveFile(MoviesModParser.body(filePage.body, filePage.url))
        val height = MoviesModParser.quality(file.name ?: source.heading).takeIf { it > 0 }
            ?: MoviesModParser.quality(source.heading).takeIf { it > 0 }
        suspend fun link(sourceName: String, server: String, url: String, quality: Int?) = emit(newExtractorLink(
            sourceName, LinkName.of(name, server, host = "Driveseed", release = listOf(source.heading, file.name), size = size,
                height = height.takeIf { quality == null }), url, ExtractorLinkType.VIDEO
        ) { this.quality = quality ?: Qualities.Unknown.value })

        val cloud = file.cloud?.takeIf { hostReachable(it) }
        cloud?.let { link(LinkName.source(name, "Cloud", host = "Driveseed"), "Cloud", it, height) }
        val worker = file.direct?.let { direct(it) }
        worker?.let { link(LinkName.source(name, "CF", host = "Driveseed"), "CF", it, height) }
        // Two redirectors lead to Google's copy, whose URLs die within a minute: the link is a loopback URL that asks
        // them again on every request (see [MoviesModLocalServer]). Asking once here only tells whether the file is there.
        val live = listOfNotNull(file.instant, file.instantV2).filter { redirector ->
            safely("instant ${file.name}") { hop(redirector).location?.let { MoviesModParser.instantTarget(it).startsWith("http") } } == true
        }
        val instant = live.takeIf { it.isNotEmpty() }?.let { MoviesModLocalServer.publish(it) }
        // Next to a seekable link Instant ranks as Unknown so the seekable one is picked; alone it keeps its height so
        // the best quality plays.
        instant?.let { link("$name Instant", "Instant(Download)", it, if (cloud == null && worker == null) height else null) }

        val any = cloud != null || worker != null || instant != null
        if (!any) Log.w(TAG, "No playable mirror on ${filePage.url} (${file.name}): cloud=${file.cloud != null} direct=${file.direct != null} instant=${file.instant != null}/${file.instantV2 != null}")
        return any
    }

    /**
     * The first worker link of `/wfile/<code>?type=1` that serves the file. The page lists up to three, and each
     * answers 206, 301, 403 or 500 on its own.
     */
    private suspend fun directLink(wfile: String): String? = safely("direct $wfile") {
        val page = hop("$wfile?type=1")
        MoviesModParser.workerLinks(MoviesModParser.body(page.body, page.url)).firstOrNull { rangeStatus(it) == 206 }
    }

    /**
     * The SafeLink gate: GET the sid page, POST its landing form, POST the step form, then GET `?lp_go=<token>` with
     * cookie `<token>=<_lp_http2>`; the answer `location.replace`s to the file host. Returns that target URL.
     * The page's own button URL is used where it has one: it carries an ad parameter without which Cloudflare
     * challenges the request.
     */
    private suspend fun bypass(url: String): String? {
        val origin = originOf(url)
        val landing = MoviesModParser.gateForm(app.get(url, timeout = 30L).document) ?: return null
        val step = MoviesModParser.gateForm(app.post(landing.action, data = landing.fields, timeout = 30L).document) ?: return null
        val page = app.post(step.action, data = step.fields, timeout = 30L).text
        val (key, token) = MoviesModParser.goToken(page) ?: return null
        val http2 = MoviesModParser.http2(step) ?: return null
        val button = MoviesModParser.goButton(page)?.takeIf { it.startsWith("$origin/") } ?: "$origin/?$key=$token"
        val go = pastChallenge {
            app.get(button, cookies = mapOf(token to http2), allowRedirects = false, interceptor = it, timeout = 60L)
        }
        if (challenged(go)) Log.w(TAG, "gate $origin: HTTP ${go.code}, Cloudflare challenge not passed")
        // CloudflareKiller's replay follows redirects, so it may already be at the file host.
        val landed = go.okhttpResponse.request.url
        if (landed.host != URI(origin).host) return landed.toString()
        return go.headers["location"] ?: MoviesModParser.redirect(go.text)
    }

    /**
     * Some ISPs block `*.r2.dev`: the connection hangs until the player times out a minute later. One probe per host
     * decides whether its links are worth emitting; the answer is kept for a few minutes.
     */
    private suspend fun hostReachable(url: String): Boolean {
        val host = URI(url).host ?: return false
        // Every quality probes the same host at once; the first one decides and the rest read its answer.
        return probeLock.withLock {
            probes[host]?.takeIf { System.currentTimeMillis() - it.second < PROBE_TTL_MS }?.let { return@withLock it.first }
            val code = rangeStatus(url)
            val ok = code != null && code in 200..299
            if (!ok) Log.w(TAG, "$host unreachable (${code ?: "timeout"}); skipping its links")
            probes[host] = ok to System.currentTimeMillis()
            ok
        }
    }

    /**
     * Status of a one-byte Range request, or null if the host doesn't answer within a few seconds. NiceHttp's timeout
     * doesn't cover OkHttp's 30 s connect, so this uses its own short-timeout client, and the response is closed
     * unread so a host that ignores Range doesn't stream the whole file.
     */
    private suspend fun rangeStatus(url: String): Int? = withContext(Dispatchers.IO) {
        runCatching {
            probeClient.newCall(Request.Builder().url(url).header("Range", "bytes=0-0").build()).execute().use { it.code }
        }.getOrNull()
    }

    private val probeClient by lazy {
        app.baseClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    private class Hop(val url: String, val code: Int, val location: String?, val body: String)

    /**
     * One DriveSeed or redirector request. On the test phone `app.get` to driveseed.org sometimes sat out its whole
     * timeout through the app's pooled client while the same request answers in under a second otherwise, so these
     * hops use their own unpooled client with a short timeout and try again on a fresh connection.
     */
    private suspend fun hop(url: String): Hop = withContext(Dispatchers.IO) {
        var last: IOException? = null
        repeat(HOP_ATTEMPTS) { attempt ->
            try {
                return@withContext hopClient.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use {
                    Hop(url, it.code, it.header("location"), it.body.string().orEmpty())
                }
            } catch (e: IOException) {
                last = e
                Log.w(TAG, "hop ${URI(url).host} attempt ${attempt + 1} failed: ${e.message}")
            }
        }
        throw last ?: IOException("hop $url failed")
    }

    /** Short-timeout, unpooled and without redirects; also what [MoviesModLocalServer] asks the Instant redirectors with. */
    val hopClient by lazy {
        app.baseClient.newBuilder()
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    /** For the file itself: [hopClient] without its 8 s call limit, and following redirects. */
    val streamClient by lazy {
        hopClient.newBuilder().followRedirects(true).followSslRedirects(true).callTimeout(0, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    private fun originOf(url: String) = URI(url).let { "${it.scheme}://${it.host}" }

    private fun absolute(origin: String, path: String) = if (path.startsWith("http")) path else "$origin/${path.trimStart('/')}"

    suspend fun <T> safely(label: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "$label failed: ${e.message}")
        null
    }

    private val probes = ConcurrentHashMap<String, Pair<Boolean, Long>>()
    private val probeLock = Mutex()
}
