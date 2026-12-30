package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Credentials
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** One stream source: emits whatever it finds through the two callbacks. */
typealias OmniSource = suspend (subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) -> Unit

/**
 * Runs every source at once on the IO pool and returns as soon as the answer is good enough: every source done, or
 * enough working links for [OmniStreamParser.grace] (an HD one with backups, or anything after its soft deadline)
 * plus that grace, and never later than [TOTAL_MS]. The player only starts once loadLinks returns, so one slow source
 * must not hold it. Each link is probed before it is passed on, so the count only includes links that answer; links
 * that are proven dead (HTTP error, not a playlist, DRM) are dropped, except those of [OmniLinkFilter.staysListed].
 * Single-use links (GoPlay) can't be probed without spending them, so they pass unchecked, and so do links whose
 * probe is still running when the race closes.
 *
 * Sources run in a detached scope, so a source stuck in blocking I/O can't delay the return; whatever it emits
 * after the race closed is ignored.
 */
internal class OmniLinkRace(
    private val tag: String,
    private val subtitleCallback: (SubtitleFile) -> Unit,
    private val callback: (ExtractorLink) -> Unit,
) {
    private val closed = AtomicBoolean(false)
    private val links = ConcurrentHashMap.newKeySet<String>()
    private val subtitles = ConcurrentHashMap.newKeySet<String>()
    private val goodLinks = AtomicInteger()
    private val bestQuality = AtomicInteger()
    private val goodSources = ConcurrentHashMap.newKeySet<String>()
    private val dropped = AtomicInteger()
    private val hidden = AtomicInteger()
    private val filters = OmniSettings.filters
    // Links whose probe has not answered yet, by URL. A probe that never answers counts as alive, so whatever is
    // still here when the race closes is passed on unchecked; [pending] is also the lock between the two.
    private val pending = HashMap<String, ExtractorLink>()
    // Links that failed the probe but stay listed ([OmniLinkFilter.staysListed]); passed on last. Guarded by [pending].
    private val listedDead = ArrayList<ExtractorLink>()
    private val changed = Channel<Unit>(Channel.CONFLATED)

    /** What one source did; read for the summary line, also for sources still running when the race closed. */
    private class SourceStat(val label: String) {
        val emitted = AtomicInteger()
        val subtitles = AtomicInteger()
        @Volatile var first: Long? = null
        @Volatile var status = "running"
        @Volatile var ms: Long? = null
    }

    /**
     * Runs those of [all] the user has left on ([OmniSettings.isEnabled]) and that aren't paused ([OmniHealth]). Links of the sources named in [unprobed]
     * count without a probe: their URLs are single-use.
     */
    suspend fun run(all: List<Pair<String, OmniSource>>, unprobed: Set<String> = emptySet()): Boolean {
        val (enabled, off) = all.partition { (label, _) -> OmniSettings.isEnabled(label) }
        if (off.isNotEmpty()) Log.i(tag, "Switched off: ${off.joinToString { it.first }}")
        val (paused, running) = enabled.partition { (label, _) -> OmniSettings.isPaused(label) }
        if (paused.isNotEmpty()) Log.i(tag, "Paused after failing: ${paused.joinToString { it.first }}")
        // With nothing else left to ask, a paused source is still worth a try.
        val sources = running.ifEmpty { enabled }
        val started = System.currentTimeMillis()
        val minMs = OmniSettings.minWaitMs
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var finish = "all done"
        val stats = sources.map { (label, _) -> SourceStat(label) }
        try {
            val probes = ConcurrentLinkedQueue<Job>()
            val jobs = sources.mapIndexed { index, (label, source) ->
                scope.launch { runSource(stats[index], source, scope, probes, label !in unprobed) }
            }
            // Probes are only started by sources, so once those are done the queue is complete.
            val done = scope.async { jobs.joinAll(); probes.toList().joinAll() }
            val ended = withTimeoutOrNull(TOTAL_MS) {
                while (!done.isCompleted) {
                    val elapsed = System.currentTimeMillis() - started
                    val grace = OmniStreamParser.grace(goodLinks.get(), goodSources.size, bestQuality.get(), elapsed, minMs)
                    if (grace != null) {
                        finish = "enough"
                        withTimeoutOrNull(grace) { done.await() }
                        break
                    }
                    // Look again on the next working link, or at the soft deadline when the answer changes by itself.
                    val soft = listOf(minMs, OmniStreamParser.SOFT_MS).map { it - elapsed }.firstOrNull { it > 0 } ?: 0L
                    withTimeoutOrNull(if (soft > 0) soft else Long.MAX_VALUE) {
                        select {
                            done.onAwait { }
                            changed.onReceive { }
                        }
                    }
                }
            }
            if (ended == null) finish = "deadline"
        } finally {
            closed.set(true)
            scope.cancel()
        }
        // Slow sources (multi-hop download sites) often emit just before the close; their links still go to the player.
        val (unchecked, dead) = synchronized(pending) { pending.values.toList().also { pending.clear() } to listedDead.toList() }
        unchecked.forEach(callback)
        dead.forEach(callback)
        if (dead.isNotEmpty()) Log.i(tag, "${dead.size} links listed although the check failed: ${dead.joinToString { it.name }}")
        val elapsed = System.currentTimeMillis() - started
        Log.i(tag, "${goodLinks.get()} links (${dropped.get()} dead dropped, ${unchecked.size} unchecked) in $elapsed ms, $finish; " +
            stats.joinToString(", ") { "${it.label} ${it.emitted.get()}/${it.first?.let { f -> "$f-" } ?: ""}${it.ms ?: elapsed}ms" + if (it.status == "ok") "" else " ${it.status}" })
        if (hidden.get() > 0) Log.i(tag, "${hidden.get()} links hidden by the link filters")
        OmniSettings.record(stats.mapNotNull { health(it, finish == "deadline") })
        return goodLinks.get() > 0 || unchecked.isNotEmpty() || dead.isNotEmpty()
    }

    /** Null for a source the race didn't wait for: that says nothing about it. */
    private fun health(stat: SourceStat, deadline: Boolean): OmniHealth.Run? {
        val outcome = when {
            stat.emitted.get() > 0 || stat.subtitles.get() > 0 -> OmniHealth.Outcome.FOUND
            stat.status == "ok" -> OmniHealth.Outcome.NOTHING
            stat.status == "error" || stat.status == "cut" || deadline -> OmniHealth.Outcome.FAILED
            else -> return null
        }
        return OmniHealth.Run(stat.label, outcome, stat.first)
    }

    private suspend fun runSource(stat: SourceStat, source: OmniSource, scope: CoroutineScope, probes: ConcurrentLinkedQueue<Job>, probe: Boolean) {
        val started = System.currentTimeMillis()
        val label = stat.label
        try {
            stat.status = withTimeoutOrNull(SOURCE_MS) {
                try {
                    source({ subtitle ->
                        if (!closed.get() && subtitles.add(subtitle.url)) {
                            if (stat.subtitles.incrementAndGet() == 1 && stat.first == null) stat.first = System.currentTimeMillis() - started
                            subtitle.lang = OmniStreamParser.subtitleLabel(subtitle.lang, label)
                            subtitleCallback(subtitle)
                        }
                    }) source@{ link ->
                        if (!closed.get() && links.add(link.url)) {
                            if (stat.emitted.incrementAndGet() == 1) stat.first = System.currentTimeMillis() - started
                            if (OmniLinkFilter.hides(filters, link.name, link.quality)) {
                                hidden.incrementAndGet()
                                return@source
                            }
                            authorize(link)
                            if (probe) {
                                synchronized(pending) { pending[link.url] = link }
                                probes.add(scope.launch { probeAndEmit(label, link) })
                            } else emit(label, link)
                        }
                    }
                    "ok"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(tag, "$label: ${e.javaClass.simpleName} ${e.message}")
                    "error"
                }
            } ?: "cut"
        } finally {
            if (stat.status == "running") stat.status = "cancelled"
            stat.ms = System.currentTimeMillis() - started
        }
    }

    /**
     * Pixeldrain links from any source (the nexdrive hosts, the app's PixelDrain extractors, Stremio addons) carry the
     * user's API key, so the probe and the player both download on their account. Pixeldrain takes HTTP Basic with
     * an empty user name and the key as the password.
     */
    private fun authorize(link: ExtractorLink) {
        val key = OmniSettings.pixeldrainKey
        if (key.isEmpty() || !OmniStreamParser.isPixeldrain(link.url)) return
        if (link.headers.keys.any { it.equals(AUTHORIZATION, true) }) return
        link.headers = link.headers + (AUTHORIZATION to Credentials.basic("", key))
    }

    private suspend fun probeAndEmit(label: String, link: ExtractorLink) {
        var alive = OmniProbe.alive(link)
        // Pixeldrain answers 401 to every download with a wrong, revoked or expired key, even for files that play
        // anonymously, so a bad key falls back to no key rather than losing the link.
        if (!alive && AUTHORIZATION in link.headers && OmniStreamParser.isPixeldrain(link.url)) {
            link.headers = link.headers - AUTHORIZATION
            alive = OmniProbe.alive(link)
            if (alive) Log.w(tag, "Pixeldrain refused the API key, playing ${link.name} without it")
        }
        synchronized(pending) {
            // Gone when the race closed meanwhile and passed it on unchecked.
            if (pending.remove(link.url) == null) return
            if (!alive && OmniLinkFilter.staysListed(link.name)) {
                listedDead.add(link)
                return
            }
            if (!alive) {
                dropped.incrementAndGet()
                Log.i(tag, "Dropped dead link ${link.name}")
                return
            }
            // The probe may just have read the real height of a link that didn't state one.
            if (OmniLinkFilter.hides(filters, link.name, link.quality)) {
                hidden.incrementAndGet()
                return
            }
            emit(label, link)
        }
    }

    private fun emit(label: String, link: ExtractorLink) {
        callback(link)
        goodSources.add(label)
        bestQuality.accumulateAndGet(link.quality, ::maxOf)
        goodLinks.incrementAndGet()
        changed.trySend(Unit)
    }

    companion object {
        private const val AUTHORIZATION = "Authorization"

        /** Hard cap on the whole of loadLinks. */
        const val TOTAL_MS = 60_000L
        const val SOURCE_MS = 60_000L
    }
}

