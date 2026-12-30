version = 7

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "K-, C-, J- and Thai dramas and Asian movies from dramahq.tv (KatDrama, formerly k-drama.in), keyed by TMDB. HLS from the Castle and KissKH servers with many subtitle languages, for the titles the site already has streams for."
    status = 1
    tvTypes = listOf("AsianDrama", "Movie")
    iconUrl = "https://www.google.com/s2/favicons?domain=dramahq.tv&sz=%size%"

    isCrossPlatform = true
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// The dramahq.tv stream reader is shared with OmniStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/katdramasource")

// The link name format every plugin shares.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")
