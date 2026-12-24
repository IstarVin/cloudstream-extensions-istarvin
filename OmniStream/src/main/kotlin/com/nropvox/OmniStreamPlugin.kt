package com.nropvox

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class OmniStreamPlugin : Plugin() {
    companion object {
        /**
         * This plugin's settings for Cloudstream Desktop's web UI, which can't show the Android sheet: one entry per
         * preference key (string, secret, boolean, int or choice). Android ignores it.
         */
        const val SETTINGS_SCHEMA = """[
            {"file": "${OmniSettings.PREF_FILE}", "key": "${OmniSettings.PIXELDRAIN_API_KEY}", "type": "secret", "label": "Pixeldrain API key",
             "help": "Sent with every Pixeldrain link. Without one, links play as an anonymous visitor."},
            {"file": "${OmniSettings.PREF_FILE}", "key": "${OmniSettings.MIN_WAIT}", "type": "choice", "label": "Wait for slower sources",
             "help": "How long playback waits before it may start with the links found so far. Shorter starts sooner but can miss the 4K and 1080p download sites.",
             "default": "25", "options": [{"value": "5", "label": "5 seconds"}, {"value": "10", "label": "10 seconds"},
             {"value": "15", "label": "15 seconds"}, {"value": "25", "label": "25 seconds"}]},${OmniSourceList.SCHEMA}
        ]"""
    }

    override fun load(context: Context) {
        OmniSettings.init(context.getSharedPreferences(OmniSettings.PREF_FILE, Context.MODE_PRIVATE))
        registerMainAPI(OmniStream())
        registerMainAPI(OmniAnime())

        openSettings = { ctx ->
            val activity = ctx as AppCompatActivity
            if (!activity.isFinishing && !activity.isDestroyed) {
                OmniStreamSettingsFragment(this).show(activity.supportFragmentManager, "omnistream_settings")
            }
        }
    }
}

/** User settings in the plugin's SharedPreferences, read on every use so a saved change applies to the next loadLinks. */
internal object OmniSettings {
    const val PREF_FILE = "OmniStream"
    const val PIXELDRAIN_API_KEY = "pixeldrain_api_key"
    const val MIN_WAIT = "min_wait_seconds"

    @Volatile private var prefs: SharedPreferences? = null

    fun init(prefs: SharedPreferences) {
        this.prefs = prefs
    }

    /** Sent with every Pixeldrain link (see [OmniLinkRace]); empty when unset. */
    var pixeldrainKey: String
        get() = prefs?.getString(PIXELDRAIN_API_KEY, null)?.trim().orEmpty()
        set(value) {
            prefs?.edit { putString(PIXELDRAIN_API_KEY, value.trim()) }
        }

    /** How long the link race runs before it may end early; one of [OmniStreamParser.WAIT_SECONDS]. */
    var minWaitMs: Long
        get() = OmniStreamParser.minWaitMs(prefs?.getString(MIN_WAIT, null))
        set(value) {
            prefs?.edit { putString(MIN_WAIT, (value / 1_000).toString()) }
        }

    /** Whether the source called [name] is asked for links; every source is on until switched off. */
    fun isEnabled(name: String): Boolean = prefs?.getBoolean(OmniSourceList.key(name), true) ?: true

    fun setEnabled(names: List<String>, enabled: Boolean) {
        prefs?.edit { names.forEach { putBoolean(OmniSourceList.key(it), enabled) } }
    }
}
