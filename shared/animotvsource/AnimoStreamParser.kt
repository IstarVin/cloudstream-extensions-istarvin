package com.nropvox

/** Pure helpers of [AnimoStreamSource], also used by the AnimoTvSlash plugin for its own HLS links. */
object AnimoStreamParser {
    private val resolution = Regex("""RESOLUTION=(\d+)x(\d+)""")
    private val heights = listOf(3840 to 2160, 2560 to 1440, 1920 to 1080, 1280 to 720, 854 to 480, 640 to 360, 426 to 240)

    /**
     * The quality of a master playlist's best variant (`RESOLUTION=1920x800` is 1080p: cinema crops keep the width),
     * or null for a media playlist, which names no resolution.
     */
    fun bestQuality(playlist: String): Int? = resolution.findAll(playlist).mapNotNull { match ->
        val width = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
        val height = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
        heights.firstOrNull { (w, h) -> width >= w * 9 / 10 || height >= h * 9 / 10 }?.second ?: 144
    }.maxOrNull()
}
