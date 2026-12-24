package com.nropvox

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class NTVStreamPlugin : Plugin() {
    // A Plugin rather than a BasePlugin: the WebView that plays the Raptor embeds needs a Context.
    override fun load(context: Context) {
        NTVStreamBrowser.init(context)
        registerMainAPI(NTVStream())
    }
}
