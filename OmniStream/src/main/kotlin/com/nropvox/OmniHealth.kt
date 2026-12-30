package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue

/**
 * How each source has done so far, kept across restarts. It is shown next to the source's switch, and a source that
 * fails [PAUSE_AFTER] times in a row is skipped for [PAUSE_MS], so a dead site doesn't cost every play its timeout.
 * Not having a title is no failure, and neither is a link that didn't answer the probe.
 */
internal object OmniHealth {
    const val PAUSE_AFTER = 5
    const val PAUSE_MS = 60 * 60 * 1000L

    enum class Outcome { FOUND, NOTHING, FAILED }

    /** What one source did in one race; [firstMs] is when its first link came. */
    data class Run(val source: String, val outcome: Outcome, val firstMs: Long? = null)

    @JsonIgnoreProperties(ignoreUnknown = true)
    data class Stat(
        @JsonProperty("runs") val runs: Int = 0,
        @JsonProperty("found") val found: Int = 0,
        @JsonProperty("firstMs") val totalFirstMs: Long = 0,
        @JsonProperty("failures") val failures: Int = 0,
        @JsonProperty("pausedUntil") val pausedUntil: Long = 0,
    )

    private val mapper = jacksonObjectMapper()

    fun read(json: String?): Map<String, Stat> =
        json?.let { runCatching { mapper.readValue<Map<String, Stat>>(it) }.getOrNull() }.orEmpty()

    fun write(stats: Map<String, Stat>): String = mapper.writeValueAsString(stats)

    /**
     * [stats] after one race. When no source found anything the failures aren't counted: that is the connection being
     * down, or a title nobody has.
     */
    fun after(stats: Map<String, Stat>, runs: List<Run>, now: Long): Map<String, Stat> {
        val online = runs.any { it.outcome == Outcome.FOUND }
        return stats + runs.filter { online || it.outcome != Outcome.FAILED }.map { run ->
            val old = stats[run.source] ?: Stat()
            run.source to when (run.outcome) {
                Outcome.FOUND -> Stat(old.runs + 1, old.found + 1, old.totalFirstMs + (run.firstMs ?: 0))
                Outcome.NOTHING -> old.copy(runs = old.runs + 1, failures = 0, pausedUntil = 0)
                Outcome.FAILED -> {
                    val failures = old.failures + 1
                    old.copy(runs = old.runs + 1, failures = failures, pausedUntil = if (failures >= PAUSE_AFTER) now + PAUSE_MS else 0)
                }
            }
        }
    }

    fun paused(stat: Stat?, now: Long): Boolean = stat != null && stat.pausedUntil > now

    /** The line under a source's switch, or null before its first run. */
    fun describe(stat: Stat?, now: Long): String? = when {
        stat == null || stat.runs == 0 -> null
        paused(stat, now) -> "Paused ${(stat.pausedUntil - now + 59_999) / 60_000} min · failed ${stat.failures} times in a row"
        stat.found == 0 -> "Found nothing in ${stat.runs} ${if (stat.runs == 1) "play" else "plays"}"
        else -> "Found links in ${stat.found} of ${stat.runs} · first after ${seconds(stat.totalFirstMs / stat.found)} s"
    }

    private fun seconds(ms: Long) = "${ms / 1000}.${ms % 1000 / 100}"
}
