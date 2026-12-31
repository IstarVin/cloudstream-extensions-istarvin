version = 7

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "Movies and TV shows from 7movies.la with Vidrift sources and subtitles."
    status = 1
    tvTypes = listOf("Movie", "TvSeries")
    iconUrl = "https://www.google.com/s2/favicons?domain=7movies.la&sz=%size%"

    isCrossPlatform = true
}

// 7movies' playback chain is shared with OmniStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/sevenmoviessource")

// The link name format every plugin shares.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")
