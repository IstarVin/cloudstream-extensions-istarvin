package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.SubtitleHelper
import kotlinx.coroutines.CancellationException

/** OpenSubtitles by IMDb id, from its Stremio addon: the list fli.cx shows, with files that work. */
internal object FlicxSubtitles {
    private const val PER_LANGUAGE = 3

    suspend fun load(link: FlicxLink, callback: (SubtitleFile) -> Unit) {
        val url = FlicxPageParser.subtitlesUrl(link) ?: return
        try {
            val response = app.get(url, timeout = 15L)
            if (!response.isSuccessful) return
            FlicxPageParser.subtitles(response.text, PER_LANGUAGE).forEach { (code, file) ->
                callback(newSubtitleFile(language(code), file))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Flicx", "Subtitles: ${e.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun language(code: String): String = FlicxPageParser.regionalLanguage(code)
        ?: runCatching { SubtitleHelper.fromThreeLettersToLanguage(code) }.getOrNull()
        ?: code
}
