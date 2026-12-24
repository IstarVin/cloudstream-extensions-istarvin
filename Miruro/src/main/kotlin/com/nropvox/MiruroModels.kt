package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties

@JsonIgnoreProperties(ignoreUnknown = true)
data class Title(val romaji: String? = null, val english: String? = null, val native: String? = null) {
    fun preferred() = english ?: romaji ?: native
}

@JsonIgnoreProperties(ignoreUnknown = true)
data class EpisodeCounts(val raw: Int? = null, val sub: Int? = null, val dub: Int? = null) {
    fun subbed() = maxOf(raw ?: 0, sub ?: 0)
}

/** "Latest episode" rail entries use camelCase, unlike search items. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class RailItem(
    val animeId: String? = null,
    val title: Title? = null,
    val format: String? = null,
    val coverUrl: String? = null,
    val seasonYear: Int? = null,
    val episodeCounts: EpisodeCounts? = null,
)

/** Entry of a watch page's `episodesData.episodes`; [duration] is in seconds. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class EpisodeInfo(
    val number: Int? = null,
    val title: String? = null,
    val image: String? = null,
    val airDate: String? = null,
    val duration: Int? = null,
    val description: String? = null,
)
