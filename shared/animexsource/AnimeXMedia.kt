package com.nropvox

/** Turns what AnimeX's `sources` API lists into playable URLs. */
internal object AnimeXMedia {
    private const val PLAYER = "https://plyr.animex.one"
    private val token = Regex("""v1\.[A-Za-z0-9_-]+\.[0-9a-f]{64}""")

    /** The media hosts answer 403 without the player's Origin; megavid (nero) wants its Referer. */
    val headers = mapOf("Origin" to PLAYER, "Referer" to "$PLAYER/")

    fun stream(provider: String, url: String) = resolve(provider, url, "master.txt")

    // The fragment never reaches the host; it tells the player that `asset.txt` is WebVTT.
    fun track(provider: String, url: String) = resolve(provider, url, "asset.txt#.vtt")

    /** Most providers give a signed token (`v1.<payload>.<signature>`) that the site's player turns into a URL. */
    private fun resolve(provider: String, url: String, file: String): String? = when {
        url.startsWith("http") -> url
        token.matches(url) -> "https://${if (provider == "zuna") "sv" else "sc"}.123movieshd.se/uwu/$url/$file"
        else -> null
    }
}
