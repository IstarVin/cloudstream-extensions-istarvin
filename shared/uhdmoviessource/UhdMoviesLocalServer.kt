package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.USER_AGENT
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Serves DriveSeed's worker files to the player over loopback, so that one refused request doesn't end playback.
 *
 * The Cloudflare workers relay Google Drive and answer each request on their own: `206`, or a `301` to
 * `driveseed.org/404?msg=Quota exceeded…` / `Auth Token Expired`, sometimes after 10 s. A link that passed its probe
 * can fail on the next seek. Here every request from the player is tried on each known mirror, the `/wfile/` page is
 * read again for new ones when all refuse, and a transfer that breaks halfway resumes from another.
 */
object UhdMoviesLocalServer {
    private const val TAG = "UHDMovies"
    private const val MAX_FILES = 64
    private const val ROUNDS = 3
    private const val RETRY_MS = 2_000L

    private class Source(val wfile: String) {
        @Volatile var mirrors: List<String> = emptyList()
    }

    private val files = object : LinkedHashMap<String, Source>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Source>?) = size > MAX_FILES
    }
    private var server: ServerSocket? = null

    // Redirects are refusals here. No call limit, since one call carries a whole film.
    private val client by lazy {
        MoviesModSource.hopClient.newBuilder().callTimeout(0, TimeUnit.SECONDS)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    }

    /**
     * The player URL for the file behind `/wfile/<code>`, or null when no mirror serves it now. Blocks on the network;
     * call it off the main thread.
     */
    fun publish(wfile: String): String? {
        val source = Source(wfile)
        source.mirrors = readMirrors(wfile)
        open(source, "bytes=0-0", rounds = 1)?.close() ?: return null
        val id = wfile.hashCode().toUInt().toString(36)
        synchronized(files) { files[id] = source }
        return "http://127.0.0.1:${start().localPort}/uhdmovies/$id.mkv"
    }

    private fun readMirrors(wfile: String): List<String> = try {
        val url = "$wfile?type=1"
        MoviesModSource.hopClient.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build()).execute().use {
            MoviesModParser.workerLinks(MoviesModParser.body(it.body.string(), url))
        }
    } catch (e: IOException) {
        Log.w(TAG, "mirror page: ${e.message}")
        emptyList()
    }

    /** The first `206` for [range] from any mirror, which then goes to the front of the list. */
    private fun open(source: Source, range: String, rounds: Int = ROUNDS): Response? {
        repeat(rounds) { round ->
            if (round > 0) {
                Thread.sleep(RETRY_MS)
                source.mirrors = (readMirrors(source.wfile) + source.mirrors).distinct().take(6)
            }
            for (mirror in source.mirrors) {
                val response = try {
                    client.newCall(Request.Builder().url(mirror).header("User-Agent", USER_AGENT).header("Range", range).build()).execute()
                } catch (e: IOException) {
                    Log.i(TAG, "${URI(mirror.substringBefore("/driveseed.org/")).host}: ${e.message}")
                    continue
                }
                if (response.code == 206) {
                    source.mirrors = (listOf(mirror) + source.mirrors).distinct()
                    return response
                }
                Log.i(TAG, "${response.request.url.host}: HTTP ${response.code} ${response.header("location").orEmpty().substringAfter("msg=").take(60)}")
                response.close()
            }
        }
        return null
    }

    @Synchronized
    private fun start(): ServerSocket {
        server?.takeIf { !it.isClosed }?.let { return it }
        val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        server = socket
        thread(isDaemon = true, name = "uhdmovies-local") {
            while (!socket.isClosed) {
                val player = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(player) } }
            }
        }
        return socket
    }

    private fun handle(player: Socket) {
        player.use {
            it.soTimeout = 15_000
            val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val request = input.readLine() ?: return
            var range: String? = null
            while (true) {
                val line = input.readLine()
                if (line.isNullOrEmpty()) break
                if (line.startsWith("Range:", true)) range = line.substringAfter(':').trim()
            }
            val parts = request.split(' ')
            val method = parts.getOrNull(0)
            val id = parts.getOrNull(1).orEmpty().substringBefore('?').substringAfterLast('/').substringBefore('.')
            val source = synchronized(files) { files[id] }
            val out = it.getOutputStream()
            if (source == null || (method != "GET" && method != "HEAD")) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
            val upstream = open(source, if (method == "HEAD") "bytes=0-0" else range ?: "bytes=0-")
            val span = upstream?.let { response -> UhdMoviesParser.contentRange(response.header("content-range")) }
            if (upstream == null || span == null) {
                upstream?.close()
                out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
            val (first, last, total) = span
            val head = StringBuilder(if (range == null || method == "HEAD") "HTTP/1.1 200 OK\r\n" else "HTTP/1.1 206 Partial Content\r\n")
            head.append("Content-Type: video/x-matroska\r\nAccept-Ranges: bytes\r\nCache-Control: no-store\r\nConnection: close\r\n")
            if (range == null || method == "HEAD") head.append("Content-Length: $total\r\n")
            else head.append("Content-Range: bytes $first-$last/$total\r\nContent-Length: ${last - first + 1}\r\n")
            out.write(head.append("\r\n").toString().toByteArray())
            if (method == "HEAD") upstream.close() else relay(source, upstream, first, last, out)
            out.flush()
        }
    }

    /** Copies bytes [first]..[last]. A failed read reopens at the next byte; a failed write (the player left) ends it. */
    private fun relay(source: Source, initial: Response, first: Long, last: Long, out: OutputStream) {
        var upstream: Response? = initial
        var next = first
        var reopened = 0
        val buffer = ByteArray(64 * 1024)
        try {
            while (next <= last) {
                val response = upstream ?: open(source, "bytes=$next-$last") ?: return
                upstream = response
                val read = try {
                    response.body.byteStream().read(buffer)
                } catch (e: IOException) {
                    Log.i(TAG, "transfer broke at $next: ${e.message}")
                    -1
                }
                if (read < 0) {
                    response.close()
                    upstream = null
                    if (++reopened > 8) return
                    continue
                }
                out.write(buffer, 0, read)
                next += read
                reopened = 0
            }
        } finally {
            upstream?.close()
        }
    }
}