/**
 * A quick check that a link can play, run with its own headers. It answers false only when the link is proven
 * unplayable; a timeout or an unexpected error counts as alive, so a flaky probe never hides a working link.
 */
internal object OmniProbe {
    private const val PEEK_BYTES = 256L * 1024

    // NiceHttp's timeout doesn't cover OkHttp's 30 s connect, so the probe uses its own short-timeout client.
    private val client by lazy {
        app.baseClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    suspend fun alive(link: ExtractorLink): Boolean = withContext(Dispatchers.IO) {
        try {
            when (link.type) {
                ExtractorLinkType.M3U8 -> playlistAlive(link)
                ExtractorLinkType.VIDEO -> videoAlive(link)
                else -> true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            true
        }
    }

    /**
     * The playlist and one of its first two variants must answer, and neither may carry a DRM key (they usually sit in the variant).
     * A master read here also gives an "Auto" link of Unknown quality its best variant's height, so the player ranks it
     * by what it can really play rather than below 480p.
     */
    private fun playlistAlive(link: ExtractorLink): Boolean {
        val (code, body, finalUrl) = fetch(link, link.url, ranged = false)
        if (dead(code)) return false
        if (code !in 200..299) return true
        if (!OmniStreamParser.isPlaylist(body) || OmniStreamParser.isDrm(body)) return false
        if (link.quality == Qualities.Unknown.value) OmniStreamParser.playlistQuality(body)?.let { link.quality = it }
        // One dead variant can be a hiccup or a single missing quality, so a second is asked before the link is dropped.
        val variants = OmniStreamParser.variants(body, finalUrl).take(2).ifEmpty { return true }
        for (variant in variants) {
            val (variantCode, variantBody, _) = fetch(link, variant, ranged = false)
            if (!dead(variantCode)) return !(variantCode in 200..299 && OmniStreamParser.isDrm(variantBody))
        }
        return false
    }

    /** One byte, closed unread, so a host that ignores Range can't stream the whole file. */
    private fun videoAlive(link: ExtractorLink): Boolean {
        val (code, _, _) = fetch(link, link.url, ranged = true)
        return !dead(code)
    }

    /** 416 can come back for a Range on some hosts that still play; 429 is the host being busy, not dead. */
    private fun dead(code: Int) = code >= 400 && code != 416 && code != 429

    private fun fetch(link: ExtractorLink, url: String, ranged: Boolean): Triple<Int, String, String> {
        val builder = Request.Builder().url(url)
        val headers = link.headers
        headers.forEach { (key, value) -> builder.header(key, value) }
        if (headers.keys.none { it.equals("Referer", true) } && link.referer.isNotBlank()) builder.header("Referer", link.referer)
        if (headers.keys.none { it.equals("User-Agent", true) }) builder.header("User-Agent", USER_AGENT)
        if (ranged) builder.header("Range", "bytes=0-0")
        return client.newCall(builder.build()).execute().use { response ->
            val body = if (ranged) "" else response.peekBody(PEEK_BYTES).string()
            Triple(response.code, body, response.request.url.toString())
        }
    }
}
