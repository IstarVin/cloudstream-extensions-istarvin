package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.USER_AGENT
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread

/**
 * Serves DriveSeed's Instant files to the player over loopback.
 *
 * The Instant redirector (`cdn.video-gen.xyz/<token>`, or `instant.video-gen.xyz/<token>` for V2) answers with a
 * Google `video-downloads.googleusercontent.com` URL, and since December 2026 that URL stops working about 30 to 60
 * seconds after it was handed out (HTTP 400), where it used to last hours. A link emitted by `loadLinks` is long dead
 * by the time the player opens it, and the player may open it again (embedded-subtitle reload). The redirector token
 * itself keeps working, so the link the player gets points here and every request asks the redirector for a fresh
 * Google URL and relays the file.
 *
 * Google ignores `Range` (always `200` with the whole file), so this does too and the player skips the bytes itself,
 * exactly as it did against Google directly.
 */
object MoviesModLocalServer {
    private const val TAG = "MoviesMod"
    private const val MAX_SESSIONS = 64
    private const val PATIENCE_MS = 240_000L
    private const val REUSE_MS = 60_000L
    private const val RETRY_MS = 3_000L

    private val sessions = object : LinkedHashMap<String, List<String>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?) = size > MAX_SESSIONS
    }
    private var server: ServerSocket? = null

    /** The player URL of a file whose Instant redirectors are [redirectors], tried in order. The same file gives the same path. */
    @Synchronized
    fun publish(redirectors: List<String>): String {
        val port = (server ?: start()).localPort
        val id = redirectors.joinToString("|").hashCode().toUInt().toString(36)
        synchronized(sessions) { sessions[id] = redirectors }
        return "http://127.0.0.1:$port/moviesmod/$id.mkv"
    }

    private fun start(): ServerSocket {
        val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        server = socket
        thread(isDaemon = true, name = "moviesmod-local") {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(client) } }
            }
        }
        return socket
    }

    private fun handle(client: Socket) {
        client.use {
            it.soTimeout = 15_000
            val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val request = input.readLine() ?: return
            while (true) if (input.readLine().isNullOrEmpty()) break
            val parts = request.split(' ')
            val method = parts.getOrNull(0)
            val id = parts.getOrNull(1).orEmpty().substringBefore('?').substringAfterLast('/').substringBefore('.')
            val redirectors = synchronized(sessions) { sessions[id] }
            val out = it.getOutputStream()
            if (redirectors == null || (method != "GET" && method != "HEAD")) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
            val upstream = open(id, redirectors)
            if (upstream == null) {
                out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
            upstream.use { response ->
                val body = response.body
                val length = body.contentLength()
                val head = StringBuilder("HTTP/1.1 200 OK\r\nContent-Type: ${response.header("content-type") ?: "video/x-matroska"}\r\n")
                if (length >= 0) head.append("Content-Length: $length\r\n")
                head.append("Accept-Ranges: none\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")
                out.write(head.toString().toByteArray())
                if (method == "GET") {
                    // A player that seeks or gives up closes the socket; the write then fails and `use` closes the upstream.
                    body.byteStream().copyTo(out, 64 * 1024)
                }
                out.flush()
            }
        }
    }

    /** Per file: one thread at a time polls the redirectors, and the last URL Google accepted is kept for the others. */
    private class FileState {
        val lock = ReentrantLock()
        @Volatile var good: String? = null
        @Volatile var goodAt = 0L
    }

    private val states = ConcurrentHashMap<String, FileState>()

    /**
     * A working Google response. The redirectors hand out the URL they minted earlier, one per file, and re-mint it only
     * every ~5 minutes while Google honours it for ~2, so for about 3 minutes in 5 every URL is refused (HTTP 400) and
     * asking again returns the same one. The player, its subtitle reload and the preview loader all open the link, so one
     * thread per file does the asking (every few seconds, until [PATIENCE_MS] is up), refused URLs are remembered so Google
     * is not asked about them twice, and the URL that worked is reused for a minute.
     */
    private fun open(id: String, redirectors: List<String>): Response? {
        val deadline = System.currentTimeMillis() + PATIENCE_MS
        val state = states.getOrPut(id) { FileState() }
        while (true) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0 || !state.lock.tryLock(remaining, TimeUnit.MILLISECONDS)) return null
            try {
                state.good?.takeIf { System.currentTimeMillis() - state.goodAt < REUSE_MS }?.let { cached -> accept(cached)?.let { return it } }
                for (redirector in redirectors) {
                    val google = mint(redirector) ?: continue
                    if (google in refused) continue
                    accept(google)?.let {
                        state.good = google
                        state.goodAt = System.currentTimeMillis()
                        return it
                    }
                }
                if (System.currentTimeMillis() >= deadline) return null
                Thread.sleep(RETRY_MS)
            } finally {
                state.lock.unlock()
            }
        }
    }

    /** Google's answer for [google] if it serves the file; a refused URL is remembered. */
    private fun accept(google: String): Response? = try {
        val response = MoviesModSource.streamClient.newCall(Request.Builder().url(google).header("User-Agent", USER_AGENT).build()).execute()
        if (response.code in 200..299) response else {
            Log.w(TAG, "google answered ${response.code}; waiting for a new URL")
            response.close()
            if (refused.size > 256) refused.clear()
            refused.add(google)
            null
        }
    } catch (e: IOException) {
        Log.w(TAG, "google request failed: ${e.message}")
        null
    }

    private fun mint(redirector: String): String? = try {
        MoviesModSource.hopClient.newCall(Request.Builder().url(redirector).header("User-Agent", USER_AGENT).build()).execute()
            .use { res -> res.header("location")?.let { MoviesModParser.instantTarget(it) }?.takeIf { it.startsWith("http") } }
    } catch (e: IOException) {
        Log.w(TAG, "instant redirector failed: ${e.message}")
        null
    }

    private val refused: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap())
}
