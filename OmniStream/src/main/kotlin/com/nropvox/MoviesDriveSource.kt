package com.nropvox

import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import java.net.URLEncoder
import java.util.Collections

/** MoviesDrive (dual-audio releases on HubCloud): post → archive page per quality → drive → mirrors. */
internal object MoviesDriveSource {
    /** The built-in domain; [OmniStreamSites.domains] points it at the current one. */
    @Volatile
    var site = "https://new8.moviesdrive.cyou"

    private val hosts = NexdriveResolver("MoviesDrive")

    /** The same search proxy as Vegamovies'. */
    suspend fun search(query: String): VgSearch? =
        app.get("$site/search.php?q=${URLEncoder.encode(query.trim(), "UTF-8")}&page=1", timeout = 20L).parsedSafe<VgSearch>()

    suspend fun archives(url: String): List<MoviesDriveParser.Archive> = MoviesDriveParser.archives(app.get(url, timeout = 30L).document)

    suspend fun loadLinks(archives: List<MoviesDriveParser.Archive>, episode: Int?, name: String, callback: (ExtractorLink) -> Unit) {
        val emitted = Collections.synchronizedSet(HashSet<String>())
        // 480p copies are only worth their requests when there is nothing better.
        val wanted = archives.filter { MoviesDriveParser.quality(it.heading) >= 720 }.ifEmpty { archives }
        wanted.amap { archive ->
            safely(name, "archive") {
                val drives = MoviesDriveParser.drives(app.get(archive.url, timeout = 30L).document)
                    .filter { episode == null || it.episode == episode }
                drives.amap { drive ->
                    val heading = listOfNotNull(archive.heading, drive.heading).joinToString(" ")
                    hosts.resolve(drive.url) { host, url, streamable, quality ->
                        if (emitted.add(url)) emit(name, host, url, streamable, quality, heading, callback)
                    }
                }
            }
        }
    }

    /** Download-only links (see [NexdriveSink]) can't seek, so they rank as Unknown quality under their own source name. */
    private suspend fun emit(
        name: String, host: String, url: String, streamable: Boolean, transcode: Int?, heading: String, callback: (ExtractorLink) -> Unit,
    ) {
        val height = transcode ?: MoviesDriveParser.quality(heading).takeIf { it > 0 }
        val label = LinkName.of(name, "Download".takeUnless { streamable }, host = host, release = listOf(heading),
            size = MoviesDriveParser.size(heading), height = height.takeUnless { streamable })
        val source = LinkName.source(name, "Download".takeUnless { streamable }, host = host)
        callback(newExtractorLink(source, label, url, ExtractorLinkType.VIDEO) {
            quality = height?.takeIf { streamable } ?: Qualities.Unknown.value
        })
    }
}
