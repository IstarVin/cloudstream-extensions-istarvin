package com.nropvox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

/** Pure readers of decoded page data ([SvelteData]), kept apart from [Miruro] so they can be unit tested. */
object MiruroParser {
    private val mapper = jacksonObjectMapper()

    /** The home page's "latest episodes" row, `rails.sub` or `rails.dub`. */
    fun latest(home: JsonNode, dub: Boolean): List<RailItem> =
        home["rails"]?.get(if (dub) "dub" else "sub")?.map { mapper.treeToValue(it, RailItem::class.java) }.orEmpty()

    /** A watch page's `episodesData.episodes` by episode number: the info page has no episode list. */
    fun episodes(watch: JsonNode): Map<Int?, EpisodeInfo> =
        watch["episodesData"]?.get("episodes")?.map { mapper.treeToValue(it, EpisodeInfo::class.java) }.orEmpty()
            .associateBy { it.number }

    /**
     * A watch page's `sourcesData`, which has the shape of `/api/sources`. Null unless it is [episode]'s: asked for an
     * episode past the last, the site redirects to the last one.
     */
    fun sources(watch: JsonNode, episode: Int): JsonNode? =
        watch["sourcesData"]?.takeIf { it.has("tracks") && it["episodeNumber"]?.asInt() == episode }
}
