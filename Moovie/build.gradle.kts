version = 1

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description =
        "Movies, TV shows and anime from moovie.fun (TMDB catalog). Plays its Giratina server (HLS up to 1080p) with subtitles."

    /**
     * Status int as the following:
     * 0: Down
     * 1: Ok
     * 2: Slow
     * 3: Beta only
     **/
    status = 1 // will be 3 if unspecified
    tvTypes = listOf("Movie", "TvSeries", "Anime")
    iconUrl = "https://www.google.com/s2/favicons?domain=moovie.fun&sz=%size%"

    isCrossPlatform = true
}

// moovie.fun's stream resolver is shared with OmniStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/mooviesource")

// The link name format every plugin shares.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")
