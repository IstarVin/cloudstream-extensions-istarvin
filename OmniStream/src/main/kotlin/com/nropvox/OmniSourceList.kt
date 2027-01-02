package com.nropvox

/**
 * The sources the user can switch off, by the names [OmniStream] and [OmniStreamAnime] run them under. A new source goes
 * here and in [SCHEMA]; one missing here still runs, it just can't be switched off.
 */
internal object OmniSourceList {
    data class Group(val title: String, val sources: List<String>)

    val groups = listOf(
        Group("Movies and shows", listOf("Dulo", "Movy", "ArrowTV", "7Movies", "TonkaCine", "Cno.to", "BikiniFlix", "Moovie", "MoverNerds", "FrameX", "Flicx", "Vegamovies", "MoviesMod", "4KHDHub", "UHDMovies", "HDHub4u", "MoviesDrive", "MkvBase", "NetMirror")),
        Group("Asian dramas", listOf("KatDrama", "KissKH", "GoPlay", "OnlyKDrama", "MkvDrama")),
        Group("Anime", listOf("AnimoTv", "Ani.pm", "Reanime", "AnimeX", "KotoPlay")),
        Group("Subtitles", listOf("OpenSubtitles")),
    )

    val names = groups.flatMap { it.sources }

    /** The preference that holds whether [name] is on: `source_anipm` for "Ani.pm". */
    fun key(name: String) = "source_" + name.lowercase().filter { it.isLetterOrDigit() }

    /** One line for the settings row. */
    fun summary(enabled: Int, total: Int) = when (enabled) {
        total -> "All $total on"
        0 -> "All off · nothing will play"
        else -> "$enabled of $total on"
    }

    /** The switches as entries of [OmniStreamPlugin.SETTINGS_SCHEMA], which must be a compile-time constant. */
    const val SCHEMA = """
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_dulo", "type": "boolean", "label": "Dulo", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_movy", "type": "boolean", "label": "Movy", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_arrowtv", "type": "boolean", "label": "ArrowTV", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_7movies", "type": "boolean", "label": "7Movies", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_tonkacine", "type": "boolean", "label": "TonkaCine", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_cnoto", "type": "boolean", "label": "Cno.to", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_bikiniflix", "type": "boolean", "label": "BikiniFlix", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_moovie", "type": "boolean", "label": "Moovie", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_movernerds", "type": "boolean", "label": "MoverNerds", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_framex", "type": "boolean", "label": "FrameX", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_flicx", "type": "boolean", "label": "Flicx", "help": "Movies and shows source. Also asked for anime.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_vegamovies", "type": "boolean", "label": "Vegamovies", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_moviesmod", "type": "boolean", "label": "MoviesMod", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_4khdhub", "type": "boolean", "label": "4KHDHub", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_uhdmovies", "type": "boolean", "label": "UHDMovies", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_hdhub4u", "type": "boolean", "label": "HDHub4u", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_moviesdrive", "type": "boolean", "label": "MoviesDrive", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_mkvbase", "type": "boolean", "label": "MkvBase", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_netmirror", "type": "boolean", "label": "NetMirror", "help": "Movies and shows source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_katdrama", "type": "boolean", "label": "KatDrama", "help": "Asian dramas source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_kisskh", "type": "boolean", "label": "KissKH", "help": "Asian dramas source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_goplay", "type": "boolean", "label": "GoPlay", "help": "Asian dramas source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_onlykdrama", "type": "boolean", "label": "OnlyKDrama", "help": "Asian dramas source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_mkvdrama", "type": "boolean", "label": "MkvDrama", "help": "Asian dramas source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_animotv", "type": "boolean", "label": "AnimoTv", "help": "Anime source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_anipm", "type": "boolean", "label": "Ani.pm", "help": "Anime source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_reanime", "type": "boolean", "label": "Reanime", "help": "Anime source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_animex", "type": "boolean", "label": "AnimeX", "help": "Anime source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_kotoplay", "type": "boolean", "label": "KotoPlay", "help": "Anime source.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "source_opensubtitles", "type": "boolean", "label": "OpenSubtitles", "help": "Subtitles by IMDb id.", "default": true}"""
}
