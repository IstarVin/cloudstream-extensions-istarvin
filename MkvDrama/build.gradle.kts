version = 13

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description = "Asian dramas and movies from MKVDrama. Standalone download-panel and container resolution; some mirrors require browser verification."
    status = 3
    tvTypes = listOf("AsianDrama", "Movie")
    iconUrl = "https://raw.githubusercontent.com/NropVox/cloudstream-extensions-nropvox/main/docs/icons/mkvdrama.png"

    requiresResources = true
}

dependencies {
    implementation("com.google.android.material:material:1.13.0")
}

// The settings sheet (OmniStream's design) is shared: src/main/res is a symlink to shared/settingsui/res.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/settingsui")

// The page, panel and container resolution is shared with OmniStream, which asks it for a title's episode.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/mkvdramasource")

// The link name format every plugin shares.
android.sourceSets.getByName("main").kotlin.directories.add("../shared/linkname")
