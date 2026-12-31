version = 4

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description =
        "Movies and TV shows from arrowtv.net. Streams come from the site's player backends (Punkflix up to 4K with subtitles, Zendaya, Sadie and Berlin) and every title is listed by TMDB."

    /**
     * Status int as the following:
     * 0: Down
     * 1: Ok
     * 2: Slow
     * 3: Beta only
     **/
    status = 1 // will be 3 if unspecified
    tvTypes = listOf("Movie", "TvSeries")
    iconUrl = "https://www.google.com/s2/favicons?domain=arrowtv.net&sz=%size%"

    isCrossPlatform = true
}

// The stream chain (and the pure parser/models it needs) is shared with OmniStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/arrowtvsource")

// The link name format every plugin shares.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")
