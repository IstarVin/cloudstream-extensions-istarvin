version = 1

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description =
        "Movies, TV shows and anime from bikiniflix.xyz (TMDB catalog). Plays its Bikini 1 HLS (up to 4K, extra audio tracks) with captions."

    /**
     * Status int as the following:
     * 0: Down
     * 1: Ok
     * 2: Slow
     * 3: Beta only
     **/
    status = 1 // will be 3 if unspecified
    tvTypes = listOf("Movie", "TvSeries", "Anime")
    iconUrl = "https://www.google.com/s2/favicons?domain=bikiniflix.xyz&sz=%size%"

    isCrossPlatform = true
}

// bikiniflix.xyz's stream resolver is shared with OmniStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/bikiniflixsource")
