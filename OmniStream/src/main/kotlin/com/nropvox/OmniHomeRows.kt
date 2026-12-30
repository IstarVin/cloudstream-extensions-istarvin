package com.nropvox

/** The rows of the home page, each with a switch in the settings. A new row goes here and in [SCHEMA]. */
internal object OmniHomeRows {
    /** [path] is the TMDB request; [TODAY] in it becomes the date when the row is read. */
    data class Row(val id: String, val title: String, val path: String, val on: Boolean = true) {
        val key get() = "row_$id"
    }

    const val TODAY = "{today}"

    /** Animation, reality, talk and news: what a drama row should leave out. */
    private const val NOT_DRAMA = "16,10764,10767,10763"

    val rows = listOf(
        Row("trending", "Trending this week", "trending/all/week"),
        Row("movies_popular", "Popular movies", "movie/popular"),
        Row("shows_popular", "Popular shows", "tv/popular"),
        Row("netflix", "Netflix", "discover/tv?with_networks=213&sort_by=popularity.desc"),
        Row("prime", "Prime Video", "discover/tv?with_networks=1024&sort_by=popularity.desc"),
        Row("disney", "Disney+", "discover/tv?with_networks=2739&sort_by=popularity.desc"),
        Row("appletv", "Apple TV+", "discover/tv?with_networks=2552&sort_by=popularity.desc"),
        Row("hbo", "HBO", "discover/tv?with_networks=49&sort_by=popularity.desc"),
        Row("hulu", "Hulu", "discover/tv?with_networks=453&sort_by=popularity.desc", on = false),
        Row("paramount", "Paramount+", "discover/tv?with_networks=4330&sort_by=popularity.desc", on = false),
        Row("peacock", "Peacock", "discover/tv?with_networks=3353&sort_by=popularity.desc", on = false),
        Row("anime_today", "Anime airing today", "discover/tv?with_genres=16&with_origin_country=JP&air_date.gte=$TODAY&air_date.lte=$TODAY&sort_by=popularity.desc"),
        Row("anime", "Anime", "discover/tv?with_genres=16&with_origin_country=JP&sort_by=popularity.desc"),
        Row("anime_movies", "Anime movies", "discover/movie?with_genres=16&with_origin_country=JP&sort_by=popularity.desc"),
        Row("kdrama", "K-Drama", "discover/tv?with_origin_country=KR&without_genres=$NOT_DRAMA&sort_by=popularity.desc&vote_count.gte=20"),
        Row("cdrama", "C-Drama", "discover/tv?with_origin_country=CN|TW&without_genres=$NOT_DRAMA&sort_by=popularity.desc&vote_count.gte=10"),
        Row("indian_movies", "Indian movies", "discover/movie?with_origin_country=IN&sort_by=popularity.desc", on = false),
        Row("airing_today", "Shows airing today", "tv/airing_today", on = false),
        Row("theaters", "In theaters", "movie/now_playing?region=US"),
        Row("movies_top", "Top rated movies", "movie/top_rated"),
        Row("shows_top", "Top rated shows", "tv/top_rated"),
        Row("documentaries", "Documentaries", "discover/tv?with_genres=99&sort_by=popularity.desc", on = false),
    )

    /** Those of [rows] that are on. An empty home page looks broken, so with all of them off the first stays. */
    fun active(isOn: (Row) -> Boolean): List<Row> = rows.filter(isOn).ifEmpty { rows.take(1) }

    /** The rows as entries of [OmniStreamPlugin.SETTINGS_SCHEMA], which must be a compile-time constant. */
    const val SCHEMA = """
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_trending", "type": "boolean", "label": "Trending this week", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_movies_popular", "type": "boolean", "label": "Popular movies", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_shows_popular", "type": "boolean", "label": "Popular shows", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_netflix", "type": "boolean", "label": "Netflix", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_prime", "type": "boolean", "label": "Prime Video", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_disney", "type": "boolean", "label": "Disney+", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_appletv", "type": "boolean", "label": "Apple TV+", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_hbo", "type": "boolean", "label": "HBO", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_hulu", "type": "boolean", "label": "Hulu", "help": "Home page row.", "default": false},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_paramount", "type": "boolean", "label": "Paramount+", "help": "Home page row.", "default": false},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_peacock", "type": "boolean", "label": "Peacock", "help": "Home page row.", "default": false},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_anime_today", "type": "boolean", "label": "Anime airing today", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_anime", "type": "boolean", "label": "Anime", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_anime_movies", "type": "boolean", "label": "Anime movies", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_kdrama", "type": "boolean", "label": "K-Drama", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_cdrama", "type": "boolean", "label": "C-Drama", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_indian_movies", "type": "boolean", "label": "Indian movies", "help": "Home page row.", "default": false},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_airing_today", "type": "boolean", "label": "Shows airing today", "help": "Home page row.", "default": false},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_theaters", "type": "boolean", "label": "In theaters", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_movies_top", "type": "boolean", "label": "Top rated movies", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_shows_top", "type": "boolean", "label": "Top rated shows", "help": "Home page row.", "default": true},
            {"file": "${OmniSettings.PREF_FILE}", "key": "row_documentaries", "type": "boolean", "label": "Documentaries", "help": "Home page row.", "default": false}"""
}
