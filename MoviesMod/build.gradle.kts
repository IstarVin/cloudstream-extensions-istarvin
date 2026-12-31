version = 10

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "Hollywood, dual-audio and anime movies and series from MoviesMod. Plays the DriveSeed mirrors of every quality: Cloud (R2) and Direct (worker) seek; Instant (Google) cannot seek, starts slowly, and may wait a few minutes for the site to hand out a fresh link."
    status = 1
    tvTypes = listOf("Movie", "TvSeries", "Anime")
    iconUrl = "https://moviesmod.ceo/wp-content/uploads/2022/10/moviesmod.png"

    isCrossPlatform = true
}

// The MoviesMod gate and DriveSeed chain is shared with OmniStream and UHDMovies.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/moviesmodsource")

// The link name format every plugin shares.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")
