version = 7

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description =
        "Movies, TV shows and anime from dulo.foo (TMDB catalog). Plays dulo's own Pickle HLS (up to 4K) plus whichever extra servers its resolver finds (Cobalt, Breeze, Shinobi…), with subtitles in ~20 languages."

    /**
     * Status int as the following:
     * 0: Down
     * 1: Ok
     * 2: Slow
     * 3: Beta only
     **/
    status = 0 // will be 3 if unspecified
    tvTypes = listOf("Movie", "TvSeries", "Anime")
    iconUrl = "https://www.google.com/s2/favicons?domain=dulo.foo&sz=%size%"

    isCrossPlatform = true
}

// dulo.foo's stream resolvers are shared with OmniStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/dulosource")

// The link name format every plugin shares.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")
