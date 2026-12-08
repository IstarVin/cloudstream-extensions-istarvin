package com.nropvox

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import java.net.URI
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Pure logic for sports4u.st: the `/api` JSON shapes, row selection, page URLs, feed ordering and redirect resolving. */
object Sports4UParser {
    private val mapper = jacksonObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    const val SITE = "https://sports4u.st"
    const val API = "$SITE/api"
    private const val MATCH_PREFIX = "$SITE/match/"
    /** `Qualities.Unknown.value`: the player shows no resolution for it (a negative value prints as "-1p"). */
    const val UNKNOWN_QUALITY = 0

    /** Sport keys the API uses, with the row title shown for each. Anything else lands in "More sports". */
    val SPORTS = listOf(
        "soccer" to "Soccer",
        "basketball" to "Basketball",
        "american-football" to "American Football",
        "ice-hockey" to "Ice Hockey",
        "baseball" to "Baseball",
        "tennis" to "Tennis",
        "cricket" to "Cricket",
        "volleyball" to "Volleyball",
    )

    // --- JSON ---------------------------------------------------------------------------------------------------

    /** Events whose id, slug and name are all present. Others can't be opened, so they are dropped. */
    fun events(json: String): List<S4uEvent> =
        runCatching { mapper.readValue<S4uEvents>(json).data }.getOrDefault(emptyList()).filter(::usable)

    fun event(json: String): S4uEvent? =
        runCatching { mapper.readValue<S4uEventOne>(json).data }.getOrNull()?.takeIf(::usable)

    fun searchEvents(json: String): List<S4uEvent> =
        runCatching { mapper.readValue<S4uSearch>(json).data?.events.orEmpty() }.getOrDefault(emptyList()).filter(::usable)

    fun popularSlugs(json: String): List<String> =
        runCatching { mapper.readValue<S4uSlugs>(json).data }.getOrDefault(emptyList())

    /** Ids of the events that have at least one feed. Null when the body is not a watchable list (keep the old one then). */
    fun watchableIds(json: String): Set<String>? =
        runCatching { mapper.readValue<S4uWatchable>(json).data.mapNotNull { it.id }.toSet() }.getOrNull()

    /** The watch answer, or null when the body is not one (the API answers errors as `{error: ...}`). */
    fun watch(json: String): S4uWatch? =
        runCatching { mapper.readValue<S4uWatchResponse>(json).data }.getOrNull()

    private fun usable(e: S4uEvent) = !e.id.isNullOrBlank() && !e.slug.isNullOrBlank() && !e.name.isNullOrBlank()

    // --- URLs ---------------------------------------------------------------------------------------------------

    fun pageUrl(slug: String) = MATCH_PREFIX + slug

    /** The slug of a match page URL, or null for anything else. */
    fun slugOf(url: String): String? {
        val rest = url.substringBefore('#').substringBefore('?').substringAfter(MATCH_PREFIX, "")
        return rest.trim('/').takeIf { it.isNotBlank() && '/' !in it }
    }

    /** `jr()` in the site's bundle: encodeURIComponent, then colons back. Event ids contain colons. */
    private fun encodeId(idOrSlug: String) = URLEncoder.encode(idOrSlug, "UTF-8").replace("+", "%20").replace("%3A", ":")

    fun eventUrl(idOrSlug: String) = "$API/events/${encodeId(idOrSlug)}"
    fun watchApiUrl(idOrSlug: String, lang: String = "en") = "${eventUrl(idOrSlug)}/watch?lang=$lang"
    fun eventsUrl(date: String, tz: String) = "$API/events?date=$date&tz=${URLEncoder.encode(tz, "UTF-8")}&limit=5000"
    fun liveUrl(tz: String) = "$API/events/live?tz=${URLEncoder.encode(tz, "UTF-8")}"
    fun searchUrl(query: String) = "$API/search?q=${URLEncoder.encode(query.trim(), "UTF-8")}"

