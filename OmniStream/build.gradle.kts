version = 43

cloudstream {
    authors = listOf("NropVox")
    language = "en"
    description =
        "Movies, TV shows, anime and Asian dramas from TMDB. Every title is looked up on Dulo, Movy, ArrowTV, 7Movies, TonkaCine, Cno.to, BikiniFlix, Moovie, MoverNerds, FrameX, Flicx, Vegamovies, MoviesMod, 4KHDHub, UHDMovies, HDHub4u, MoviesDrive, MkvBase and NetMirror at once (plus KatDrama, KissKH, GoPlay, OnlyKDrama and MkvDrama for Asian titles, and AnimoTv, Ani.pm, Reanime, AnimeX, KotoPlay and Flicx for anime through AniList), with OpenSubtitles subtitles by IMDb id; dead links are dropped and playback starts as soon as enough working ones are in. Each source and home row can be switched on or off in the plugin settings, where links can be filtered (CAM, AV1, Dolby Vision, resolution, size), a source that keeps failing is paused for an hour, and the wait for slower sources and a Pixeldrain API key can be set for Pixeldrain links. Also adds OmniAnime, an anime-only AniList catalog that asks the anime sites directly and the TMDB-keyed sources through an ani.zip mapping."

    /**
     * Status int as the following:
     * 0: Down
     * 1: Ok
     * 2: Slow
     * 3: Beta only
     **/
    status = 3 // will be 3 if unspecified
    tvTypes = listOf("Movie", "TvSeries", "Anime", "AnimeMovie", "OVA", "AsianDrama")
    iconUrl = "https://raw.githubusercontent.com/IstarVin/cloudstream-extensions-istarvin/main/docs/icons/omnistream.png"

    // The settings sheet is Android views and layouts, which a cross-platform jar can't reference.
    requiresResources = true
    isCrossPlatform = false
}

dependencies {
    implementation("com.google.android.material:material:1.13.0")
}

// The stream resolvers of the TMDB- and AniList-keyed plugins and of the title-searched sites (with the nexdrive host
// chain two of them use), compiled in so no other plugin has to be installed.
listOf(
    "dulosource", "movysource", "sevenmoviessource", "tonkacinesource", "cnotosource", "katdramasource", "animotvsource", "anipmsource",
    "nexdrive", "vegamoviessource", "moviesmodsource", "fourkhdhubsource", "kisskhsource", "goplaysource", "reanimesource", "animexsource", "kotoplaysource",
    "onlykdramasource", "mkvdramasource", "netmirrorsource", "arrowtvsource", "bikiniflixsource", "flicxsource", "uhdmoviessource", "hdhub4usource", "mooviesource", "linkname",
)
    .forEach { android.sourceSets.getByName("main").kotlin.directories.add("../shared/$it") }
