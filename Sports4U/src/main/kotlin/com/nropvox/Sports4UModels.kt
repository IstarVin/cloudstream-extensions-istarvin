package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

/** `GET /api/events*` and `/events/{id}`: `{data: [...]}` or `{data: {...}}`. Only the fields the plugin reads are typed. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uEvents(@JsonProperty("data") val data: List<S4uEvent> = emptyList())

@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uEventOne(@JsonProperty("data") val data: S4uEvent? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uEvent(
    @JsonProperty("id") val id: String? = null,
    @JsonProperty("slug") val slug: String? = null,
    @JsonProperty("sport") val sport: String? = null,
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("description") val description: String? = null,
    @JsonProperty("league") val league: S4uLeague? = null,
    @JsonProperty("start") val start: String? = null,
    @JsonProperty("end") val end: String? = null,
    @JsonProperty("status") val status: S4uStatus? = null,
    @JsonProperty("competitors") val competitors: List<S4uCompetitor> = emptyList(),
    @JsonProperty("venue") val venue: S4uVenue? = null,
    @JsonProperty("images") val images: S4uImages? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uLeague(@JsonProperty("name") val name: String? = null, @JsonProperty("round") val round: String? = null)

/** `state` is live / scheduled / finished / cancelled / postponed / suspended. `clock` and `period` change type, so they are not read. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uStatus(@JsonProperty("state") val state: String? = null, @JsonProperty("detail") val detail: String? = null)

/** `score` is a string ("429/6", "98") or null. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uCompetitor(
    @JsonProperty("role") val role: String? = null,
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("logo") val logo: String? = null,
    @JsonProperty("score") val score: Any? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uVenue(@JsonProperty("name") val name: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uImages(
    @JsonProperty("thumb") val thumb: String? = null,
    @JsonProperty("poster") val poster: String? = null,
    @JsonProperty("banner") val banner: String? = null,
)

/** `GET /api/events/popular`: slugs only. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uSlugs(@JsonProperty("data") val data: List<String> = emptyList())

/** `GET /api/events/watchable`: the events that have at least one feed right now. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uWatchable(@JsonProperty("data") val data: List<S4uWatchableItem> = emptyList())

@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uWatchableItem(@JsonProperty("id") val id: String? = null, @JsonProperty("streams") val streams: Int? = null)

/** `GET /api/search?q=`: only `events` is playable. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uSearch(@JsonProperty("data") val data: S4uSearchData? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uSearchData(@JsonProperty("events") val events: List<S4uEvent> = emptyList())

/** `GET /api/events/{id}/watch`. `pending` is true (and `groups` empty) until feeds are assigned. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uWatchResponse(@JsonProperty("data") val data: S4uWatch? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uWatch(
    @JsonProperty("pending") val pending: Boolean = false,
    @JsonProperty("best") val best: S4uStream? = null,
    @JsonProperty("groups") val groups: List<S4uGroup> = emptyList(),
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uGroup(
    @JsonProperty("label") val label: String? = null,
    @JsonProperty("language") val language: String? = null,
    @JsonProperty("streams") val streams: List<S4uStream> = emptyList(),
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uStream(
    @JsonProperty("ref") val ref: String? = null,
    @JsonProperty("streamUrl") val streamUrl: String? = null,
    @JsonProperty("channelName") val channelName: String? = null,
    @JsonProperty("quality") val quality: String? = null,
    @JsonProperty("language") val language: String? = null,
    @JsonProperty("health") val health: S4uHealth? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class S4uHealth(@JsonProperty("status") val status: String? = null)

/** One playable feed with the label shown in the player's source list. */
data class S4uFeed(val label: String, val watchUrl: String, val quality: Int, val good: Boolean, val best: Boolean)
