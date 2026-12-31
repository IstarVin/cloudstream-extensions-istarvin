version = 5

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "Movies, series and anime from UHDMovies: dual-audio and English WEB-DL, BluRay and REMUX files from 480p to 2160p 4K HDR, streamed from the DriveSeed worker mirrors (seekable). Files are large, and some have no mirror left, so a few titles won't play."
    status = 1
    tvTypes = listOf("Movie", "TvSeries", "Anime")
    iconUrl = "https://www.google.com/s2/favicons?domain=uhdmovies.forum&sz=%size%"

    isCrossPlatform = true
}

// UHDMovies' index and posts (shared with OmniStream), and MoviesMod's gate and DriveSeed chain, which its buttons use.
listOf("uhdmoviessource", "moviesmodsource")
    .forEach { android.sourceSets.getByName("main").kotlin.directories.add("../shared/$it") }

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// The link name format every plugin shares.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")

// The TMDB title details are shared with 4KHDHub.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/tmdbdetails")
