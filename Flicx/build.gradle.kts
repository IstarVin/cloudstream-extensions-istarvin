version = 2

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description =
        "Movies, TV shows and anime from fli.cx. Plays its own HLS copies (up to 4K) with backups, subtitles in many languages, and sub and dub for anime."

    /**
     * Status int as the following:
     * 0: Down
     * 1: Ok
     * 2: Slow
     * 3: Beta only
     **/
    status = 1 // will be 3 if unspecified
    tvTypes = listOf("Movie", "TvSeries", "Anime", "AnimeMovie")
    iconUrl = "https://www.google.com/s2/favicons?domain=fli.cx&sz=%size%"

    isCrossPlatform = true
}

// fli.cx's stream resolver is shared with OmniStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/flicxsource")

// The link name format every plugin shares.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")
