package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * kotoplay.to's stream chain: `/data/servers` lists the MegaPlay embeds of an episode, the embed page carries the
 * player id, `stream/getSources` answers with an AES-encrypted master URL, and the playlist, its segments and the
 * subtitles only need a megaplay `Referer`. Also finds a title by AniList id (the site can't look one up by id, but its
 * cards carry `ani_id`, so a title search filtered on it is exact). aniyan.to runs on the same database and answers
 * when kotoplay.to doesn't ([data]). Shared by the KotoPlay and OmniStream plugins.
 */
object KotoPlaySource {
    private const val TAG = "KotoPlay"
    private const val MAX_TITLE_SEARCHES = 4
    private const val MIRROR_MS = 10_000L
    private val json = mapOf("Accept" to "application/json")
    private val megaplayHeaders = mapOf("Referer" to KotoPlayParser.MEGAPLAY_REFERER)

    // A title's slug never changes, so an AniList id is looked up once per session.
    private val slugs = ConcurrentHashMap<Int, String>()

    /** The mirror that answered last, asked first so a dead site costs its timeout only once per session. */
    @Volatile
    private var site = KotoPlayParser.SITE

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    /** The JSON of `/data/`[path] (query already encoded) from the first mirror that answers, or null when none does. */
    private suspend fun data(path: String): String? {
        for (mirror in KotoPlayParser.mirrorsFrom(site)) {
            try {
                // Not NiceHttp's own timeout, which leaves OkHttp's 30 s connect uncapped.
                val body = withTimeoutOrNull(MIRROR_MS) {
                    val response = app.get("$mirror/data/$path", headers = json)
                    response.text.takeIf { KotoPlayParser.isData(response.code, it) }
                }
                if (body != null) {
                    site = mirror
                    return body
                }
                Log.w(TAG, "$mirror has no answer for ${path.substringBefore('?')}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "$mirror: $e")
            }
        }
        return null
    }

    /** The `/data/anime` response for [slug]. */
    suspend fun details(slug: String): KpDetails? =
        data("anime?slug=${encode(slug)}")?.let { tryParseJson<KpDetails>(it) }

    /** One page of `/data/browse` for the query string [query] (already encoded). */
    suspend fun browse(query: String, page: Int): KpBrowse? =
        data("browse?$query&page=$page")?.let { tryParseJson<KpBrowse>(it) }

    /** The site's own autocomplete for [query]. */
    suspend fun suggest(query: String): KpBrowse? =
        data("suggest?q=${encode(query)}")?.let { tryParseJson<KpBrowse>(it) }

    /** The slug of the AniList entry [anilistId] (or MAL [malId] when the site has no AniList id), searched by [titles]. */
    suspend fun slugFor(anilistId: Int, malId: Int, titles: List<String>): String? {
        slugs[anilistId]?.let { return it }
        for (title in titles.filter { it.isNotBlank() }.distinct().take(MAX_TITLE_SEARCHES)) {
            val cards = try {
                browse("keyword=${encode(title.trim())}&sort=most_viewed", 1)?.let { KotoPlayParser.ordered(it) }.orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Search for $title: $e")
                continue
            }
            val slug = KotoPlayParser.pickByAniList(cards, anilistId, malId)?.slug ?: continue
            slugs[anilistId] = slug
            return slug
        }
        return null
    }

    /**
     * An AniList entry's [episode] (numbered within the entry, which is how the site numbers each of its titles).
     * Null when the title isn't on the site or has no such episode.
     */
    suspend fun load(
        anilistId: Int,
        malId: Int,
        titles: List<String>,
        episode: Int,
        langs: List<String>,
        name: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val slug = slugFor(anilistId, malId, titles) ?: return false
        val chapters = details(slug)?.let { KotoPlayParser.titleOf(it, slug) }?.chapters.orEmpty()
        val chapter = KotoPlayParser.chapterFor(chapters, episode)?.id ?: return false
        return loadChapter(chapter, langs, name, subtitleCallback, callback)
    }

    /** Emits a link per quality for each of [langs] (`sub`, `dub`) that the site lists for [chapterId]. */
    suspend fun loadChapter(
        chapterId: Int,
        langs: List<String>,
        name: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val servers = data("servers?chapter=$chapterId")?.let { tryParseJson<KpServers>(it) }?.servers.orEmpty()

        val found = AtomicBoolean(false)
        val subtitlesSent = AtomicBoolean(false)
        langs.filter { servers.containsKey(it) }.amap { lang ->
            // Only the plain server plays without unwrapping its segments (see KotoPlayParser.isPlainServer).
            val server = servers[lang].orEmpty().firstOrNull { !it.link.isNullOrBlank() && KotoPlayParser.isPlainServer(it.link) }
                ?: return@amap
            runCatching {
                val embedUrl = server.link!!
                val embedId = KotoPlayParser.embedId(app.get(embedUrl, referer = "${KotoPlayParser.SITE}/").text)
                    ?: throw IllegalStateException("embed has no player id")
                val sources = tryParseJson<KpSources>(
                    app.get(
                        "${KotoPlayParser.MEGAPLAY_REFERER}stream/getSources?id=$embedId",
                        headers = mapOf("X-Requested-With" to "XMLHttpRequest", "Referer" to embedUrl)
                    ).text
                ) ?: throw IllegalStateException("getSources was not JSON")
                // Sent before the playlist step so a slow or dead stream doesn't lose them. Sub and dub list the same tracks.
                if (subtitlesSent.compareAndSet(false, true)) {
                    for (track in sources.tracks.orEmpty()) {
                        val file = track.file ?: continue
                        if (track.kind != "captions") continue
                        subtitleCallback(newSubtitleFile(track.label ?: "Subtitles", file) { headers = megaplayHeaders })
                    }
                }
                val master = KotoPlayParser.decodeSourcesEnc(sources.enc ?: throw IllegalStateException("getSources has no enc"))
                    ?: throw IllegalStateException("enc has no file")
                val masterBody = app.get(master, headers = megaplayHeaders).text
                if (!masterBody.startsWith("#EXTM3U")) throw IllegalStateException("master is not a playlist")

                val audio = if (lang == "dub") "DUB" else "SUB"
                // One link per quality: see KotoPlayParser.variants. Segments are named .jpg/.html/.js, so M3u8Helper
                // would drop the playlist; the links are emitted as they are.
                val variants = KotoPlayParser.variants(masterBody, master).ifEmpty { listOf(KotoPlayParser.Variant(0, master)) }
                for (variant in variants) {
                    callback(newExtractorLink("$name $audio", LinkName.of(name, audio), variant.url, ExtractorLinkType.M3U8) {
                        referer = KotoPlayParser.MEGAPLAY_REFERER
                        headers = megaplayHeaders
                        quality = variant.height
                    })
                }
                found.set(true)
            }.onFailure { Log.w(TAG, "$lang for chapter $chapterId: $it") }
        }
        return found.get()
    }
}
