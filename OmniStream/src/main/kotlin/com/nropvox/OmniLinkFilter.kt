package com.nropvox

/**
 * Which links the user doesn't want listed. A link is only hidden for what its own name or quality says: one that
 * doesn't mention its size, resolution or release type is always shown.
 */
internal object OmniLinkFilter {
    data class Rules(
        val hideCam: Boolean = false,
        val hideAv1: Boolean = false,
        val hideDolbyVision: Boolean = false,
        /** Highest resolution to list, 0 for no limit. */
        val maxHeight: Int = 0,
        /** Largest file to list, 0 for no limit. */
        val maxSizeGb: Int = 0,
    ) {
        val active get() = this != Rules()
    }

    /** The choices in the settings, in the order a tap goes through them. */
    val HEIGHTS = listOf(0, 1080, 720)
    val SIZES_GB = listOf(0, 20, 10, 5, 3)

    private const val UNKNOWN_QUALITY = 400

    // TS and TC only count in capitals and apart from other words: `.ts` is also a file ending.
    private val cam = Regex("""(?<![A-Za-z0-9.])(?:(?i:HD-?CAM|HQ-?CAM|CAM-?Rip|HD-?TS|HD-?TC|DVD-?SCR|PreDVD|TeleSync|TeleCine)|CAM|TS|TC|SCR)(?![A-Za-z0-9])""")
    private val av1 = Regex("""\bAV1\b""", RegexOption.IGNORE_CASE)
    private val dolbyVision = Regex("""\b(?:DV|(?i:DoVi|Dolby[ .]?Vision))\b""")
    private val height = Regex("""(?<![A-Za-z0-9])(?:(\d{3,4})p|4K|UHD)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
    private val size = Regex("""(\d+(?:\.\d+)?)\s*(TB|GB|MB)\b""", RegexOption.IGNORE_CASE)

    fun hides(rules: Rules, name: String, quality: Int): Boolean =
        (rules.hideCam && cam.containsMatchIn(name)) ||
            (rules.hideAv1 && av1.containsMatchIn(name)) ||
            (rules.hideDolbyVision && dolbyVision.containsMatchIn(name)) ||
            (rules.maxHeight > 0 && (if (quality == UNKNOWN_QUALITY) namedHeight(name) ?: 0 else quality) > rules.maxHeight) ||
            (rules.maxSizeGb > 0 && (sizeGb(name) ?: 0.0) > rules.maxSizeGb)

    private val alwaysListed = Regex("""\[(?:HubCloud\b|V-Cloud FSL)""")

    /** HubCloud's servers and V-Cloud's FSL ones come and go, so their links are listed even when the probe fails. */
    fun staysListed(name: String) = alwaysListed.containsMatchIn(name)

    /** The highest resolution [name] mentions. */
    fun namedHeight(name: String): Int? =
        height.findAll(name).map { it.groupValues[1].toIntOrNull() ?: 2160 }.maxOrNull()

    /** The largest size [name] mentions, in GB. */
    fun sizeGb(name: String): Double? = size.findAll(name).mapNotNull { match ->
        val value = match.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
        when (match.groupValues[2].uppercase()) {
            "TB" -> value * 1024
            "GB" -> value
            else -> value / 1024
        }
    }.maxOrNull()

    fun heightLabel(height: Int) = if (height == 0) "No limit" else "${height}p"
    fun sizeLabel(gb: Int) = if (gb == 0) "No limit" else "$gb GB"

    /** One line for the settings row. */
    fun summary(rules: Rules): String = listOfNotNull(
        "CAM".takeIf { rules.hideCam },
        "AV1".takeIf { rules.hideAv1 },
        "Dolby Vision".takeIf { rules.hideDolbyVision },
        "above ${rules.maxHeight}p".takeIf { rules.maxHeight > 0 },
        "over ${rules.maxSizeGb} GB".takeIf { rules.maxSizeGb > 0 },
    ).let { if (it.isEmpty()) "Off · every link is listed" else "Hiding ${it.joinToString(", ")}" }

    const val HIDE_CAM = "hide_cam"
    const val HIDE_AV1 = "hide_av1"
    const val HIDE_DOLBY_VISION = "hide_dolby_vision"
    const val MAX_HEIGHT = "max_height"
    const val MAX_SIZE = "max_size_gb"

    /** The filters as entries of [OmniStreamPlugin.SETTINGS_SCHEMA]. */
    const val SCHEMA = """
            {"file": "${OmniSettings.PREF_FILE}", "key": "$HIDE_CAM", "type": "boolean", "label": "Hide CAM copies", "help": "Hides links that name themselves CAM, TS, TC or screener.", "default": false},
            {"file": "${OmniSettings.PREF_FILE}", "key": "$HIDE_AV1", "type": "boolean", "label": "Hide AV1", "help": "Older devices can't decode it smoothly.", "default": false},
            {"file": "${OmniSettings.PREF_FILE}", "key": "$HIDE_DOLBY_VISION", "type": "boolean", "label": "Hide Dolby Vision", "help": "Can show wrong colours on screens without it.", "default": false},
            {"file": "${OmniSettings.PREF_FILE}", "key": "$MAX_HEIGHT", "type": "choice", "label": "Highest resolution", "help": "Links that go higher are hidden.",
             "default": "0", "options": [{"value": "0", "label": "No limit"}, {"value": "1080", "label": "1080p"}, {"value": "720", "label": "720p"}]},
            {"file": "${OmniSettings.PREF_FILE}", "key": "$MAX_SIZE", "type": "choice", "label": "Largest file", "help": "Links that name a larger size are hidden.",
             "default": "0", "options": [{"value": "0", "label": "No limit"}, {"value": "20", "label": "20 GB"}, {"value": "10", "label": "10 GB"}, {"value": "5", "label": "5 GB"}, {"value": "3", "label": "3 GB"}]}"""
}
