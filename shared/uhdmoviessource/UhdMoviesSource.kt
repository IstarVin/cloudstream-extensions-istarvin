package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jsoup.nodes.Document
import java.util.Collections

/**
 * UHDMovies' post index and stream resolver, shared by the UHDMovies and OmniStream plugins. Its buttons lead through
 * the same SafeLink gate to the same DriveSeed file host as MoviesMod's, so [MoviesModSource] resolves them.
 */
object UhdMoviesSource {
    const val SITE = "https://uhdmovies.forum"

    /** Where posts are read: [SITE], unless a plugin learned the current domain at runtime. */
    @Volatile
    var site = SITE
    private const val TAG = "UHDMovies"
    private const val INDEX_TTL_MS = 30 * 60 * 1000L
    private const val PARTIAL_TTL_MS = 2 * 60 * 1000L
    private const val PARALLEL_FILES = 4
    private const val RESOLVE_MS = 45_000L

    private val indexLock = Mutex()

    @Volatile
    private var entries: List<UhdEntry> = emptyList()

    @Volatile
    private var fresh = 0L

    suspend fun page(url: String): Document {
        val res = app.get(UhdMoviesParser.onSite(url, site), timeout = 30L)
        // Past the last page of a category the site answers 404 with no cards.
        if (!res.isSuccessful && res.code != 404) throw ErrorLoadingException("UHDMovies: HTTP ${res.code} from $url")
        return res.document
    }

    /**
     * Every post, from the sitemaps (about 220 KB gzipped), kept for half an hour. The site's own search is behind a
     * Cloudflare challenge; the sitemaps are not.
     */
    suspend fun index(): List<UhdEntry> = indexLock.withLock {
        if (System.currentTimeMillis() < fresh) return@withLock entries
        val sitemaps = UhdMoviesParser.postSitemaps(app.get("$site/sitemap_index.xml", timeout = 30L).text)
        val read = coroutineScope {
            sitemaps.map { url ->
                async(Dispatchers.IO) {
                    MoviesModSource.safely("sitemap $url") {
                        UhdMoviesParser.sitemapEntries(app.get(url, timeout = 30L).text).ifEmpty { null }
                    }
                }
            }.awaitAll()
        }
        val found = read.filterNotNull().flatten()
        if (found.isEmpty()) {
            if (entries.isEmpty()) throw ErrorLoadingException("UHDMovies' sitemaps could not be read")
            return@withLock entries
        }
        Log.i(TAG, "index: ${found.size} posts from ${read.count { it != null }}/${sitemaps.size} sitemaps")
        entries = found
        fresh = System.currentTimeMillis() + if (read.all { it != null }) INDEX_TTL_MS else PARTIAL_TTL_MS
        found
    }

    suspend fun post(url: String): UhdPost? = UhdMoviesParser.post(page(url))

    /**
     * Resolves [files] a few at a time, smallest first, and gives up on the rest after [RESOLVE_MS] so playback isn't
     * held up. Many files have no mirror left on DriveSeed; those emit nothing.
     */
    suspend fun loadLinks(files: List<UhdFile>, name: String, callback: (ExtractorLink) -> Unit): Boolean {
        val emitted = Collections.synchronizedSet(HashSet<String>())
        val emit: (ExtractorLink) -> Unit = { if (emitted.add(it.url)) callback(it) }
        val slots = Semaphore(PARALLEL_FILES)
        val done = withTimeoutOrNull(RESOLVE_MS) {
            coroutineScope {
                UhdMoviesParser.bySize(files).map { file ->
                    async(Dispatchers.IO) {
                        slots.withPermit {
                            MoviesModSource.safely("file ${file.release}") {
                                MoviesModSource.resolveGate(name, MmSource(file.release, file.url), emit, UhdMoviesParser.label(file)) { wfile ->
                                    withContext(Dispatchers.IO) { UhdMoviesLocalServer.publish(wfile) }
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        if (done == null) Log.w(TAG, "${files.size} files: stopped after ${RESOLVE_MS / 1000}s with ${emitted.size} links")
        else Log.i(TAG, "${files.size} files gave ${emitted.size} links")
        return emitted.isNotEmpty()
    }
}
