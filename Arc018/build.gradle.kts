version = 3

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "Movies and TV series from ARC018, with HLS streams and subtitles."
    status = 1
    tvTypes = listOf("Movie", "TvSeries")
    iconUrl = "https://www.google.com/s2/favicons?domain=arc018.stream&sz=%size%"
}

// The link name format every plugin shares.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")
