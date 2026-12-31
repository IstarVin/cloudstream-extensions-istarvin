version = 10

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "Anime from reanime.cz. Sub and dub HLS streams up to 1080p from the site's flixcloud player (HD-1 and HD-2 servers), with soft subtitles in many languages."
    status = 1
    tvTypes = listOf("Anime", "AnimeMovie", "OVA")
    iconUrl = "https://www.google.com/s2/favicons?domain=reanime.cz&sz=%size%"

    isCrossPlatform = true
}

// The flixcloud player chain is shared with OmniStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/reanimesource")

// The link name format every plugin shares.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")
