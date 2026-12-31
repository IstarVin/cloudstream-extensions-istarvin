version = 1

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "Hindi, dual audio and English movies and series from HDHub4u, 480p to 4K. Streams from the site's player, VidHide, Vidara and HubCloud; HubCDN links as download-only."
    status = 1
    tvTypes = listOf("Movie", "TvSeries")
    iconUrl = "https://www.google.com/s2/favicons?domain=new19.hdhub4u.cl&sz=%size%"
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// The search, page parsing and link chains are shared with OmniStream.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/hdhub4usource")

// The HubCloud resolver, and the redirector and HubDrive reading it shares with 4KHDHub.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/nexdrive")
android.sourceSets.getByName("main").kotlin.directories.add("../shared/fourkhdhubsource")

// The link name format every plugin shares, and the TMDB title details.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")
android.sourceSets.getByName("main").kotlin.directories.add("../shared/tmdbdetails")