    /** A `Location` header resolved against the URL that answered it, or null when it is blank or not a URL. */
    fun resolveRedirect(requestUrl: String, location: String?): String? {
        if (location.isNullOrBlank()) return null
        return runCatching { URI(requestUrl).resolve(location.trim()).toString() }.getOrNull()
            ?.takeIf { it.startsWith("http") }
    }

    // --- Time ---------------------------------------------------------------------------------------------------

    /** Unix millis of an ISO `2026-12-06T05:00:00Z` start, or null. Fractional seconds are ignored. */
    fun millis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        val clean = iso.replace(Regex("\\.\\d+"), "")
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssX", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(clean)?.time
        }.getOrNull()
    }

    /** `yyyy-MM-dd` of the day [dayOffset] days from [nowMs] in [zone]: what `/events?date=` expects together with `tz`. */
    fun day(nowMs: Long, dayOffset: Int, zone: TimeZone): String {
        val cal = java.util.Calendar.getInstance(zone, Locale.US).apply { timeInMillis = nowMs; add(java.util.Calendar.DAY_OF_YEAR, dayOffset) }
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = zone }.format(Date(cal.timeInMillis))
    }

    private fun clock(ms: Long, zone: TimeZone) = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }.format(Date(ms))
    private fun stamp(ms: Long, zone: TimeZone) = SimpleDateFormat("EEE d MMM, HH:mm", Locale.US).apply { timeZone = zone }.format(Date(ms))

    // --- Rows ---------------------------------------------------------------------------------------------------

    fun state(e: S4uEvent): String = e.status?.state.orEmpty()
    fun isLive(e: S4uEvent) = state(e) == "live"
    private fun isOpen(e: S4uEvent) = state(e) == "live" || state(e) == "scheduled" || state(e) == "suspended"

    /** Live events that have feeds, soonest start first. A live match without feeds would open an empty page. */
    fun live(events: List<S4uEvent>, watchable: Set<String>): List<S4uEvent> =
        events.filter { isLive(it) && it.id in watchable }.sortedBy { millis(it.start) ?: Long.MAX_VALUE }

    /** Events that haven't started, in start order, from [nowMs]. */
    fun upcoming(events: List<S4uEvent>, nowMs: Long, limit: Int): List<S4uEvent> =
        events.filter { state(it) == "scheduled" && (millis(it.start) ?: 0L) >= nowMs - 15 * 60_000L }
            .sortedBy { millis(it.start) ?: Long.MAX_VALUE }.take(limit)

    /** `/events/popular` gives slugs only, so they are looked up in the day list, keeping the site's order. */
    fun popular(events: List<S4uEvent>, slugs: List<String>): List<S4uEvent> {
        val bySlug = events.associateBy { it.slug }
        return slugs.mapNotNull { bySlug[it] }
    }

    /** Live first, then feeds available, then soonest start. Ended and cancelled matches are left out. */
    fun inSport(events: List<S4uEvent>, sport: String, watchable: Set<String>, limit: Int): List<S4uEvent> =
        events.filter { it.sport == sport && isOpen(it) }.sortedWith(rowOrder(watchable)).take(limit)

    fun otherSports(events: List<S4uEvent>, watchable: Set<String>, limit: Int): List<S4uEvent> {
        val known = SPORTS.map { it.first }.toSet()
        return events.filter { it.sport !in known && isOpen(it) }.sortedWith(rowOrder(watchable)).take(limit)
    }

    private fun rowOrder(watchable: Set<String>) =
        compareBy<S4uEvent>({ if (isLive(it)) 0 else 1 }, { if (it.id in watchable) 0 else 1 }, { millis(it.start) ?: Long.MAX_VALUE })

    /** Search results: live matches first, then by start. Several fixtures can match; ended ones are kept (the page explains). */
    fun searchOrder(events: List<S4uEvent>): List<S4uEvent> =
        events.distinctBy { it.id }.sortedWith(compareBy({ if (isLive(it)) 0 else 1 }, { millis(it.start) ?: Long.MAX_VALUE }))

    // --- Text ---------------------------------------------------------------------------------------------------

    /** "● Team A vs Team B" while live, "21:30 Team A vs Team B" before the start (in [zone]). */
    fun title(e: S4uEvent, zone: TimeZone): String {
        val name = e.name.orEmpty().trim()
        return when (state(e)) {
            "live" -> "● $name"
            "scheduled" -> millis(e.start)?.let { "${clock(it, zone)} $name" } ?: name
            "finished" -> "$name (ended)"
            "cancelled" -> "$name (cancelled)"
            "postponed" -> "$name (postponed)"
            else -> name
        }
    }

    fun plot(e: S4uEvent, zone: TimeZone): String {
        val parts = ArrayList<String>()
        e.league?.name?.takeIf { it.isNotBlank() }?.let { parts += listOfNotNull(it, e.league.round?.takeIf { r -> r.isNotBlank() }).joinToString(" · ") }
        millis(e.start)?.let { parts += stamp(it, zone) }
        e.venue?.name?.takeIf { it.isNotBlank() }?.let { parts += it }
        val scores = e.competitors.mapNotNull { c -> c.score?.toString()?.takeIf { it.isNotBlank() }?.let { "${c.name} $it" } }
        if (scores.isNotEmpty()) parts += scores.joinToString(", ")
        e.status?.detail?.takeIf { it.isNotBlank() && state(e) != "scheduled" }?.let { parts += it }
        e.description?.takeIf { it.isNotBlank() }?.let { parts += it }
        return parts.joinToString(" · ")
    }

    /** The home team's crest (the API's `images.*` are null for most matches). Home is the first competitor unless a role says otherwise. */
    fun poster(e: S4uEvent): String? =
        e.images?.let { listOf(it.poster, it.banner, it.thumb).firstOrNull { u -> !u.isNullOrBlank() } }
            ?: (e.competitors.firstOrNull { it.role == "home" } ?: e.competitors.firstOrNull())?.logo?.takeIf { it.isNotBlank() }

    // --- Feeds --------------------------------------------------------------------------------------------------

    /**
     * Pixel height for a provider label. The labels come from an IPTV listing, so "4k" is a tier name and not a
     * measurement (the "4k" feed checked on the phone was 1920x1080): it maps to 1080 and ranks above "hd". "raw" and
     * missing labels stay unknown.
     */
    fun quality(label: String?): Int = when (label?.trim()?.lowercase()) {
        "4k", "uhd", "fhd" -> 1080
        "hd" -> 720
        "sd" -> 480
        else -> UNKNOWN_QUALITY
    }

    /**
     * Every distinct feed, the site's `best` first, then feeds the site marks healthy, then the rest in listing order.
     * Feeds without a ref or `/watch/` URL are dropped.
     */
    fun feeds(watch: S4uWatch): List<S4uFeed> {
        val bestRef = watch.best?.ref
        val seen = HashSet<String>()
        val all = ArrayList<S4uFeed>()
        for (g in watch.groups) for (s in g.streams) {
            val url = s.streamUrl?.takeIf { it.startsWith("/watch/") && it.endsWith(".m3u8") } ?: continue
            val ref = s.ref?.takeIf { it.isNotBlank() } ?: continue
            if (!seen.add(ref)) continue
            val channel = s.channelName?.takeIf { it.isNotBlank() } ?: g.label?.takeIf { it.isNotBlank() } ?: "Feed"
            val lang = (s.language ?: g.language)?.takeIf { it.isNotBlank() }?.uppercase()
            val label = listOfNotNull(channel, lang).joinToString(" · ")
            all += S4uFeed(label, SITE + url, quality(s.quality), s.health?.status == "good", ref == bestRef)
        }
        return all.sortedBy { if (it.best) 0 else if (it.good) 1 else 2 }
    }
}
